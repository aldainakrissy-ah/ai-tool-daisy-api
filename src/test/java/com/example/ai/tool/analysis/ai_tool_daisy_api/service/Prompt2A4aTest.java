package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2TestTexts.TEXTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Jan's A4a rules (p2_a4a.py, p2 v0.47) on made-up questionnaires; the replay test covers his own runs. */
class Prompt2A4aTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text.replace('\'', '"'));
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** An IPAQ-SF file: answers to 1.1 … 3.2 and the sitting question 4.1. */
    private static JsonNode ipaq(String walkDays, String walkTime, String modDays, String modTime, String vigDays,
                                 String vigTime, String sitQuestion, String sit) {
        return json("{'qest_json_identifier':'ipaq-sf','structured_data':{'sections':["
                + "{'id':'1','questions':[{'id':'1.1','answer':'" + walkDays + "'},{'id':'1.2','answer':'" + walkTime + "'}]},"
                + "{'id':'2','questions':[{'id':'2.1','answer':'" + modDays + "'},{'id':'2.2','answer':'" + modTime + "'}]},"
                + "{'id':'3','questions':[{'id':'3.1','answer':'" + vigDays + "'},{'id':'3.2','answer':'" + vigTime + "'}]},"
                + "{'id':'4','questions':[{'id':'4.1','question':'" + sitQuestion + "','answer':'" + sit + "'}]}]}}");
    }

    /** What the IPAQ answer says of an activity, as the made-up texts word it; the first word of the sentence has a capital. */
    private static String fact(Prompt2Texts.Line activity, String fact) {
        return TEXTS.line(activity) + ": " + fact;
    }

    @Test
    void ipaqIsScoredByTheProtocol() {
        JsonNode answer = Prompt2A4a.ipaqAnswer(ipaq("2", "30 minuten", "3", "1 uur", "0", "", "Hoeveel minuten zit u per dag?", "342"), TEXTS);

        assertEquals(List.of("direction", "direction_note", "amplitude", "amplitude_note", "congruence", "congruence_note",
                "narrative", "uncertainty_label"), names(answer));
        for (String axis : List.of("direction", "amplitude", "congruence")) {
            assertEquals("", answer.get(axis).asText());
            assertEquals(TEXTS.line(A4A_IPAQ_NOTE), answer.get(axis + "_note").asText());
        }
        // walking 3.3 × 30 × 2 = 198; moderate 4.0 × 60 × 3 = 720
        assertEquals(List.of(fact(A4A_IPAQ_WALKING, TEXTS.line(A4A_IPAQ_DAYS, 2, 30)) + "; "
                        + fact(A4A_IPAQ_MODERATE, TEXTS.line(A4A_IPAQ_DAYS, 3, 60)) + "; "
                        + fact(A4A_IPAQ_VIGOROUS, TEXTS.line(A4A_IPAQ_NONE)) + ".",
                TEXTS.line(A4A_IPAQ_SCORE, 918, 198, 720, 0, "Matig"),
                TEXTS.line(A4A_IPAQ_SITTING, "342 minuten (5,7 uur)")), narrative(answer));
        assertEquals("Laag", answer.get("uncertainty_label").asText());
    }

    @Test
    void ipaqNamesTheProtocolLimitsAndTheCategoryHoog() {
        JsonNode answer = Prompt2A4a.ipaqAnswer(ipaq("7", "5", "7", "200 minuten", "3", "1,5 uur", "Aantal uren per dag", "6"), TEXTS);
        List<String> narrative = narrative(answer);

        assertEquals(fact(A4A_IPAQ_WALKING, TEXTS.line(A4A_IPAQ_DAYS, 7, 5)) + TEXTS.line(A4A_IPAQ_UNDER_10) + "; "
                + fact(A4A_IPAQ_MODERATE, TEXTS.line(A4A_IPAQ_DAYS, 7, 200)) + TEXTS.line(A4A_IPAQ_OVER_180) + "; "
                + fact(A4A_IPAQ_VIGOROUS, TEXTS.line(A4A_IPAQ_DAYS, 3, 90)) + ".", narrative.get(0));
        // walking 0; moderate 4.0 × 180 × 7 = 5040; vigorous 8.0 × 90 × 3 = 2160
        assertEquals(TEXTS.line(A4A_IPAQ_SCORE, "7200", "0", "5040", "2160", "Hoog"), narrative.get(1));
        assertEquals(TEXTS.line(A4A_IPAQ_SITTING, "6 uur"), narrative.get(2));
    }

    @Test
    void ipaqWithAMissingAnswerHasNoScoreAndHighUncertainty() {
        JsonNode answer = Prompt2A4a.ipaqAnswer(ipaq("2", "30", "0", "", "2", "", "Zitten", ""), TEXTS);

        assertEquals(List.of(fact(A4A_IPAQ_WALKING, TEXTS.line(A4A_IPAQ_DAYS, 2, 30)) + "; "
                        + fact(A4A_IPAQ_MODERATE, TEXTS.line(A4A_IPAQ_NONE)) + ".",
                        TEXTS.line(A4A_IPAQ_INCOMPLETE, TEXTS.line(A4A_IPAQ_VIGOROUS))),
                narrative(answer));
        assertEquals("Hoog", answer.get("uncertainty_label").asText());
    }

    @Test
    void theSourceCountsSsq6NamesAndWordsComparisons() {
        JsonNode q = json("{'qest_json_identifier':'ssq-6','title':'SSQ','completion_date':'2026-01-01',"
                + "'answer_scale':{'1':'zeer'},'structured_data':{'sections':[{'id':'1','title':'Steun','questions':["
                + "{'id':'1a','question':'Wie?','answer':'Anna, Piet en Kees'},"
                + "{'id':'1b','question':'Tevreden? (<= 3 of > 5)','answer':6},"
                + "{'id':'2a','question':'Wie?','answer':'Niemand'},"
                + "{'id':'2b','question':'Hoe?','answer':''}]}]}}");

        assertEquals("title: SSQ\ncompleted: 2026-01-01\nanswer scale: {\"1\": \"zeer\"}\n\nSECTION 1: Steun\n"
                        + "- 1a | Wie? | answer: " + TEXTS.line(A4A_PERSONS, 3) + "\n"
                        + "- 1b | Tevreden? (" + TEXTS.line(A4A_AT_MOST) + "3 of " + TEXTS.line(A4A_MORE_THAN) + "5) | answer: 6\n"
                        + "- 2a | Wie? | answer: Niemand\n"
                        + "- 2b | Hoe? | answer: " + TEXTS.line(A4A_NOT_FILLED_IN),
                Prompt2A4a.source(q, Prompt2A4a.units(q).get(0), TEXTS));
    }

    @Test
    void aHetaFileGivesOneUnitPerSectionAndOthersOne() {
        JsonNode heta = json("{'document_type':'heta_module_questionnaire_result','structured_data':{'sections':["
                + "{'id':'1','heta_json_identifier':'HETA-6-CRH','questions':[]},"
                + "{'id':'2','heta_json_identifier':'HETA-7-EST','questions':[]}]}}");
        JsonNode ethos = json("{'qest_json_identifier':'ethos-scan-adult','structured_data':{'sections':[{'id':'1'},{'id':'2'}]}}");

        assertEquals(List.of("A4a3_heta HETA-6-CRH 1", "A4a3_heta HETA-7-EST 1"),
                Prompt2A4a.units(heta).stream().map(u -> u.submodule() + " " + u.id() + " " + u.sections().size()).toList());
        assertEquals(List.of("A4a1_ethos ethos-scan-adult 2"),
                Prompt2A4a.units(ethos).stream().map(u -> u.submodule() + " " + u.id() + " " + u.sections().size()).toList());
    }

    @Test
    void aQuestionnaireWithoutADoc07RowSaysNotFound() {
        Prompt2A4a.Unit unit = new Prompt2A4a.Unit("A4a2_qest", "onbekend", List.of());

        assertEquals(TEXTS.line(A4A_CONTEXT_QUESTIONNAIRE, TEXTS.line(NOT_FOUND)),
                Prompt2A4a.context(unit, Map.of("07", "| a | b | c |\n"), TEXTS));
    }

    @Test
    void aMissingKeyIsReportedAndThePromptTextStaysTheSame() {
        Prompt2A4a.Unit questionnaire = new Prompt2A4a.Unit("A4a2_qest", "onbekend", List.of());
        Prompt2A4a.Unit heta = new Prompt2A4a.Unit("A4a3_heta", "HETA-7-EST", List.of());
        Map<String, String> documents = Map.of("07", "| a | b | c |\n", "06", "", "05", "", "R3", "");
        List<String> missing = new java.util.ArrayList<>();

        String text = Prompt2A4a.context(questionnaire, documents, TEXTS, key -> missing.add(key));
        String hetaText = Prompt2A4a.context(heta, documents, TEXTS, key -> missing.add(key));

        assertEquals(Prompt2A4a.context(questionnaire, documents, TEXTS), text);
        assertEquals(Prompt2A4a.context(heta, documents, TEXTS), hetaText);
        assertEquals(List.of("07:onbekend", "06:HETA-7-EST", "05:HETA-7-EST", "R3:HETA-7-EST.5.1"), missing);
    }

    private static final Prompt2A4a.Unit FSS = new Prompt2A4a.Unit("A4a2_qest", "fss", List.of(json(
            "{'questions':[{'id':'1','answer':'3'},{'id':'2','answer':'4'},{'id':'3','answer':''}]}")));

    private static ObjectNode valid() {
        return (ObjectNode) json("{'direction':'cohererend','direction_note':'De antwoorden 1 en 2 wijzen dezelfde kant op.',"
                + "'amplitude':'laag','amplitude_note':'Antwoord 1 en 2 liggen dicht bij het midden.',"
                + "'congruence':'congruent','congruence_note':'De antwoorden spreken elkaar niet tegen.',"
                + "'narrative':['Een zin.'],'uncertainty_label':'Laag'}");
    }

    @Test
    void aValidAnswerHasNoProblems() {
        Prompt2Turns.Check check = Prompt2A4a.check(valid(), FSS, TEXTS);

        assertEquals(List.of(), check.problems());
        assertEquals(List.of(), check.warnings());
    }

    @Test
    void theChecksNameEveryProblem() {
        ObjectNode a = valid();
        a.put("direction", "rood");
        a.put("amplitude", "");
        a.put("amplitude_note", "x");
        a.put("congruence_note", "kort");
        a.putArray("narrative").add("Puntental is hoog.").add("Rood en geel.").add("Zie PSQI [x].").add("Heta noemen.");
        a.put("uncertainty_label", "?");
        a.put("qest_json_identifier", "fss");

        Prompt2Turns.Check check = Prompt2A4a.check(a, FSS, TEXTS);

        assertEquals(List.of(
                TEXTS.line(A4A_FIELDS_EXTRA, "['qest_json_identifier']"),
                TEXTS.line(A4A_AXIS_VALUE, "direction", "'rood'", "cohererend, spanningsverhogend, dempend, ambivalent"),
                TEXTS.line(A4A_EMPTY_WITHOUT_REASON, "amplitude"),
                TEXTS.line(A4A_NOTE_TOO_SHORT, "congruence", "congruence"),
                TEXTS.line(A4A_NARRATIVE),
                TEXTS.line(UNCERTAINTY_LABEL),
                TEXTS.line(FORBIDDEN_CHARACTERS),
                TEXTS.line(A4A_FORBIDDEN_LANGUAGE, "['geel', 'heta', 'rood']"),
                TEXTS.line(A4A_SCORE_LANGUAGE, "['puntental']")),
                check.problems());
        assertEquals(List.of(TEXTS.line(A4A_OTHER_QUESTIONNAIRE, "['psqi']")), check.warnings());
    }

    @Test
    void aMissingFieldAndAHetaUnitNamingItself() {
        ObjectNode a = valid();
        a.remove("narrative");
        a.put("direction_note", "De antwoorden over HETA-gevoel wijzen dezelfde kant op.");

        Prompt2Turns.Check check = Prompt2A4a.check(a, new Prompt2A4a.Unit(Prompt2A4a.HETA, "HETA-6-CRH", List.of()), TEXTS);

        assertEquals(List.of(TEXTS.line(FIELDS_MISSING, "['narrative']")), check.problems());
    }

    @Test
    void emptyAxesWithManyAnswersAndTheMiddleOfEveryAxisAreWarnings() {
        Prompt2A4a.Unit four = new Prompt2A4a.Unit("A4a2_qest", "pss-10", List.of(json(
                "{'questions':[{'answer':'1'},{'answer':'2'},{'answer':'3'},{'answer':'4'}]}")));
        ObjectNode empty = valid();
        for (String axis : List.of("direction", "amplitude", "congruence")) {
            empty.put(axis, "");
            empty.put(axis + "_note", "Geen oordeel: te weinig.");
        }
        ObjectNode facts = empty.deepCopy().put("direction_note", "Geen oordeel omdat er weinig is.");
        ObjectNode middle = valid().put("direction", "ambivalent").put("amplitude", "middel").put("congruence", "partieel_congruent");

        assertEquals(List.of(TEXTS.line(A4A_EMPTY_WITH_ANSWERS, "['direction', 'amplitude', 'congruence']", "4", "4")), Prompt2A4a.check(empty, four, TEXTS).warnings());
        assertEquals(List.of(), Prompt2A4a.check(facts, four, TEXTS).warnings());
        assertEquals(List.of(TEXTS.line(A4A_ALL_MIDDLE)),
                Prompt2A4a.check(middle, four, TEXTS).warnings());
    }

    @Test
    void theModuleTakesTheHighestUncertaintyPerSubmoduleAndOverall() {
        ObjectNode item = Prompt2A4a.item(FSS, valid(), "");
        ObjectNode module = Prompt2A4a.module(Prompt2Turns.LOCKED, Map.of("A4a2_qest", List.of(item, item)),
                Map.of("A4a2_qest", List.of("Laag", "Gemiddeld"), "A4a1_ethos", List.of("", "Hoog")));

        assertEquals(List.of("qest_json_identifier", "heta_context", "direction", "direction_note", "amplitude",
                "amplitude_note", "congruence", "congruence_note", "narrative"), names(item));
        assertEquals("not_present", module.path("A4a1_ethos").path("status").asText());
        assertEquals("Hoog", module.path("A4a1_ethos").path("uncertainty_label").asText());
        assertEquals("optional_present", module.path("A4a2_qest").path("status").asText());
        assertEquals("Gemiddeld", module.path("A4a2_qest").path("uncertainty_label").asText());
        assertEquals("", module.path("A4a3_heta").path("uncertainty_label").asText());
        assertEquals("Hoog", module.path("uncertainty_label").asText());
    }

    @Test
    void withoutQuestionnairesTheModuleIsNotPresent() {
        Prompt2Turns.ModuleRun run = Prompt2A4a.run(List.of(), null, null);

        assertEquals("locked_not_present", run.lock());
        assertEquals(List.of("A4a.json"), List.copyOf(run.files().keySet()));
        assertTrue(run.files().get("A4a.json").startsWith("{\n \"module_id\": \"A4a_QUEST\",\n \"status\": \"not_present\""));
    }

    private static List<String> names(JsonNode node) {
        List<String> out = new ArrayList<>();
        node.fieldNames().forEachRemaining(name -> out.add(name));
        return out;
    }

    private static List<String> narrative(JsonNode answer) {
        List<String> out = new ArrayList<>();
        answer.get("narrative").forEach(sentence -> out.add(sentence.textValue()));
        return out;
    }
}
