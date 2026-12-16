package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2TestTexts.TEXTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Jan's A4e rules (p2_a4e.py) on made-up module outcomes; the replay test covers his own runs. */
class Prompt2A4eTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String DOC07 = """
            | **Nr** | **Vragenlijst** | **QEST-JSON** | **Doel** |
            | --- | --- | --- | --- |
            | 1 | **Slaap** index | psqi | Verzamelt   slaapkwaliteit  en duur |
            | 2 | Stress | pss-10 | ervaren stress |
            """;

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text.replace('\'', '"'));
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static Prompt2A4e.Locked locked(String run, String output, Map<String, String> files) {
        ObjectNode node = (ObjectNode) json(output);
        return new Prompt2A4e.Locked(run, new Prompt2Turns.ModuleRun(node, node.path("module_lock_status").asText(), files));
    }

    private static Prompt2A4e.Unit unit(String ref, String module, String uncertainty, String heta) {
        return new Prompt2A4e.Unit(ref, module, "run " + module, "gebied", "inhoud", uncertainty, heta);
    }

    private static final List<Prompt2A4e.Unit> UNITS = List.of(unit("BRON_A4a_01", "A4a", "Laag", "Leptine"),
            unit("BRON_A4b_01", "A4b", "Gemiddeld", ""), unit("BRON_A4d_01", "A4d", "Hoog", ""));

    /** An answer with one observation of these fields that cites every unit, plus the overall uncertainty. */
    private static JsonNode answer(String observation) {
        return json("{'observations':[" + observation + "],'uncertainty_label':'Hoog'}");
    }

    private static String obs(String text, String refs, String relation, String uncertainty, String note) {
        return "{'text':'" + text + "','source_refs':[" + refs + "],'relation':'" + relation + "','uncertainty_label':'"
                + uncertainty + "','uncertainty_note':'" + note + "'}";
    }

    private static final String ALL = "'BRON_A4a_01','BRON_A4b_01','BRON_A4d_01'";

    @Test
    void aValidObservationHasNoProblems() {
        Prompt2Turns.Check check = Prompt2A4e.check(answer(obs("Er is een lage stemming die over de dag wisselt.", ALL,
                "convergent", "Hoog", "")), UNITS, DOC07, TEXTS);

        assertEquals(List.of(), check.problems());
        assertEquals(List.of(), check.warnings());
    }

    @Test
    void sourcesRelationAndUncertaintyFollowJansRules() {
        JsonNode a = json("{'observations':[" + obs("Er is een lage stemming die over de dag wisselt.",
                "'BRON_A4a_01','BRON_X'", "enkelvoudig", "Laag", "") + ","
                + obs("Er is een lage stemming die over de dag wisselt.", "'BRON_A4d_01'", "discrepant", "Gemiddeld", "kort")
                + ",'tekst'], 'extra': 1}");

        assertEquals(List.of(
                TEXTS.line(FIELDS_MISSING, "['uncertainty_label']"),
                TEXTS.line(A4E_SOURCE_REFS, TEXTS.line(A4E_OBSERVATION, "1"), "['BRON_X']"),
                TEXTS.line(A4E_RELATION_SINGLE, TEXTS.line(A4E_OBSERVATION, "1")),
                TEXTS.line(A4E_RELATION_SINGLE, TEXTS.line(A4E_OBSERVATION, "2")),
                TEXTS.line(A4E_UNCERTAINTY_LOWERED, TEXTS.line(A4E_OBSERVATION, "2"), "Gemiddeld", "Hoog"),
                TEXTS.line(A4E_NOTE_MISSING, TEXTS.line(A4E_OBSERVATION, "2")),
                TEXTS.line(ITEM_NO_OBJECT, TEXTS.line(A4E_OBSERVATION, "3")),
                TEXTS.line(A4E_UNUSED_SOURCES, "['BRON_A4b_01']"),
                TEXTS.line(A4E_OVERALL_UNCERTAINTY)),
                Prompt2A4e.check(a, UNITS, DOC07, TEXTS).problems());
    }

    @Test
    void fieldsOutsideTheContractAndAnUnknownRelationAreNamed() {
        JsonNode a = answer("{'text':'Er is een lage stemming die over de dag wisselt.','source_refs':[" + ALL + "],"
                + "'relation':null,'uncertainty_label':'Hoog','bron':1}");

        assertEquals(List.of(
                TEXTS.line(ITEM_FIELDS_MISSING, TEXTS.line(A4E_OBSERVATION, "1"), "['uncertainty_note']"),
                TEXTS.line(ITEM_FIELDS_EXTRA, TEXTS.line(A4E_OBSERVATION, "1"), "['bron']"),
                TEXTS.line(A4E_RELATION, TEXTS.line(A4E_OBSERVATION, "1"), "None", "enkelvoudig, convergent, discrepant, begrenzend")),
                Prompt2A4e.check(a, UNITS, DOC07, TEXTS).problems());
    }

    @Test
    void moduleLanguageForbiddenWordsQuestionnairesAndHetaNamesAreRefused() {
        String text = "Rood ritme <maar> de PSQI en Leptine tonen een overdrive en geremd patroon";

        assertEquals(List.of(
                TEXTS.line(ITEM_FORBIDDEN_CHARACTERS, TEXTS.line(A4E_OBSERVATION, "1")),
                TEXTS.line(A4E_MODULE_LANGUAGE, TEXTS.line(A4E_OBSERVATION, "1"), "['geremd', 'overdrive']"),
                TEXTS.line(A4E_FORBIDDEN_LANGUAGE, TEXTS.line(A4E_OBSERVATION, "1"), "['rood']"),
                TEXTS.line(A4E_NAMES_QUESTIONNAIRE, TEXTS.line(A4E_OBSERVATION, "1"), "['psqi']"),
                TEXTS.line(A4E_NAMES_HETA, TEXTS.line(A4E_OBSERVATION, "1"), "['Leptine']")),
                Prompt2A4e.check(answer(obs(text, ALL, "convergent", "Hoog", "")), UNITS, DOC07, TEXTS).problems());
    }

    @Test
    void shortLabelsCountOnlyAsWholeWordsAndAnIndexCompoundIsAMeasuredQuantity() {
        String text = "De rapportband en de HOMA-index liggen boven de referentie";
        assertEquals(List.of(), Prompt2A4e.check(answer(obs(text, ALL, "convergent", "Hoog", "")), UNITS, DOC07, TEXTS).problems());

        assertEquals(List.of(TEXTS.line(A4E_MODULE_LANGUAGE, TEXTS.line(A4E_OBSERVATION, "1"), "['index']"),
                        TEXTS.line(A4E_UNUSED_SOURCES, "['BRON_A4d_01']")),
                Prompt2A4e.check(answer(obs(text, "'BRON_A4a_01','BRON_A4b_01'", "convergent", "Hoog", "")), UNITS,
                        DOC07, TEXTS).problems());
    }

    @Test
    void aValueWithAUnitInALabObservationAndASourceRefInTheTextAreWarnings() {
        String text = "Vitamine D is 42 nmol/L, onder de referentie (BRON_A4d_01)";

        Prompt2Turns.Check check = Prompt2A4e.check(answer(obs(text, ALL, "convergent", "Hoog", "")), UNITS, DOC07, TEXTS);

        assertEquals(List.of(TEXTS.line(A4E_MODULE_LANGUAGE, TEXTS.line(A4E_OBSERVATION, "1"), "['a4d']")),
                check.problems(), "a reference in the text also names its module");
        assertEquals(List.of(
                TEXTS.line(A4E_MEASURED_VALUE, TEXTS.line(A4E_OBSERVATION, "1"), "42 nmol"),
                TEXTS.line(A4E_NAMES_SOURCE, TEXTS.line(A4E_OBSERVATION, "1"))), check.warnings());
    }

    @Test
    void questionnaireNamesAreTheDoc07IdentifiersWithADigitOrDashOrAKnownShortName() {
        assertEquals(Set.of("qest-json", "psqi", "pss-10"), Prompt2A4e.questionnaireNames(DOC07), "the header cell QEST-JSON too, as in Jan's rule");
    }

    @Test
    void aQuestionnaireGetsItsDoc07AreaAndAHetaModuleNoName() {
        assertEquals(TEXTS.line(A4E_AREA_QUESTIONS, "slaapkwaliteit en duur"),
                Prompt2A4e.a4aLabel(json("{'qest_json_identifier':'psqi'}"), DOC07, TEXTS));
        assertEquals(TEXTS.line(A4E_AREA_OTHER), Prompt2A4e.a4aLabel(json("{'qest_json_identifier':'onbekend'}"), DOC07, TEXTS));
        assertEquals(TEXTS.line(A4E_AREA_HETA),
                Prompt2A4e.a4aLabel(json("{'heta_json_identifier':'HETA-13-LEP'}"), DOC07, TEXTS));
    }

    @Test
    void sourceUnitsTakeOnlyTheNeutralPartsWithTheirReferences() {
        Map<String, Prompt2A4e.Locked> lock = new LinkedHashMap<>();
        lock.put("A4a", locked("run02", "{'status':'present','module_lock_status':'locked_valid',"
                + "'A4a2_qest':{'items':[{'qest_json_identifier':'psqi','direction':'dempend','amplitude':'',"
                + "'congruence_note':'past','narrative':['a','b'],'answers':'geheim'}]},"
                + "'A4a3_heta':{'items':[{'heta_json_identifier':'HETA-13-LEP','heta_context':['HETA 13.2 Leptine resistentie']}]}}",
                Map.of("A4a_psqi.answer.json", "{\"uncertainty_label\":\"Gemiddeld\"}")));
        lock.put("A4b", locked("run01", "{'status':'present','module_lock_status':'locked_valid','uncertainty_label':'Laag',"
                + "'sections':{'overall_pattern':'patroon','summary':'kort'},'summary_components':{'direction':'','intensity':2}}",
                Map.of()));
        lock.put("A4c", locked("run01", "{'status':'not_present','module_lock_status':'locked_not_present'}", Map.of()));

        List<Prompt2A4e.Unit> units = Prompt2A4e.sourceUnits(lock, DOC07, TEXTS);

        assertEquals(List.of("BRON_A4a_01", "BRON_A4a_02", "BRON_A4b_01"), units.stream().map(u -> u.ref()).toList());
        Prompt2A4e.Unit psqi = units.get(0);
        assertEquals("run02 A4a2_qest psqi", psqi.trace());
        assertEquals("Gemiddeld", psqi.uncertaintyLabel());
        assertEquals(TEXTS.line(A4E_CONTENT_A4A, "direction: dempend; amplitude: geen oordeel; congruence: geen oordeel", "past", "a b"), psqi.content());
        assertFalse(psqi.content().contains("geheim"));
        assertEquals("Hoog", units.get(1).uncertaintyLabel(), "no answer file: the highest uncertainty");
        assertEquals("Leptine resistentie", units.get(1).hetaName());
        assertEquals(TEXTS.line(A4E_CONTENT_A4B, "geen", "2", "-", "patroon", "kort"),
                units.get(2).content());
        assertEquals("ref\tmodule\tbron\tgebied\tonzekerheid\nBRON_A4a_01\tA4a\trun02 A4a2_qest psqi\t"
                + TEXTS.line(A4E_AREA_QUESTIONS, "slaapkwaliteit en duur") + "\tGemiddeld\n", Prompt2A4e.mappingTsv(units.subList(0, 1)));
    }

    @Test
    void aPresentModuleThatIsNotLockedStopsA4e() {
        Prompt2Release release = Prompt2TestFiles.release();
        Map<String, Prompt2A4e.Locked> lock = Map.of("A4b",
                locked("run03", "{'status':'present','module_lock_status':'invalid_not_locked'}", Map.of()));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Prompt2A4e.run(lock, "CASE", release, null));
        assertEquals(TEXTS.line(A4E_STOPPED, TEXTS.line(A4E_MODULE_NOT_LOCKED, "A4b", "run03", "invalid_not_locked")), e.getMessage());
        assertThrows(IllegalStateException.class, () -> Prompt2A4e.run(Map.of(), "CASE", release, null));
    }

    @Test
    void aValidAnswerBecomesThePrompt1Source() {
        JsonNode a = answer(obs("Er is een lage stemming die over de dag wisselt.", ALL, "convergent", "Hoog", "toelichting"));

        assertEquals(json("{'document_type':'a4e_observation_space','client_name':'','title':'" + TEXTS.line(A4E_TITLE) + "',"
                        + "'case_id':'CASE','structured_data':{'observations':[{'observation':'Er is een lage stemming die over de dag wisselt.',"
                        + "'bronnen':'BRON_A4a_01, BRON_A4b_01, BRON_A4d_01','relatie':'convergent','onzekerheid':'Hoog',"
                        + "'onzekerheid_toelichting':'toelichting'}]}}"),
                Prompt2A4e.prompt1Source(a, "CASE", TEXTS));
        assertTrue(Prompt2Py.dumpsIndent1(Prompt2A4e.prompt1Source(a, "CASE", TEXTS)).startsWith("{\n \"document_type\""));
    }
}
