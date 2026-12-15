package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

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

/** The backend rules of A5 (Jan's p2_a5 v0.7) on made-up data. */
class Prompt2A5Test {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A made-up doc 17: two tables (the second without the optional columns), an alias line. */
    private static final String DOC17 = """
            # 17 Test
            | Nr | Naam | Type | Module | Telt mee bij | Meting van |
            |---|---|---|---|---|---|
            | 1 | Haartest | other | A4b | | mineralen |
            | 2 | Bloedbeeld | blood | A4d | | cellen |
            | 3 | Ferritine | blood | A4d | Bloedbeeld; Haartest | ijzer |

            | Nr | Naam | Type | Module |
            |---|---|---|---|
            | 4 | Ontlasting | poep | A4d |
            | 5 | Harttest | other | A4c |

            Nr 2 heet ook Volledig bloedonderzoek.
            """;

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static Prompt2A4e.Locked locked(String run, String output) {
        ObjectNode node = (ObjectNode) json(output);
        return new Prompt2A4e.Locked(run, new Prompt2Turns.ModuleRun(node, node.path("module_lock_status").asText(), Map.of()));
    }

    private static Prompt2A5.Core core(String status, String a4eRun) {
        return new Prompt2A5.Core("p2_run02", json("{}"), json("{\"run_status\": \"" + status + "\"}"), a4eRun);
    }

    @Test
    void theGateWantsAValidCoreRunOnTheLockedA4e() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Prompt2A5.gate(List.of(), null, core("invalid", "r1"), TEXTS));
        assertEquals(TEXTS.line(A5_CORE_NOT_VALID, "p2_run02", "invalid"), e.getMessage());

        assertEquals(List.of("A4b in r0 is invalid", TEXTS.line(A5_NO_A4E)),
                Prompt2A5.gate(List.of("A4b in r0 is invalid"), null, core("valid", "r1"), TEXTS));
        assertEquals(List.of("A4e in r1 is invalid"),
                Prompt2A5.gate(List.of(), locked("r1", "{\"module_lock_status\": \"invalid\"}"), core("valid", "r1"), TEXTS));
        assertEquals(List.of("A4e in r1 is None"), Prompt2A5.gate(List.of(), locked("r1", "{}"), core("valid", "r1"), TEXTS));
        assertEquals(List.of(TEXTS.line(A5_CORE_OLDER, "p2_run02", "r3")),
                Prompt2A5.gate(List.of(), locked("r3", "{\"module_lock_status\": \"locked_valid\"}"), core("valid", "r1"), TEXTS));
        assertEquals(List.of(), Prompt2A5.gate(List.of(), locked("r1", "{\"module_lock_status\": \"locked_valid\"}"), core("valid", "r1"), TEXTS));
    }

    @Test
    void theLabIndexReadsColumnsByTheirHeaderAndTheAliases() {
        List<Prompt2A5.Lab> index = Prompt2A5.labIndex(DOC17, TEXTS);

        assertEquals(List.of(TEXTS.line(A5_HMA_NAME), "Bloedbeeld", "Ferritine", "Ontlasting", TEXTS.line(A5_HRV_NAME)),
                index.stream().map(lab -> lab.name()).toList());
        assertEquals(List.of("Bloedbeeld", TEXTS.line(A5_HMA_NAME)), index.get(2).presentWith());
        assertEquals("ijzer", index.get(2).measures());
        assertEquals("other", index.get(3).labType(), "a type outside the list is other");
        assertEquals("", index.get(3).measures(), "the second table has no such column");
        assertEquals(List.of("Volledig bloedonderzoek"), index.get(1).aliases());
    }

    @Test
    void theExistingSetCountsHmaHrvTheReportsByNameOrAliasAndWhatCountsAsPresent() {
        List<Prompt2A5.Lab> index = Prompt2A5.labIndex(DOC17, TEXTS);
        Map<String, Prompt2A4e.Locked> lock = new LinkedHashMap<>();
        lock.put("A4b", locked("r1", "{\"status\": \"present\"}"));
        lock.put("A4c", locked("r1", "{\"status\": \"not_present\"}"));
        lock.put("A4d", locked("r2", """
                {"status": "present", "sections": {"lab_reports": [
                  {"lab_report_id": "LAB_01", "canonical_lab_analysis": "Volledig  bloedonderzoek (2025)"},
                  {"lab_report_id": "LAB_02", "canonical_lab_analysis": "Onbekend"}]}}"""));

        Prompt2A5.Existing existing = Prompt2A5.existingSet(index, lock, false, TEXTS);

        assertEquals(Set.of(TEXTS.line(A5_HMA_NAME), "Bloedbeeld", "Ferritine"), existing.present());
        assertEquals(List.of(TEXTS.line(A5_REPORT_NOT_IN_INDEX, "LAB_02", "Onbekend")),
                existing.warnings());
        assertEquals(List.of("Ontlasting", TEXTS.line(A5_HRV_NAME)),
                Prompt2A5.candidates(index, existing.present()).stream().map(lab -> lab.name()).toList());
    }

    @Test
    void anHrvTheClientHasIsNotProposedWhenA4cDidNotAssessIt() {
        List<Prompt2A5.Lab> index = Prompt2A5.labIndex(DOC17, TEXTS);
        Map<String, Prompt2A4e.Locked> lock = Map.of("A4c", locked("r1", "{\"status\": \"not_present\"}"));

        Set<String> present = Prompt2A5.existingSet(index, lock, true, TEXTS).present();

        assertEquals(Set.of(TEXTS.line(A5_HRV_NAME)), present);
        assertFalse(Prompt2A5.candidates(index, present).stream().anyMatch(lab -> lab.name().equals(TEXTS.line(A5_HRV_NAME))));
    }

    @Test
    void theIntakeBlockHasTheAnsweredQuestionsAndOnlyTheHealthFieldsOfThePersonalData() {
        JsonNode intake = json("""
                {"structured_data": {"sections": [{"title": "Slaap", "questions": [
                  {"id": "q1", "question": "Hoe slaapt u?", "answer": ["slecht", "  onrustig  "]},
                  {"id": "q2", "question": "Leeg?", "answer": ""},
                  {"id": "", "question": "Zonder id", "answer": "x"}]}]}}""");
        JsonNode personal = json("""
                {"structured_data": {"first_name": "Test", "email": "t@example.org", "allergies": "noten",
                 "food_supplements": {"naam": "magnesium", "dosis": ""}}}""");

        Prompt2A5.Intake block = Prompt2A5.intakeBlock(intake, personal, TEXTS);

        assertEquals(Set.of("INTAKE_q1", "PERSONAL"), block.refs());
        assertEquals("""
                -- Slaap
                INTAKE_q1 | Hoe slaapt u?
                slecht; onrustig

                A5_PERSONAL
                food_supplements: naam: magnesium
                allergies: noten""", block.text());
        assertEquals(Set.of(), Prompt2A5.intakeBlock(null, null, TEXTS).refs());
    }

    private static List<Prompt2A5.Obs> observations() {
        return List.of(new Prompt2A5.Obs("OBS_01", json("{\"uncertainty_label\": \"Gemiddeld\", \"source_refs\": [\"BRON_A4b_01\"]}")),
                new Prompt2A5.Obs("OBS_02", json("{\"uncertainty_label\": \"Hoog\", \"source_refs\": [\"BRON_A4b_01\"]}")));
    }

    private static Prompt2Turns.Check check(String answer) {
        List<Prompt2A5.Lab> index = Prompt2A5.labIndex(DOC17, TEXTS);
        Set<String> present = Set.of(TEXTS.line(A5_HMA_NAME), "Bloedbeeld", "Ferritine");
        return Prompt2A5.check(json(answer), observations(), Prompt2A5.candidates(index, present), present, index,
                List.of("Leptine"), Set.of("INTAKE_q1", "PERSONAL"), TEXTS);
    }

    private static final String POINT = "{\"attention_category\": \"information_gap\", \"text\": \"Hoe ervaart de cliënt de ochtenden na een korte nacht?\", \"basis_refs\": [\"OBS_01\"]}";
    private static final String LAB = "{\"canonical_lab_analysis\": \"Ontlasting\", \"lab_type\": \"other\", \"attention_category\": \"information_gap\", \"rationale\": \"De vertering is in de beschikbare gegevens nog niet beschreven.\", \"basis_refs\": [\"INTAKE_q1\"]}";

    @Test
    void aValidAnswerPasses() {
        Prompt2Turns.Check c = check("{\"intake_attention_points\": [" + POINT + "], \"red_flags\": [], \"additional_lab_analysis\": ["
                + LAB + "], \"uncertainty_label\": \"Gemiddeld\"}");
        assertEquals(List.of(), c.problems());
    }

    @Test
    void theCheckNamesFieldsReferencesLabsLanguageAndUncertainty() {
        String flag = "{\"attention_category\": \"discrepancy\", \"text\": \"Het rood van hem is zichtbaar in het bloedbeeld van OBS_02.\", \"basis_refs\": [\"OBS_02\", \"OBS_09\"]}";
        String present = LAB.replace("Ontlasting", "Ferritine").replace("\"other\"", "\"blood\"");
        String wrongType = LAB.replace("\"other\"", "\"blood\"");
        List<String> p = check("{\"intake_attention_points\": [" + POINT + "], \"red_flags\": [" + flag
                + "], \"additional_lab_analysis\": [" + present + ", " + wrongType + ", " + wrongType
                + "], \"uncertainty_label\": \"Gemiddeld\", \"extra\": 1}").problems();

        assertTrue(p.contains(TEXTS.line(FIELDS_EXTRA, "['extra']")), p.toString());
        assertTrue(p.contains(TEXTS.line(A5_BASIS_REFS, "red_flags 1", "['OBS_09']")), p.toString());
        assertTrue(p.contains(TEXTS.line(A5_FORBIDDEN_LANGUAGE, "red_flags 1", "['rood']")), p.toString());
        assertTrue(p.contains(TEXTS.line(A5_PRONOUN, "red_flags 1")), p.toString());
        assertTrue(p.contains(TEXTS.line(A5_INTERNAL_REF, "red_flags 1")), p.toString());
        assertTrue(p.contains(TEXTS.line(A5_NAMES_ANALYSIS, "red_flags 1", "['bloedbeeld']")), p.toString());
        assertTrue(p.contains(TEXTS.line(A5_ALREADY_PRESENT, "additional_lab_analysis 1", "'Ferritine'")), p.toString());
        assertTrue(p.contains(TEXTS.line(A5_LAB_TYPE, "additional_lab_analysis 2", "'blood'", "other")), p.toString());
        assertTrue(p.contains(TEXTS.line(A5_SAME_CONTENT, "additional_lab_analysis 3", "additional_lab_analysis 2")), p.toString());
        assertTrue(p.contains(TEXTS.line(A5_DUPLICATE_ANALYSIS)), p.toString());
        assertTrue(p.contains(TEXTS.line(A5_UNCERTAINTY_LOWERED, "Gemiddeld", "Hoog")), p.toString());
    }

    @Test
    void aLabProposalOutsideTheCandidatesOrAskingToConfirmIsRefused() {
        String unknown = LAB.replace("Ontlasting", "Ontlasting (uitgebreid)");
        String confirm = LAB.replace("De vertering is", "Om dit blauw te kleuren: de vertering is");
        List<String> p = check("{\"intake_attention_points\": [], \"red_flags\": [], \"additional_lab_analysis\": [" + unknown
                + ", " + confirm + "], \"uncertainty_label\": \"Hoog\"}").problems();

        assertEquals(List.of(TEXTS.line(A5_NOT_A_CANDIDATE, "additional_lab_analysis 1", "'Ontlasting (uitgebreid)'"),
                TEXTS.line(A5_CONFIRMATION, "additional_lab_analysis 2", "['blauw']")), p);
    }

    @Test
    void twoRedFlagsOnTheSameAnalysisAreAWarning() {
        String flag = "{\"attention_category\": \"discrepancy\", \"text\": \"Het herstel na inspanning verloopt trager dan de belasting doet verwachten.\", \"basis_refs\": [\"OBS_01\"]}";
        String other = flag.replace("Het herstel", "De energie").replace("OBS_01", "OBS_02");
        Prompt2Turns.Check c = check("{\"intake_attention_points\": [], \"red_flags\": [" + flag + ", " + other
                + "], \"additional_lab_analysis\": [], \"uncertainty_label\": \"Hoog\"}");

        assertEquals(List.of(), c.problems());
        assertEquals(List.of(TEXTS.line(A5_FLAG_SAME_ANALYSIS, "red_flags 2", "BRON_A4b_01", "red_flags 1")), c.warnings());
    }

    @Test
    void thePlatformFormNumbersTheItemsAndNamesTheAnalysesBehindARedFlag() {
        JsonNode a5 = json("""
                {"intake_attention_points": [{"attention_category": "information_gap", "text": "t1", "basis_refs": ["A1"]}],
                 "red_flags": [{"attention_category": "discrepancy", "text": "t2", "basis_refs": ["OBS_01", "OBS_02"]},
                               {"attention_category": "discrepancy", "text": "t3", "basis_refs": ["INTAKE_q1"]}],
                 "additional_lab_analysis": [{"canonical_lab_analysis": "Ontlasting", "lab_type": "other",
                   "attention_category": "information_gap", "rationale": "t4", "basis_refs": ["A3"]}]}""");
        JsonNode observations = json("[{\"source_refs\": [\"BRON_A4b_01\", \"BRON_A4d_02\"]}, {\"source_refs\": [\"BRON_A4b_01\"]}]");
        List<Map<String, String>> rows = List.of(Map.of("ref", "BRON_A4b_01", "module", "A4b", "bron", "hma"),
                Map.of("ref", "BRON_A4d_02", "module", "A4d", "bron", "rapport LAB_01"));
        JsonNode reports = json("[{\"lab_report_id\": \"LAB_01\", \"analysis_module_id\": \"A4d_STOOL\", \"canonical_lab_analysis\": \"Ontlasting\"}]");

        ObjectNode out = Prompt2A5.production(a5, Map.of("Ontlasting", "A4d_STOOL"), Prompt2A5.obsAnalyses(observations, rows, reports, TEXTS));

        assertEquals(json("""
                {"intake_attention_points": [{"ID": "IAP_01", "attention_category": "information_gap", "text": "t1"}],
                 "red_flags": [{"ID": "RF_01", "title": "Haartest + Ontlasting", "analysis_module_id": "A4b_HMA + A4d_STOOL", "text": "t2"},
                               {"ID": "RF_02", "title": "", "analysis_module_id": "", "text": "t3"}],
                 "additional_lab_analysis": [{"ID": "LAB_01", "analysis_module_id": "A4d_STOOL", "title": "Ontlasting",
                   "lab_type": "other", "attention_category": "information_gap", "text": "t4"}]}"""), out);
        assertEquals(json("{\"intake_attention_points\": [], \"red_flags\": [], \"additional_lab_analysis\": []}"),
                Prompt2A5.production(null, Map.of(), Map.of()));
    }
}
