package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Questionnaires.Answered;
import com.example.ai.tool.analysis.phase_two_api.entity.QuestionnaireResponse.ResponseStatus;
import com.example.ai.tool.analysis.phase_two_api.pojo.LocalizedTextDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.OptionDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionColumnDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionResponseDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireResponseDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.SectionDto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Our saved questionnaires as Jan's Prompt 2 questionnaire files: question IDs (own numbers, position, SSQ-6 and
 * HETA), answers as text (labels, 0-based scales, chosen values, table rows) and the not-answered questions.
 */
class Prompt2QuestionnairesTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String DOC07 = """
            | Vragenlijst | QEST-JSON | Doel |
            |---|---|---|
            | **PHQ-9** | **phq9** | stemming |
            | IPAQ-SF | ipaq-sf | beweging |
            | Kort | x |
            """;

    @Test
    void doc07DecidesTheQuestionnairesWithOurThreeOtherIds() {
        assertEquals("phq9", Prompt2Questionnaires.doc07Id("phq-9", DOC07));
        assertEquals("ipaq-sf", Prompt2Questionnaires.doc07Id("ipaq-sf", DOC07));
        assertNull(Prompt2Questionnaires.doc07Id("myhealth-intake", DOC07));
        assertNull(Prompt2Questionnaires.doc07Id("x", DOC07), "a row needs three cells");
        assertEquals("A4a1", Prompt2Questionnaires.module("ethos-scan-hybride"));
        assertEquals("A4a2", Prompt2Questionnaires.module("phq9"));
    }

    @Test
    void positionsNumberQuestionsPerSectionAsJanDoesForIpaq() {
        QuestionnaireDto ipaq = questionnaire("ipaq-sf", "IPAQ-SF", "Vul in.",
                section("walking", "Lopen", question("walk-days", "number", "Hoeveel dagen liep je?"),
                        question("walk-minutes", "number", "Gemiddeld aantal minuten per dag")),
                section("moderate", "Matige activiteit", question("mod-days", "number", "Dagen?"),
                        question("mod-minutes", "number", "Minuten?")),
                section("intense", "Intensieve activiteit", question("int-days", "number", "Dagen?"),
                        question("int-minutes", "number", "Minuten?")),
                section("sitting", "Zitten", question("sit-hours", "number", "Hoeveel uur zat je?")));
        ObjectNode doc = Prompt2Questionnaires.questionnaire(MAPPER, answered(ipaq,
                answer("walk-days", r -> r.setAnswerNumber(5.0)), answer("walk-minutes", r -> r.setAnswerNumber(45.0)),
                answer("sit-hours", r -> r.setAnswerNumber(6.5))), "ipaq-sf", "Test Client");

        assertEquals("questionnaire_result", doc.get("document_type").asText());
        assertEquals("ipaq-sf", doc.get("qest_json_identifier").asText());
        assertEquals("Test Client", doc.get("client_name").asText());
        assertEquals("2026-11-02", doc.get("completion_date").asText());
        assertEquals(List.of("1.1", "1.2", "2.1", "2.2", "3.1", "3.2", "4.1"), ids(doc));
        assertEquals(List.of("1", "2", "3", "4"), values(doc.at("/structured_data/sections"), "id"));
        assertEquals("Lopen", doc.at("/structured_data/sections/0/title").asText());
        JsonNode walking = doc.at("/structured_data/sections/0/questions");
        assertEquals("5", walking.get(0).get("answer").asText());
        assertEquals("45", walking.get(1).get("answer").asText());
        assertEquals("6.5", doc.at("/structured_data/sections/3/questions/0/answer").asText());
        JsonNode unanswered = doc.at("/structured_data/sections/1/questions/0");
        assertTrue(unanswered.get("answer").isNull());
        assertEquals("not_answered", unanswered.get("capture_status").asText());
        assertEquals("answered", walking.get(0).get("capture_status").asText());
    }

    @Test
    void ownNumbersOnlyWhenEveryQuestionHasOne() {
        QuestionnaireDto numbered = questionnaire("psqi", "PSQI", "",
                section("s", "", question("a", "text", "5.1 Niet kon inslapen?"), question("b", "text", "5.2 Wakker werd?")));
        ObjectNode doc = Prompt2Questionnaires.questionnaire(MAPPER, answered(numbered), "psqi", "C");
        assertEquals(List.of("5.1", "5.2"), ids(doc));
        assertEquals("Niet kon inslapen?", doc.at("/structured_data/sections/0/questions/0/question").asText());

        QuestionnaireDto partly = questionnaire("psqi", "PSQI", "",
                section("s", "", question("a", "text", "5.1 Niet kon inslapen?"), question("b", "text", "Wakker werd?")));
        ObjectNode positional = Prompt2Questionnaires.questionnaire(MAPPER, answered(partly), "psqi", "C");
        assertEquals(List.of("1", "2"), ids(positional));
        assertEquals("5.1 Niet kon inslapen?", positional.at("/structured_data/sections/0/questions/0/question").asText());
    }

    @Test
    void ssq6GetsJansIdsSoHisNameRuleStillApplies() {
        List<QuestionDto> questions = new ArrayList<>();
        for (int n = 1; n <= 6; n++) {
            QuestionDto names = question("ssq6-" + n + "a", "names-list", (n == 4 ? "" : n + "a. ") + "Bij wie kun je terecht?");
            QuestionDto satisfied = question("ssq6-" + n + "b", "radio", n + "b. Hoe tevreden bent u?");
            satisfied.setOptions(List.of(option("0", "Zeer ontevreden"), option("5", "Zeer tevreden")));
            questions.add(names);
            questions.add(satisfied);
        }
        QuestionnaireDto ssq = questionnaire("ssq-6", "SSQ-6", "", section("s", "", questions.toArray(QuestionDto[]::new)));
        ObjectNode doc = Prompt2Questionnaires.questionnaire(MAPPER, answered(ssq,
                answer("ssq6-1a", r -> r.setAnswerJson(List.of("An", "Bo"))),
                answer("ssq6-1b", r -> r.setAnswerText("5"))), "ssq-6", "C");

        assertEquals(List.of("1a", "1b", "2a", "2b", "3a", "3b", "4a", "4b", "5a", "5b", "6a", "6b"), ids(doc));
        JsonNode q = doc.at("/structured_data/sections/0/questions");
        assertEquals("Bij wie kun je terecht?", q.get(0).get("question").asText());
        assertEquals("Bij wie kun je terecht?", q.get(6).get("question").asText());
        assertEquals("An, Bo", q.get(0).get("answer").asText());
        assertEquals("Zeer tevreden", q.get(1).get("answer").asText());
    }

    @Test
    void zeroBasedScaleWithoutOptionsLosesTheOneTheAppAdds() {
        QuestionnaireDto module = questionnaire("drijfkracht", "Drijfkracht", "De scores zijn:\n0 = Nooit\n3 = Altijd",
                section("s", "", question("q-1", "likert-scale-4", "Ik heb zin."), question("q-2", "likert-scale-4", "Ik volhoud.")));
        ObjectNode doc = Prompt2Questionnaires.questionnaire(MAPPER, answered(module,
                answer("q-1", r -> r.setAnswerText("1")), answer("q-2", r -> r.setAnswerText("4"))), "drijfkracht", "C");
        assertEquals(List.of("0", "3"), values(doc.at("/structured_data/sections/0/questions"), "answer"));
        assertTrue(notes(doc).stream().anyMatch(note -> note.contains("met 1 verlaagd")));

        QuestionnaireDto fss = questionnaire("fss", "FSS", "Schaal van 1 tot 7 (1=volledig mee oneens)",
                section("s", "", question("fss-1", "likert-scale-7", "Vermoeidheid.")));
        ObjectNode same = Prompt2Questionnaires.questionnaire(MAPPER, answered(fss, answer("fss-1", r -> r.setAnswerText("6"))), "fss", "C");
        assertEquals("6", same.at("/structured_data/sections/0/questions/0/answer").asText());
        assertTrue(notes(same).stream().noneMatch(note -> note.contains("met 1 verlaagd")));
    }

    @Test
    void chosenValuesFillTheEthosQuestionsAndOptionsBecomeLabels() {
        QuestionDto values = question("core-values-selection", "multi-choice-selection", "Kies maximaal 4 kernwaarden.");
        values.setOptions(List.of(option("care", "Zorgzaamheid"), option("loyalty", "Loyaliteit")));
        QuestionDto statement = question("statement-1", "radio", "Ik leef naar mijn waarden.");
        statement.setOptions(List.of(option("1", "1 - Helemaal oneens"), option("5", "5 - Helemaal eens")));
        QuestionnaireDto ethos = questionnaire("ethos-scan-adult", "Ethos", "Doel.",
                section("core-values", "Kernwaarden", values),
                section("statements", "Stellingen", statement),
                section("plus", "Ethos + scan", question("value2-aligned", "radio", "Gehandeld naar [Gekozen kernwaarde 2]?"),
                        question("value3-aligned", "radio", "Gehandeld naar [Gekozen kernwaarde 3]?")));
        ObjectNode doc = Prompt2Questionnaires.questionnaire(MAPPER, answered(ethos,
                answer("core-values-selection", r -> r.setAnswerJson(List.of("loyalty", "care"))),
                answer("statement-1", r -> r.setAnswerText("5"))), "ethos-scan-adult", "C");

        assertEquals(List.of("1.1", "2.1", "3.1", "3.2"), ids(doc));
        assertEquals("Loyaliteit, Zorgzaamheid", doc.at("/structured_data/sections/0/questions/0/answer").asText());
        assertEquals("5 - Helemaal eens", doc.at("/structured_data/sections/1/questions/0/answer").asText());
        assertEquals("Gehandeld naar Zorgzaamheid?", doc.at("/structured_data/sections/2/questions/0/question").asText());
        assertEquals("Gehandeld naar [Gekozen kernwaarde 3]?", doc.at("/structured_data/sections/2/questions/1/question").asText(),
                "no third value chosen: left as it is");
    }

    @Test
    void tableRowsBecomeItemsWithTheFirstColumnAsQuestion() {
        QuestionDto table = question("food-table", "table", "Wat at u?");
        table.setColumns(List.of(column("time", "Tijdstip"), column("product", "Product"), column("amount", "Hoeveelheid")));
        QuestionnaireDto diary = questionnaire("food-diary-24h", "Voedingsdagboek", "Noteer alles.", section("diary", "Inname", table));
        String rows = "[{\"id\":\"u1\",\"time\":\"07:30\",\"product\":\"Brood\",\"amount\":\"2 sneden\"},"
                + "{\"id\":\"u2\",\"time\":\"\",\"product\":\"\",\"amount\":\"\"},"
                + "{\"id\":\"u3\",\"time\":\"10:00\",\"product\":\"Koffie\",\"amount\":\"\"}]";
        ObjectNode doc = Prompt2Questionnaires.questionnaire(MAPPER, answered(diary, answer("food-table", r -> r.setAnswerText(rows))),
                "food-diary-24h", "C");

        JsonNode items = doc.at("/structured_data/sections/0/questions");
        assertEquals(List.of("1", "2"), values(items, "id"), "the empty row is left out");
        assertEquals(List.of("Tijdstip 07:30", "Tijdstip 10:00"), values(items, "question"));
        assertEquals(List.of("Brood — 2 sneden", "Koffie"), values(items, "answer"));
    }

    @Test
    void hetaModulesBecomeOneFileWithASectionPerModule() {
        QuestionnaireDto crh = questionnaire("HETA-6-CRH", "CRH", "Over stress.",
                section("HETA-6-CRH", "CRH", question("crh-q1", "text", "Vraag een?"), question("crh-q2", "text", "Vraag twee?")));
        QuestionnaireDto glucose = questionnaire("HETA-10-GLUC", "Glucose", "",
                section("HETA-10-GLUC", "Glucose", question("glucose-q1", "text", "Eerste?")));
        QuestionnaireResponseDto later = response(answer("glucose-q1", r -> r.setAnswerText("Ja")));
        later.setCompletedAt(LocalDateTime.of(2026, 11, 5, 9, 0));
        ObjectNode doc = Prompt2Questionnaires.heta(MAPPER, List.of(answered(crh, answer("crh-q1", r -> r.setAnswerText("Soms"))),
                new Answered(glucose, later)), "C");

        assertEquals("heta_module_questionnaire_result", doc.get("document_type").asText());
        assertEquals("2026-11-05", doc.get("completion_date").asText(), "the newest module");
        JsonNode sections = doc.at("/structured_data/sections");
        assertEquals(List.of("HETA-6-CRH", "HETA-10-GLUC"), values(sections, "heta_json_identifier"));
        assertEquals(List.of("CRH", "Glucose"), values(sections, "heta_id"));
        assertEquals(List.of("HETA-6-CRH.1", "HETA-6-CRH.2"), values(sections.get(0).get("questions"), "id"));
        assertEquals("Soms", sections.get(0).at("/questions/0/answer").asText());
        assertTrue(sections.get(0).at("/questions/1/answer").isNull());
    }

    @Test
    void anUnfinishedQuestionnaireIsNoted() {
        QuestionnaireDto fss = questionnaire("fss", "FSS", "", section("s", "", question("fss-1", "likert-scale-7", "V.")));
        Answered open = answered(fss, answer("fss-1", r -> r.setAnswerText("2")));
        open.response().setStatus(ResponseStatus.IN_PROGRESS);
        assertTrue(notes(Prompt2Questionnaires.questionnaire(MAPPER, open, "fss", "C")).stream()
                .anyMatch(note -> note.startsWith("Niet afgerond") && note.contains("fss")));
        open.response().setStatus(ResponseStatus.COMPLETED);
        assertTrue(notes(Prompt2Questionnaires.questionnaire(MAPPER, open, "fss", "C")).stream()
                .noneMatch(note -> note.startsWith("Niet afgerond")));
    }

    // ---------- helpers ----------

    private static QuestionnaireDto questionnaire(String id, String title, String description, SectionDto... sections) {
        QuestionnaireDto q = new QuestionnaireDto();
        q.setId(id);
        q.setTitle(new LocalizedTextDto(title, title));
        q.setDescription(new LocalizedTextDto(null, description));
        q.setSections(Arrays.asList(sections));
        return q;
    }

    private static SectionDto section(String id, String title, QuestionDto... questions) {
        SectionDto s = new SectionDto();
        s.setId(id);
        s.setTitle(new LocalizedTextDto(null, title));
        s.setQuestions(Arrays.asList(questions));
        return s;
    }

    private static QuestionDto question(String id, String type, String text) {
        QuestionDto q = new QuestionDto();
        q.setId(id);
        q.setType(type);
        q.setText(new LocalizedTextDto(null, text));
        return q;
    }

    private static OptionDto option(String value, String label) {
        OptionDto o = new OptionDto();
        o.setValue(value);
        o.setLabel(new LocalizedTextDto(label, label));
        return o;
    }

    private static QuestionColumnDto column(String id, String label) {
        QuestionColumnDto c = new QuestionColumnDto();
        c.setId(id);
        c.setLabel(new LocalizedTextDto(label, label));
        c.setType("TEXT");
        return c;
    }

    private static Answered answered(QuestionnaireDto questionnaire, QuestionResponseDto... answers) {
        return new Answered(questionnaire, response(answers));
    }

    private static QuestionnaireResponseDto response(QuestionResponseDto... answers) {
        QuestionnaireResponseDto r = new QuestionnaireResponseDto();
        r.setId(1L);
        r.setStatus(ResponseStatus.COMPLETED);
        r.setStartedAt(LocalDateTime.of(2026, 11, 1, 10, 0));
        r.setCompletedAt(LocalDateTime.of(2026, 11, 2, 10, 0));
        r.setQuestionResponses(Arrays.asList(answers));
        return r;
    }

    private static QuestionResponseDto answer(String questionId, Consumer<QuestionResponseDto> value) {
        QuestionResponseDto r = new QuestionResponseDto();
        r.setQuestionId(questionId);
        value.accept(r);
        return r;
    }

    private static List<String> ids(JsonNode doc) {
        List<String> ids = new ArrayList<>();
        doc.at("/structured_data/sections").forEach(s -> s.get("questions").forEach(q -> ids.add(q.get("id").asText())));
        return ids;
    }

    private static List<String> values(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(item -> out.add(item.get(field).asText()));
        return out;
    }

    private static List<String> notes(JsonNode doc) {
        List<String> out = new ArrayList<>();
        doc.get("conversion_notes").forEach(note -> out.add(note.asText()));
        return out;
    }
}
