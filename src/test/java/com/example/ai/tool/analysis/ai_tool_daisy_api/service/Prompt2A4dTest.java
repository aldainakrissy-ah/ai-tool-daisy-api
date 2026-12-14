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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Jan's A4d rules (p2_a4d.py) on made-up reports; the replay test covers his own runs. */
class Prompt2A4dTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text.replace('\'', '"'));
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** An iodine report with these results (test name → value; null = not determined). */
    private static JsonNode iodine(Object... testsAndValues) {
        ObjectNode lab = (ObjectNode) json("{'canonical_lab_analysis':'Jodium test',"
                + "'lab_type':'urine','sample':{'collection_date':'2026-01-01'},'structured_data':{'results':[]}}");
        for (int i = 0; i < testsAndValues.length; i += 2) {
            ObjectNode r = ((com.fasterxml.jackson.databind.node.ArrayNode) lab.path("structured_data").get("results")).addObject();
            r.put("test", (String) testsAndValues[i]);
            if (testsAndValues[i + 1] == null) {
                r.putNull("value");
            } else {
                r.put("value", ((Number) testsAndValues[i + 1]).doubleValue());
            }
        }
        return lab;
    }

    private static List<String> classes(JsonNode lab) {
        return Prompt2A4d.iodineRules(lab, TEXTS).classifications().stream()
                .map(c -> c.code() + " (" + c.role() + "): " + c.criterion()).toList();
    }

    @Test
    void lowLoadingWithBromideAndChloride() {
        JsonNode lab = iodine("Iodide spot", 0.1, "Iodide loading %", 85, "Bromide spot", 6, "Bromide 24h", 2,
                "Chloride spot", 1.0);

        assertEquals(List.of(
                "iodine_loading_low_body_pool_primary (primary): " + TEXTS.line(A4D_LOADING_LOW, "85"),
                "iodine_spot_deficient (secondary): " + TEXTS.line(A4D_SPOT, "0,1", TEXTS.line(A4D_SPOT_DEFICIENT)),
                "bromide_competition_relevant (secondary): " + TEXTS.line(A4D_HALOGEN_RELEVANT, "bromide", "6", "2"),
                "chloride_within_reference_context (context): "
                        + TEXTS.line(A4D_CHLORIDE, "spot", "1", "mg/L", "binnen", "0,888", "1,42", "mg/L"),
                "halogen_panel_partial (limitation): " + TEXTS.line(A4D_PANEL, "bromide, chloride")), classes(lab));
        assertEquals(List.of(TEXTS.line(A4D_HALOGEN_NOT_ASSESSABLE, "fluoride", "fluoride")),
                Prompt2A4d.iodineRules(lab, TEXTS).notAssessable());
    }

    @Test
    void sufficientLoadingWithALowSpotIsARelationShift() {
        JsonNode lab = iodine("Iodide spot", 0.2, "Iodide loading %", 95);

        assertEquals(List.of(
                "iodine_spot_loading_relation_shift (primary): " + TEXTS.line(A4D_RELATION_SHIFT, "95", "0,2"),
                "iodine_spot_low_or_suboptimal (secondary): " + TEXTS.line(A4D_SPOT, "0,2", "0,15–0,30"),
                "iodine_loading_sufficient_excretion (secondary): " + TEXTS.line(A4D_LOADING_SUFFICIENT, "95"),
                "halogen_panel_not_assessable (limitation): " + TEXTS.line(A4D_PANEL, "geen")), classes(lab));
        assertEquals(List.of(TEXTS.line(A4D_HALOGEN_NOT_ASSESSABLE, "bromide", "bromide"),
                        TEXTS.line(A4D_HALOGEN_NOT_ASSESSABLE, "fluoride", "fluoride"),
                        TEXTS.line(A4D_CHLORIDE_NOT_ASSESSABLE)),
                Prompt2A4d.iodineRules(lab, TEXTS).notAssessable());
    }

    @Test
    void missingLoadingAndAHalfFluoridePair() {
        JsonNode lab = iodine("Iodide spot", 0.5, "Iodide loading %", null, "Bromide spot", 1, "Bromide 24h", 1,
                "Fluoride spot", 0.5, "Chloride 24h", 10);

        assertEquals(List.of(
                "iodine_loading_not_assessable (primary): " + TEXTS.line(A4D_LOADING_MISSING),
                "iodine_spot_supplementation_signal (secondary): " + TEXTS.line(A4D_SPOT, "0,5", TEXTS.line(A4D_SPOT_HIGH)),
                "bromide_competition_not_prominent (context): " + TEXTS.line(A4D_HALOGEN_NOT_PROMINENT, "bromide", "1", "5", "1", "5"),
                "chloride_high_excretion_context (secondary): "
                        + TEXTS.line(A4D_CHLORIDE, "24-uurs", "10", "mg", "boven", "3,9", "8,9", "mg")),
                classes(lab));
        assertEquals(List.of(TEXTS.line(A4D_RELATION_NOT_ASSESSABLE),
                        TEXTS.line(A4D_HALOGEN_ONE_VALUE, "fluoride_competition", "fluoride")),
                Prompt2A4d.iodineRules(lab, TEXTS).notAssessable());
        assertTrue(Prompt2A4d.classesBlock(lab, TEXTS).endsWith("\n" + TEXTS.line(A4D_NOT_ASSESSABLE) + "\n- "
                + TEXTS.line(A4D_RELATION_NOT_ASSESSABLE) + "\n- " + TEXTS.line(A4D_HALOGEN_ONE_VALUE, "fluoride_competition", "fluoride")));
    }

    @Test
    void theRouteTakesTheMoreSpecificAnalysisFirst() {
        assertEquals("23:5.3", Prompt2A4d.route(json("{'canonical_lab_analysis':'Cortisol stress profiel'}"), TEXTS).docKey());
        assertEquals("23:5.4", Prompt2A4d.route(json("{'canonical_lab_analysis':'x','source_file':'Test IR Combi.pdf'}"), TEXTS).docKey());
        assertEquals("23:5.4", Prompt2A4d.route(json("{'canonical_lab_analysis':'ir_combi'}"), TEXTS).docKey());
        assertEquals("23:5.8", Prompt2A4d.route(json("{'canonical_lab_analysis':'Jodium belasting'}"), TEXTS).docKey());
        assertNull(Prompt2A4d.route(json("{'canonical_lab_analysis':'Bloedbeeld'}"), TEXTS));
    }

    @Test
    void theBackendSetsTheFixedFields() {
        JsonNode lab = json("{'lab_type':'serum','laboratory':'Lab X','sample':{'collection_date':'2026-01-01',"
                + "'receipt_date':'2026-01-02','report_date':'2026-01-05'}}");
        Prompt2A4d.Route route = Prompt2A4d.routes(TEXTS).get(3);

        assertEquals("{\"lab_report_id\": \"LAB_ir\", \"canonical_lab_analysis\": \"Analysis 23:5.4\", "
                        + "\"lab_type\": \"other\", \"lab_name\": \"Lab X\", \"sample_timeframe\": \"afname 2026-01-01; rapport 2026-01-05\", "
                        + "\"analysis_module_id\": \"A4D_IR_COMBI\"}",
                Prompt2Py.dumps(Prompt2A4d.fixedFields(lab, "ir", route, TEXTS)));
        assertEquals("lab_ir", Prompt2A4d.fixedFields(json("{}"), "lab_ir", route, TEXTS).get("lab_report_id").asText());
        assertEquals(TEXTS.line(A4D_NO_TIMEFRAME), Prompt2A4d.fixedFields(json("{}"), "lab_ir", route, TEXTS).get("sample_timeframe").asText());
    }

    @Test
    void theClientsNameAndBirthDateAreRedactedAlsoInOcrVariants() {
        assertEquals("Rapport voor CLIENT, CLIENT geboren GEBOORTEDATUM, afname 01-02-2026 (CLIENT)",
                Prompt2A4d.redact("Rapport voor Jansen, Jan geboren 12-03-1970, afname 01-02-2026 (Jansem)", "Jan Jansen", 2026));
        assertEquals("Ab is geen naam", Prompt2A4d.redact("Ab is geen naam", "Ab Cd", 2026));
    }

    @Test
    void repeatingHeadersAndLiteratureLinesLeaveThePages() {
        List<JsonNode> pages = List.of(
                json("{'page':1,'text':'Lab Kop\\nWaarde 1,5 mg'}"),
                json("{'page':2,'text':'Lab Kop\\nSmith J. 2019; 12: 34-40\\nZie doi 1.5 mg/L'}"),
                json("{'page':3,'text':'  Lab Kop  \\nEinde'}"));

        assertEquals(List.of("Lab Kop\nWaarde 1,5 mg", "Zie doi 1.5 mg/L", "Einde"),
                Prompt2A4d.cleanPages(pages).stream().map(p -> p.get("text").asText()).toList());
    }

    @Test
    void numbersAreNormalisedAsJansCheckDoes() {
        assertEquals(Set.of("1", "1.5", "100", "0"), Prompt2A4d.numbers("100 en 1,50 en 100.0 en 0.0"));
    }

    private static ObjectNode answer() {
        return (ObjectNode) json("{'measurement_context':'Meting in urine.','module_interpretation':{"
                + "'status_classifications':[],'not_assessable':['niet te bepalen']},'observed_patterns':[],"
                + "'relational_interpretation':'','neutral_observation_patterns':[],'uncertainty_label':'Hoog',"
                + "'uncertainty_basis':['weinig waarden']}");
    }

    @Test
    void theChecksNameEveryProblem() {
        JsonNode lab = iodine("Iodide spot", 0.1, "Iodide loading %", 85, "Bromide spot", 6, "Bromide 24h", 2,
                "Chloride spot", 1.0);
        ObjectNode a = answer();
        a.set("module_interpretation", json("{'status_classifications':["
                + "{'label':'iodine_loading_low_body_pool_primary','role':'secondary','criteria_met':['85% onder 90%']},"
                + "{'label':'made_up_code: x','role':'boss','criteria_met':[]}],'not_assessable':[]}"));
        a.put("relational_interpretation", "Volgens HOMA en IE's is dit rood; geel.");
        a.putArray("neutral_observation_patterns").add("waarde 12");
        a.put("uncertainty_label", "Laag");
        a.putArray("uncertainty_basis");
        a.put("extra", 1);

        Prompt2Turns.Check check = Prompt2A4d.check(a, lab, "", TEXTS);

        assertEquals(List.of(
                TEXTS.line(A4D_FIELDS_EXTRA, "['extra']"),
                TEXTS.line(A4D_ROLE, "made_up_code: x"),
                TEXTS.line(A4D_NO_CRITERIA, "made_up_code: x"),
                TEXTS.line(A4D_NO_UNCERTAINTY_BASIS),
                TEXTS.line(A4D_FORBIDDEN_LANGUAGE, "['rood']"),
                TEXTS.line(A4D_NAMES_IES),
                TEXTS.line(A4D_HOMA),
                TEXTS.line(A4D_CLASS_ROLE, "iodine_loading_low_body_pool_primary", "primary"),
                TEXTS.line(A4D_CLASS_MISSING, "iodine_spot_deficient", "secondary"),
                TEXTS.line(A4D_CLASS_MISSING, "bromide_competition_relevant", "secondary"),
                TEXTS.line(A4D_CLASS_MISSING, "chloride_within_reference_context", "context"),
                TEXTS.line(A4D_CLASS_MISSING, "halogen_panel_partial", "limitation"),
                TEXTS.line(A4D_CLASS_UNKNOWN, "made_up_code")), check.problems());
        assertEquals(List.of(TEXTS.line(A4D_CAUTION_FOUND, "geel"),
                TEXTS.line(A4D_NUMBERS_IN_PATTERNS)),
                check.warnings());
    }

    @Test
    void reportsWithoutValuesOrFromOcrLimitTheUncertainty() {
        JsonNode noValues = json("{'canonical_lab_analysis':'Maagzuur','extraction_status':'alleen_toelichting_geen_waarden'}");
        ObjectNode a = answer().put("uncertainty_label", "Gemiddeld");
        ((ObjectNode) a.get("module_interpretation")).putArray("not_assessable");
        JsonNode ocr = json("{'canonical_lab_analysis':'Maagzuur','extraction_status':'ruwe_tekst_te_controleren'}");

        assertEquals(List.of(TEXTS.line(A4D_NO_VALUES_UNCERTAINTY),
                TEXTS.line(A4D_NO_VALUES_NOT_ASSESSABLE),
                TEXTS.line(A4D_EMPTY_OUTCOME)), Prompt2A4d.check(a, noValues, "", TEXTS).problems());
        assertEquals(List.of(TEXTS.line(A4D_OCR_UNCERTAINTY)),
                Prompt2A4d.check(answer().put("uncertainty_label", "Laag"), ocr, "", TEXTS).problems());
        assertEquals(List.of(TEXTS.line(A4D_INTERPRETATION_LISTS),
                        TEXTS.line(A4D_EMPTY_OUTCOME)),
                Prompt2A4d.check(answer().put("module_interpretation", ""), ocr, "", TEXTS).problems());
    }

    @Test
    void numbersInTheCriteriaThatAreNotInTheSourceAreAWarning() {
        ObjectNode a = answer();
        a.set("module_interpretation", json("{'status_classifications':[{'label':'Laag','role':'primary',"
                + "'criteria_met':['waarde 0,75 boven 0,5 en 7'],'criteria_not_met':['grens 12,5']}],'not_assessable':[]}"));

        assertEquals(List.of(TEXTS.line(A4D_UNKNOWN_NUMBERS, "['0.5', '0.75']")),
                Prompt2A4d.check(a, json("{'canonical_lab_analysis':'Maagzuur','value':1}"), "grens 12,5", TEXTS).warnings());
    }

    @Test
    void theModuleHasAReportPerRecognisedLab() throws IOException {
        Map<String, String[]> files = new LinkedHashMap<>(Prompt2TestFiles.files());
        Prompt2Release release = Prompt2Release.of(null, "test", Prompt2TestFiles.texts(files));
        String answer = answer().toString();
        Prompt2Turns turns = new Prompt2Turns((label, instructions, input, previous, schema) -> new Prompt2Turns.Reply(answer, "r", null), TEXTS);

        Prompt2Turns.ModuleRun run = Prompt2A4d.run(List.of(
                new Prompt2A4d.Report("LAB_maag", json("{'canonical_lab_analysis':'Maagzuur','lab_type':'stool'}")),
                new Prompt2A4d.Report("LAB_bloed", json("{'canonical_lab_analysis':'Bloedbeeld'}"))), release, turns);

        assertEquals(Prompt2Turns.LOCKED, run.lock());
        assertEquals(List.of("A4d_LAB_maag.sm.txt", "A4d_LAB_maag.prompt.txt", "antwoord_A4d_LAB_maag.txt",
                "A4d_LAB_maag_controle.txt", "A4d_LAB_maag.answer.json", "A4d.json"), List.copyOf(run.files().keySet()));
        JsonNode report = run.output().path("sections").path("lab_reports").get(0);
        assertEquals(1, run.output().path("sections").path("lab_reports").size());
        assertEquals("A4D_MAAGZUUR", report.get("analysis_module_id").asText());
        assertEquals("stool", report.get("lab_type").asText());
        assertEquals("Hoog", report.get("uncertainty_label").asText());
        assertTrue(run.files().get("A4d_LAB_maag.prompt.txt").contains("\nKEY: 23:5.5\n"));
    }

    @Test
    void onlyUnrecognisedReportsLeaveTheModuleUnlockedAndNoReportsMakeItNotPresent() {
        Prompt2Turns.ModuleRun run = Prompt2A4d.run(List.of(new Prompt2A4d.Report("LAB_x", json("{'canonical_lab_analysis':'Bloedbeeld'}"))),
                Prompt2Release.of(null, "test", Prompt2TestFiles.texts(Prompt2TestFiles.files())), null);

        assertEquals(Prompt2Turns.NOT_LOCKED, run.lock());
        assertEquals(0, run.output().path("sections").path("lab_reports").size());
        assertEquals("locked_not_present", Prompt2A4d.run(List.of(), null, null).lock());
    }
}
