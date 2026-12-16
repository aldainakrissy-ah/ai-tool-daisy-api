package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2TestTexts.TEXTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The backend rules of the final step (Jan's p2_assemble v0.6c) on made-up data. */
class Prompt2AssembleTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String LOCKED = "\"module_lock_status\": \"locked_valid\"";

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

    @Test
    void theQuestionnaireTitleIsTheCellBeforeItsIdentifier() {
        String doc07 = "| Nr | Naam | ID |\n|---|---|---|\n| 1 | **Slaapvragenlijst** | QEST-01-SLP |\n";
        assertEquals("Slaapvragenlijst", Prompt2Assemble.qestTitle(doc07, "QEST-01-SLP"));
        assertEquals("QEST-99", Prompt2Assemble.qestTitle(doc07, "QEST-99"));
        assertEquals("1", Prompt2Assemble.qestTitle(doc07, "Slaapvragenlijst"), "Jan's rule: any cell after the first");
    }

    @Test
    void theHetaTitleIsItsNameWithTheIdentifier() {
        assertEquals("Leptine (HETA-13-LEP)", Prompt2Assemble.hetaTitle(json(
                "{\"heta_json_identifier\": \"HETA-13-LEP\", \"heta_context\": [\" \", \"HETA 22.43 Leptine\"]}")));
        assertEquals("HETA-13-LEP", Prompt2Assemble.hetaTitle(json("{\"heta_json_identifier\": \"HETA-13-LEP\"}")));
    }

    private static final String CORE_OUT = """
            {"date": "2026-12-01", "client-name": "Test", "A1": {"primary_ie": "IE 1", "secondary_ie": ["IE 2"],
             "teleonic_pattern": "p"}, "A3": {"direct": ["d"], "indirect": []}}""";

    private static Map<String, JsonNode> modules() {
        Map<String, JsonNode> mods = new LinkedHashMap<>();
        mods.put("A4a", json("""
                {"status": "present", "A4a2_qest": {"items": [{"qest_json_identifier": "QEST-01-SLP",
                  "narrative": ["een", " ", "twee", "drie", "vier"]}]},
                 "A4a3_heta": {"items": [{"heta_json_identifier": "HETA-13-LEP", "heta_context": ["HETA 22.43 Leptine"], "narrative": []}]}}"""));
        mods.put("A4b", json("{\"status\": \"not_present\"}"));
        mods.put("A4c", json("""
                {"status": "present", "rap_present": false, "sections": {"rap_profile": "x", "rap_index": "y", "summary": "s",
                 "global_load_recovery": "g"}, "domain_classifications": {"global_load_recovery": "matig"}}"""));
        mods.put("A4d", json("""
                {"status": "present", "sections": {"lab_reports": [
                  {"lab_report_id": "LAB_01", "analysis_module_id": "A4d_X", "canonical_lab_analysis": "X", "relational_interpretation": "  ",
                   "neutral_observation_patterns": ["p1", "", "p2"]},
                  {"lab_report_id": "LAB_02", "relational_interpretation": " r "}]}}"""));
        return mods;
    }

    @Test
    void thePlatformFormTakesEachModuleInItsFixedShape() {
        String doc07 = "| 1 | Slaapvragenlijst | QEST-01-SLP |";
        ObjectNode out = Prompt2Assemble.production(json(CORE_OUT), modules(), doc07, null, Map.of(), TEXTS);

        assertEquals(json("""
                [{"ID": "QEST-01-SLP", "title": "Slaapvragenlijst", "conclusion": ["een", "twee", "drie"]},
                 {"ID": "HETA-13-LEP", "title": "Leptine (HETA-13-LEP)", "conclusion": []}]"""), out.get("A4a"));
        assertTrue(out.get("A4b").isNull());
        JsonNode a4c = out.get("A4c");
        assertEquals(TEXTS.line(NO_RAP), a4c.get("rap_profile").asText());
        assertEquals("", a4c.get("rap_index").asText());
        assertEquals(json("{\"domain\": \"DOMAIN_LOAD_RECOVERY\", \"classification\": \"matig\", \"text\": \"g\"}"), a4c.get("domains").get(0));
        assertEquals(json("{\"domain\": \"DOMAIN_NIGHT\", \"classification\": \"\", \"text\": \"\"}"), a4c.get("domains").get(1));
        assertEquals(json("""
                [{"lab_report_id": "LAB_01", "analysis_module_id": "A4d_X", "title": "X", "interpretation": ["p1", "p2"],
                  "interpretation_kind": "neutral_observations"},
                 {"lab_report_id": "LAB_02", "analysis_module_id": "", "title": "", "interpretation": ["r"], "interpretation_kind": "relational"}]"""),
                out.get("A4d"));
        assertEquals(json("{\"primary_ie\": \"IE 1\", \"secondary_ie\": [\"IE 2\"]}"), out.get("A1"), "no teleonic pattern on the platform");
        assertEquals(3, out.get("A5").size());
    }

    private static Prompt2Assemble.CoreRun coreRun(String status) {
        String control = "{\"run_status\": \"" + status + "\", \"a1\": {\"primary_ie\": {\"ie_ref\": \"22.1\", \"ie_title\": \"IE 1\"}},"
                + " \"a3\": [{\"heta_ref\": \"22.43\", \"classification\": \"direct\"}], \"heta_json\": {\"22.43\": \"HETA-13-LEP\"}}";
        Map<String, String> files = new LinkedHashMap<>();
        files.put("manifest.tsv", "source_id\tsource_type\nS1\tpersonal_data\nS2\tintake_questionnaire\nS3\tmodule_output\n");
        files.put("observations.tsv", "observation_id\tsource_id\tsource_label\tsource_locator\tsource_value\n"
                + "O1\tS1\tfirst_name\tname\t\n"
                + "O2\tS1\tallergies\tallergies\t\n"
                + "O3\tS2\tq1\tsection 1/q1\t\n"
                + "O4\tS3\tobs\t\t{\"bronnen\": \"BRON_A4b_01; BRON_A4b_02\"}\n"
                + "O5\tS3\tobs\t\t{\"bronnen\": \"BRON_A4b_03, BRON_A4d_01\"}\n"
                + "O6\tS3\tobs\t\tnot json\n");
        files.put("meanings.tsv", "meaning_id\tobservation_id\tmeaning_type\tadmission\trecognized_meaning\tqualifications\tsource_excerpt\tadmission_basis\n"
                + "M001\tO1\tfact \tadmitted\tname\t\t\t\n"
                + "M002\tO2\tfact\tadmitted\tallergic  to\tnuts\t\t\n"
                + "M003n\tO3\tempty\tadmitted\t\t\t\t\n"
                + "M004\tO4\tfinding\t admitted\tlow\t\tx\ty\n"
                + "M005\tO5\tfinding\tadmitted\tmixed\t\t\t\n"
                + "M006\tO6\tfinding\tadmitted\tother\t\t\t\n");
        files.put("links.tsv", "link_id\tfrom_meaning_id\tto_meaning_id\trelation_type\tscope\n"
                + "L1\tM001\tM002\tsupports\t\nL2\tM003n\tM004\tsupports\t\nL3\tM004\tM005\t supports \ta  b\n");
        return new Prompt2Assemble.CoreRun(new Prompt2A5.Core("p2_run02", json(CORE_OUT), json(control), "p2_modules_run05"), files, "0.157");
    }

    private static Prompt2Assemble.Basis basis() {
        return new Prompt2Assemble.Basis(json("{\"case_id\": \"T\", \"run\": \"pg_run01\", \"sm_version\": \"v0.156\"}"),
                "meaning_id\tobservation_id\nM002\tO2\nM004\tO4\n");
    }

    @Test
    void theClosedMeaningsLeaveOutEmptyFieldsContactFieldsAndTheirLinks() {
        ObjectNode cm = Prompt2Assemble.closedMeanings(coreRun("valid"), basis(), "SM.md", "part text");

        assertEquals(json("{\"empty_field_meanings\": 1, \"contact_meanings\": 1, \"links\": 2}"), cm.get("excluded"));
        assertEquals(Prompt2Assemble.M_COLS.size(), cm.path("meanings").path("columns").size());
        assertEquals(json("""
                [["M002", "O2", "personal_data", "allergies", "allergies", "prompt1", "fact", "admitted", "allergic to", "nuts", "", ""],
                 ["M004", "O4", "measurement_A4b_HMA", "BRON_A4b_01,BRON_A4b_02", "obs", "prompt1", "finding", "admitted", "low", "", "x", "y"],
                 ["M005", "O5", "questionnaire_A4a", "BRON_A4b_03,BRON_A4d_01", "obs", "prompt2_core", "finding", "admitted", "mixed", "", "", ""],
                 ["M006", "O6", "questionnaire_A4a", "", "obs", "prompt2_core", "finding", "admitted", "other", "", "", ""]]"""),
                cm.path("meanings").get("rows"));
        assertEquals(json("[[\"L3\", \"M004\", \"M005\", \"supports\", \"a b\"]]"), cm.path("links").get("rows"));
        JsonNode provenance = cm.get("provenance");
        assertEquals("0.156", provenance.get("prompt1_sm_version").asText());
        assertEquals("p2_run02", provenance.get("prompt2_core_run").asText());
        assertEquals("0.157", provenance.get("prompt2_core_sm_version").asText());
        assertTrue(provenance.get("prompt2_sm_part").asText().matches("SM\\.md#P2_core sha256:[0-9a-f]{12}"));
    }

    private static Prompt2Release release(String schema) {
        Map<String, String[]> files = Prompt2TestFiles.files();
        for (String name : List.of(Prompt2TestFiles.PRODUCTION, Prompt2TestFiles.DEBUG, Prompt2TestFiles.PROMPT3)) {
            files.put(name, new String[]{files.get(name)[0], schema});
        }
        return Prompt2Release.of(null, "test", Prompt2TestFiles.texts(files));
    }

    private static Map<String, Prompt2A4e.Locked> lock() {
        Map<String, Prompt2A4e.Locked> lock = new LinkedHashMap<>();
        lock.put("A4a", locked("p2_modules_run04", "{\"status\": \"present\", " + LOCKED + "}"));
        lock.put("A4b", locked("p2_modules_run04", "{\"status\": \"not_present\", " + LOCKED + "}"));
        lock.put("A4e", locked("p2_modules_run05", "{" + LOCKED + "}"));
        return lock;
    }

    private static final Prompt2A4e.Locked A4E = locked("p2_modules_run05", "{" + LOCKED + ", \"observations\": [], \"uncertainty_label\": \"Laag\"}");

    private static Prompt2A4e.Locked a5(String coreRun, String status) {
        return locked("p2_modules_run06", "{\"module_lock_status\": \"" + status + "\", \"intake_attention_points\": [{\"text\": \"t\"}],"
                + " \"red_flags\": [], \"additional_lab_analysis\": [], \"uncertainty_label\": \"Laag\","
                + " \"a4_existing_analysis_set\": [\"HMA analyse\"], \"sources\": {\"core_run\": \"" + coreRun + "\", \"A4e\": \"p2_modules_run05\"}}");
    }

    @Test
    void aValidRunWritesTheThreeFilesWithTheirSources() {
        Prompt2Assemble.Result r = Prompt2Assemble.run(lock(), A4E, coreRun("valid"), basis(), a5("p2_run02", "locked_valid"),
                release("{\"type\": \"object\"}"));

        JsonNode control = r.control();
        assertEquals("valid", control.get("run_status").asText());
        assertEquals(json("""
                {"prompt1_basis": {"case_id": "T", "run": "pg_run01", "sm_version": "v0.156"}, "core_run": "p2_run02",
                 "modules": {"A4a": "p2_modules_run04", "A4b": "p2_modules_run04"}, "A4e": "p2_modules_run05", "A5": "p2_modules_run06"}"""),
                control.get("sources"), "A4e is no module of the lock");
        assertEquals(json(Prompt2Turns.notPresent("A4b").toString()), control.get("A4b"));
        assertEquals("valid", control.path("A5").path("status").asText());
        assertEquals(json("[{\"heta_ref\": \"22.43\", \"heta_json_identifier\": \"HETA-13-LEP\", \"heta_name\": \"\", \"classification\": \"direct\","
                + " \"decision_route\": \"\", \"decisive_meaning_ids\": [], \"basis\": \"\"}]"), control.path("A3").get("a3_decisions"));
        assertEquals("IAP_01", r.production().path("A5").path("intake_attention_points").path(0).path("ID").asText());
        assertEquals(List.of("prompt_id", "client-name", "run_status", "failure_code", "validation_errors", "A4a", "A4b", "A4c", "A4d",
                "closed_meanings"), fieldNames(r.prompt3()), "no date, A1-A3, A4e, A5 or sources for Prompt 3");
        assertEquals(List.of("output.json", "output_controle.json", "input_prompt3.json"), List.copyOf(r.files().keySet()));
        assertTrue(r.files().values().stream().allMatch(text -> text.endsWith("}\n")));
        assertTrue(r.notes().isEmpty());
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(n -> names.add(n));
        return names;
    }

    @Test
    void anA5OfAnotherCoreRunIsLeftOutAndAnA5ThatIsNotLockedMakesTheRunInvalid() {
        Prompt2Assemble.Result other = Prompt2Assemble.run(lock(), A4E, coreRun("valid"), basis(), a5("p2_run01", "locked_valid"),
                release("{\"type\": \"object\"}"));
        assertEquals("not_performed", other.control().path("A5").path("status").asText());
        assertEquals("", other.control().path("sources").path("A5").asText());
        assertEquals("valid", other.control().get("run_status").asText());
        assertEquals(List.of(TEXTS.line(A5_OTHER_RUN, "p2_modules_run06", "p2_run01", "p2_modules_run05", "p2_run02", "p2_modules_run05")), other.notes());
        assertEquals(0, other.production().path("A5").path("intake_attention_points").size());

        Prompt2Assemble.Result invalid = Prompt2Assemble.run(lock(), A4E, coreRun("valid"), basis(), a5("p2_run02", "invalid"),
                release("{\"type\": \"object\"}"));
        assertEquals("invalid", invalid.control().get("run_status").asText());
        assertEquals("invalid", invalid.control().path("A5").path("status").asText());
        assertEquals(0, invalid.control().path("A5").path("intake_attention_points").size());
        assertEquals(json("[\"A5: p2_modules_run06 is invalid\"]"), invalid.control().get("validation_errors"));
        assertEquals(json("[\"A5: p2_modules_run06 is invalid\"]"), invalid.prompt3().get("validation_errors"));
        assertEquals("invalid", invalid.prompt3().get("run_status").asText());
    }

    @Test
    void aSchemaErrorMakesTheRunInvalidWithItsReason() {
        Prompt2Assemble.Result r = Prompt2Assemble.run(lock(), A4E, coreRun("valid"), basis(), null,
                release("{\"type\": \"object\", \"required\": [\"prompt_id\", \"missing\"]}"));

        assertEquals("invalid", r.control().get("run_status").asText());
        assertEquals(json("[\"production: $: missing missing\", \"debug: $: missing missing\", \"input_prompt3: $: missing missing\"]"),
                r.control().get("validation_errors"));
        assertEquals(r.control().get("validation_errors"), r.prompt3().get("validation_errors"), "the transfer is made again");
        assertEquals("not_performed", r.control().path("A5").path("status").asText());
    }

    @Test
    void theRunStopsWhenAModuleOrTheA4eIsNotLockedOrTheCoreRunIsNotValid() {
        Map<String, Prompt2A4e.Locked> lock = lock();
        lock.put("A4b", locked("p2_modules_run04", "{\"status\": \"present\", \"module_lock_status\": \"invalid\"}"));
        Prompt2A4e.Locked a4e = locked("p2_modules_run05", "{\"module_lock_status\": \"invalid\"}");
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Prompt2Assemble.run(lock, a4e, coreRun("valid"), basis(), null, release("{}")));
        assertEquals(TEXTS.line(MODULES_NOT_LOCKED, TEXTS.line(A4E_MODULE_NOT_LOCKED, "A4b", "p2_modules_run04", "invalid")
                + "\nA4e in p2_modules_run05 is invalid"), e.getMessage());

        e = assertThrows(IllegalStateException.class,
                () -> Prompt2Assemble.run(lock(), A4E, coreRun("invalid"), basis(), null, release("{}")));
        assertEquals(TEXTS.line(A5_CORE_NOT_VALID, "p2_run02", "invalid"), e.getMessage());
    }

    @Test
    void theTransferLeavesOutTheEpistemicPositioning() {
        ObjectNode dbg = (ObjectNode) json("""
                {"client-name": "T", "run_status": "valid", "failure_code": "", "validation_errors": [],
                 "A4a": null, "A4b": {"sections": {"a": 1, "epistemic_positioning": "e", "b": 2}, "z": 3}, "A4c": {"sections": null}, "A4d": {}}""");
        ObjectNode p3 = Prompt2Assemble.transfer(dbg, (ObjectNode) json("{}"));

        assertEquals(json("{\"sections\": {\"a\": 1, \"b\": 2}, \"z\": 3}"), p3.get("A4b"));
        assertFalse(dbg.path("A4b").path("sections").path("epistemic_positioning").isMissingNode(), "the control file keeps it");
        assertNull(p3.get("date"));
    }
}
