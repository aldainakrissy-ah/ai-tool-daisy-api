package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2TestTexts.TEXTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The measurement interpretations of the core run (Jan's p2_run_core.py measurement_duiding), on made-up module outputs. */
class Prompt2CoreTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Prompt2Turns.ModuleRun a4e(String lock, Map<String, String> files) {
        com.fasterxml.jackson.databind.node.ObjectNode output = MAPPER.createObjectNode().put("module_lock_status", lock);
        return new Prompt2Turns.ModuleRun(output, lock, files);
    }

    @Test
    void theCoreRunNeedsALockedA4eWithItsPrompt1Source() {
        Prompt2Release release = Prompt2Release.of(null, "test", Prompt2TestFiles.texts(Prompt2TestFiles.files()));
        assertEquals(TEXTS.line(CORE_NO_A4E), assertThrows(IllegalStateException.class,
                () -> Prompt2Core.input("pg_run01", Map.of(), release, null, Map.of())).getMessage());
        assertEquals(TEXTS.line(CORE_A4E_NOT_LOCKED), assertThrows(IllegalStateException.class,
                () -> Prompt2Core.input("pg_run01", Map.of(), release, a4e(Prompt2Turns.NOT_LOCKED,
                        Map.of("A4e_prompt1_bron.json", "{}")), Map.of())).getMessage());
        assertThrows(IllegalStateException.class, () -> Prompt2Core.input("pg_run01", Map.of(), release,
                a4e(Prompt2Turns.LOCKED, Map.of()), Map.of()), "locked but without its Prompt 1 source");

        Map<String, String> files = new LinkedHashMap<>();
        files.put("A4e_prompt1_bron.json", "{\"observaties\": []}\n");
        files.put("A4e_bronnen_controle.tsv", "ref\tmodule\tbron\nBRON_A4b_01\tA4b\trun18 A4b.json\nBRON_A4d_01\tA4d\trun20 A4d.json LAB_1\n");
        Map<String, Prompt2A4e.Locked> lock = Map.of(
                "A4b", new Prompt2A4e.Locked("run18", a4e(Prompt2Turns.LOCKED, Map.of())),
                "A4d", new Prompt2A4e.Locked("run21", a4e(Prompt2Turns.LOCKED, Map.of())));
        Prompt2Core.Input input = Prompt2Core.input("pg_run01", Map.of("meanings.tsv", "x"), release, a4e(Prompt2Turns.LOCKED, files), lock);

        assertEquals(Prompt2Core.A4E_SOURCE, input.a4eSource().name());
        assertEquals(files.get("A4e_prompt1_bron.json"), new String(input.a4eSource().content(), StandardCharsets.UTF_8));
        assertEquals(List.of(TEXTS.line(CORE_NOTE, TEXTS.line(CORE_MODULE_NOT_FOUND, "BRON_A4d_01", "A4d", "run20"))), input.notes(),
                "the module output comes from the run that the mapping names, which must be the locked one");
        assertEquals("pg_run01", input.basis().run());
        assertEquals(release.parts().get("P2_core"), input.basis().smPart());
        assertEquals(List.of("BRON_A4b_01"), List.copyOf(input.basis().duiding().properties().stream().map(e -> e.getKey()).toList()));
    }

    @Test
    void everyMeasurementReferenceGetsTheInterpretationOfItsModule() {
        Map<String, JsonNode> outputs = Map.of(
                "run18/A4b", json("{\"sections\": {\"overall_pattern\": \"patroon\", \"pattern_minerals_ratios\": \"\","
                        + " \"summary\": \"samen\"}, \"summary_components\": {\"eap_index\": 3}}"),
                "run19/A4c", json("{\"sections\": {\"rap_profile\": \"rap\"}, \"domain_classifications\": {\"slaap\": \"laag\","
                        + " \"stress\": [\"hoog\"]}}"),
                "run27/A4d", json("{\"sections\": {\"lab_reports\": [{\"lab_report_id\": \"LAB_1\", \"canonical_lab_analysis\": \"Cortisol\","
                        + " \"analysis_module_id\": \"M7\", \"measurement_context\": \"speeksel\", \"module_interpretation\": {"
                        + "\"status_classifications\": [{\"role\": \"primair\", \"label\": \"verhoogd\"}],"
                        + " \"not_assessable\": [\"ritme\", {\"x\": 1}]}, \"observed_patterns\": [\"ochtendpiek\"],"
                        + " \"relational_interpretation\": \"past bij\"}]}}"));
        String mapping = "ref\tmodule\tbron\n"
                + "BRON_A4a_01\tA4a\trun17 A4a.json x\n"
                + "BRON_A4b_01\tA4b\trun18 A4b.json\n"
                + "BRON_A4c_01\tA4c\trun19  A4c.json  HRV_1\n"
                + "BRON_A4d_01\tA4d\trun27 A4d.json LAB_1\n"
                + "BRON_A4d_02\tA4d\trun27 A4d.json LAB_9\n"
                + "BRON_A4d_03\tA4d\trun30 A4d.json LAB_2\n";

        Prompt2Core.Duiding duiding = Prompt2Core.measurementDuiding(mapping, (run, module) -> outputs.get(run + "/" + module), TEXTS);

        assertEquals(List.of(TEXTS.line(CORE_REPORT_NOT_FOUND, "BRON_A4d_02", "LAB_9", "run27"),
                TEXTS.line(CORE_MODULE_NOT_FOUND, "BRON_A4d_03", "A4d", "run30")), duiding.notes());
        assertEquals(List.of("BRON_A4b_01", "BRON_A4c_01", "BRON_A4d_01"), List.copyOf(duiding.byRef().properties().stream()
                .map(e -> e.getKey()).toList()), "only measurement references, in the order of the mapping");
        assertEquals(TEXTS.line(CORE_HMA, "patroon\nsamen", "3"), duiding.byRef().path("BRON_A4b_01").path("interpretation").asText());
        assertEquals("", duiding.byRef().path("BRON_A4b_01").path("unit").asText());
        assertEquals("rap" + TEXTS.line(CORE_DOMAINS, "slaap: laag; stress: ['hoog']"), duiding.byRef().path("BRON_A4c_01").path("interpretation").asText());
        assertEquals("HRV_1", duiding.byRef().path("BRON_A4c_01").path("unit").asText());
        assertEquals(String.join("\n", TEXTS.line(CORE_ANALYSIS, "Cortisol", "M7", "speeksel"), TEXTS.line(CORE_CLASSIFICATION, "primair", "verhoogd"),
                        TEXTS.line(CORE_NOT_ASSESSABLE, "ritme"), TEXTS.line(CORE_NOT_ASSESSABLE, "{\"x\": 1}"),
                        TEXTS.line(CORE_PATTERN, "ochtendpiek"), TEXTS.line(CORE_COHERENCE, "past bij")),
                duiding.byRef().path("BRON_A4d_01").path("interpretation").asText());
        assertEquals("{\n \"BRON_A4b_01\": {\n  \"module\": \"A4b\",\n  \"unit\": \"\",\n  \"interpretation\": "
                        + Prompt2Py.dumps(com.fasterxml.jackson.databind.node.TextNode.valueOf(TEXTS.line(CORE_HMA, "patroon\nsamen", "3"))) + "\n }",
                duiding.json().substring(0, duiding.json().indexOf("\n \"BRON_A4c_01\"") - 1));
    }
}
