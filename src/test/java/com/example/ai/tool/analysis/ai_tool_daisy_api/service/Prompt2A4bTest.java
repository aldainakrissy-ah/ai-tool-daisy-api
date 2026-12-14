package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2TestTexts.TEXTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Jan's A4b rules (p2_a4b.py) on a made-up doc 14 and HMA; the replay test covers his own runs. */
class Prompt2A4bTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A made-up doc 14: every prompt key, Bijlage A (heading + two paragraphs) and a Bijlage B table. */
    static String doc14() {
        StringBuilder doc = new StringBuilder("# 14 Test\n");
        Prompt2A4b.KEYS.forEach(k -> doc.append("KEY: ").append(k).append(" | section\nText of ").append(k).append(".\n"));
        doc.append("KEY: 14:BIJLAGE_A | toxic\n## Bijlage A\n\nVaste tekst een.\n\nVaste tekst twee.\n\n")
                .append("KEY: 14:BIJLAGE_B | reference\n| Element | Symbool | Laag | Hoog | Ideaal |\n|---|---|---|---|---|\n")
                .append("| Calcium | Ca | 20 | 60 | 40 |\n| Magnesium | Mg | 4 | 8 | 6 |\n| Natrium | Na | 10 | 40 | 25 |\n")
                .append("| Kalium | K | 3 | 10 | 10 |\n| Fosfor | P | 12 | 18 | 16 |\n| Zink | Zn | 15 | 25 | 18 |\n")
                .append("| Ratio | Ideaal |\n| Ca/Mg | 6,67 |\n| Na/K | 2,5 |\n| Fe/Cu | 0,9 |\n");
        return doc.toString();
    }

    static JsonNode hma() {
        return json("{'analysis_date':'2026-01-01','hair_type':'hoofdhaar','structured_data':{'elements':["
                + "{'element':'Calcium','symbol':'Ca','group':'macro','value':80},"
                + "{'element':'Magnesium','symbol':'Mg','group':'macro','value':8},"
                + "{'element':'Natrium','symbol':'Na','group':'macro','value':3},"
                + "{'element':'Kalium','symbol':'K','group':'macro','value':2},"
                + "{'element':'Fosfor','symbol':'P','group':'macro','value':15},"
                + "{'element':'Zink','symbol':'Zn','group':'micro','value':10},"
                + "{'element':'Lood','symbol':'Pb','group':'toxisch','value':0.1},"
                + "{'element':'Kwik','symbol':'Hg','group':'toxisch','value':null}]}}");
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text.replace('\'', '"'));
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static String words(int n) {
        return "Het beeld is geremd." + " woord".repeat(n);
    }

    /** A valid answer for {@link #hma()}: EAP 2 - GEREMD - C, all five cluster types. */
    static ObjectNode valid() {
        ObjectNode a = MAPPER.createObjectNode();
        ObjectNode sections = a.putObject("sections");
        Prompt2A4b.SECTIONS.forEach(k -> sections.put(k, "Een korte tekst over het geremde beeld."));
        sections.put("overall_pattern", words(130));
        sections.put("closing", words(70));
        ObjectNode sc = a.putObject("summary_components");
        sc.put("eap_profile", "GEREMD").put("eap_index", "2 - GEREMD - C").put("intensity", 2).put("direction", "GEREMD")
                .put("buffer", "C");
        sc.putArray("pattern_markers");
        ArrayNode basis = sc.putArray("eap_decision_basis");
        basis.add(cluster("macro_mineral_pattern", "GEREMD", "Na", "K"));
        basis.add(cluster("ratio_pattern", "GEREMD", "Ca/Mg"));
        basis.add(cluster("buffer_pattern", "no_direction", "K", "Zn"));
        basis.add(cluster("micro_mineral_pattern", "no_direction", "Zn"));
        basis.add(cluster("background_load_pattern", "no_direction", "Pb"));
        sc.put("eap_validation_status", "valid_eap_assigned");
        sc.putArray("eap_validation_errors");
        sc.put("followup_flag", "");
        a.put("uncertainty_label", "Gemiddeld");
        return a;
    }

    private static ObjectNode cluster(String type, String direction, String... markers) {
        ObjectNode c = MAPPER.createObjectNode().put("cluster_type", type);
        ArrayNode list = c.putArray("hma_markers");
        for (String marker : markers) {
            list.add(marker);
        }
        return c.put("direction_supported", direction).put("independent_cluster", true)
                .put("cluster_note", "De waarden liggen buiten de band van het rapport.");
    }

    @Test
    void positionsPlaceEachElementAgainstTheReportBand() {
        assertEquals(String.join("\n",
                "symbol\telement\tgroup\tvalue_mg%\tband\tideal\tposition\tpct_of_ideal",
                "Ca\tCalcium\tmacro\t80\t20–60\t40.0\tboven_band\t200",
                "Mg\tMagnesium\tmacro\t8\t4–8\t6.0\tbinnen_band\t133",
                "Na\tNatrium\tmacro\t3\t10–40\t25.0\tonder_band\t12",
                "K\tKalium\tmacro\t2\t3–10\t10.0\tonder_band\t20",
                "P\tFosfor\tmacro\t15\t12–18\t16.0\tbinnen_band\t94",
                "Zn\tZink\tmicro\t10\t15–25\t18.0\tonder_band\t56",
                "Pb\tLood\ttoxisch\t0.1\t\t\tgeen_band\t",
                "Hg\tKwik\ttoxisch\tNone\t\t\tontbreekt\t",
                "",
                "ratio\tideal\tmeasured\tpct_of_ideal\tstatus",
                "Ca/Mg\t6.67\t10.0\t150\tberekend",
                "Na/K\t2.5\t1.5\t60\tberekend",
                "Fe/Cu\t0.9\t\t\tniet_berekenbaar"), Prompt2A4b.positionsTsv(Prompt2A4b.positions(hma(), doc14())));
    }

    @Test
    void theBackendFixesTheEapAndTheBuffer() {
        Prompt2A4b.Positions positions = Prompt2A4b.positions(hma(), doc14());
        Prompt2A4b.Eap eap = Prompt2A4b.backendEap(hma(), positions, TEXTS);

        assertEquals("GEREMD", eap.eap());
        assertEquals("C", eap.buffer());
        assertTrue(Prompt2A4b.anchorsTsv(eap).endsWith("LAAG\tmicro\tno_direction\t\t" + TEXTS.line(HMA_LAYER_NO_ANCHOR) + "\t\n"
                + "EAP\t\tGEREMD\t\tbuffer C\t\n"));
        String block = Prompt2A4b.anchorsBlock(hma(), positions, TEXTS);
        assertTrue(block.startsWith("macro_mineral_pattern:\n" + TEXTS.line(A4B_ANCHOR, "GEREMD", "anchor M6", "Na") + "\n"));
        assertTrue(block.endsWith(TEXTS.line(A4B_BUFFER, "C") + "\n" + TEXTS.line(A4B_TEMPO, "matig")));
        assertTrue(!block.contains("pattern M6"), "no laboratory pattern names for the model");
    }

    @Test
    void thePromptHasTheKeysTheSourceAndTheContractNote() {
        String prompt = Prompt2A4b.prompt(doc14(), hma(), Prompt2A4b.positions(hma(), doc14()), TEXTS);

        assertTrue(prompt.startsWith(String.join("\n", TEXTS.line(A4B_HEAD_SM), TEXTS.line(A4B_SEE_INSTRUCTIONS), "", TEXTS.line(A4B_HEAD_KEYS),
                "", "KEY: 14:2.2", "Text of 14:2.2.", "", "KEY: 14:2.3", "")));
        assertTrue(prompt.contains("\n" + TEXTS.line(A4B_HEAD_SOURCE)
                + "\n{\"analysis_date\": \"2026-01-01\", \"hair_type\": \"hoofdhaar\"}\n"));
        assertTrue(prompt.endsWith("\n" + TEXTS.line(A4B_ANSWER_CONTRACT) + "\n" + TEXTS.line(CONTRACT_NOTE)));
    }

    @Test
    void aMissingDocumentKeyStopsTheModule() {
        String doc = doc14().replace("KEY: 14:4.2A | section", "KEY: 14:4.2B | section");

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Prompt2A4b.prompt(doc, hma(), Prompt2A4b.positions(hma(), doc), TEXTS));
        assertEquals("KEY 14:4.2A not found", e.getMessage());
    }

    @Test
    void aValidAnswerPassesAndTheBackendSetsTheFollowupFlag() {
        ObjectNode a = valid();

        Prompt2Turns.Check check = Prompt2A4b.check(a, Prompt2A4b.positions(hma(), doc14()), hma(), TEXTS);

        assertEquals(List.of(), check.problems());
        assertEquals(List.of(), check.warnings());
        assertEquals("HRV_mogelijk", a.path("summary_components").path("followup_flag").asText());
    }

    @Test
    void theChecksNameEveryProblem() {
        ObjectNode a = valid();
        ObjectNode sections = (ObjectNode) a.get("sections");
        sections.remove("closing");
        sections.put("extra", "tekst");
        sections.put("overall_pattern", words(130) + " Rood en geel.");
        ObjectNode sc = (ObjectNode) a.get("summary_components");
        sc.put("eap_profile", "").put("eap_index", "x").put("followup_flag", "HRV_mogelijk");
        ArrayNode basis = sc.putArray("eap_decision_basis");
        basis.add(cluster("macro_mineral_pattern", "GEREMD", "Na", "Xy"));
        basis.add(cluster("buffer_pattern", "GEREMD", "K"));
        a.put("uncertainty_label", "Zeker");

        Prompt2Turns.Check check = Prompt2A4b.check(a, Prompt2A4b.positions(hma(), doc14()), hma(), TEXTS);

        assertEquals(List.of(
                TEXTS.line(A4B_SECTIONS_DIFFER, "['closing']", "['extra']"),
                TEXTS.line(UNCERTAINTY_LABEL),
                TEXTS.line(A4B_BASIS_MISSING, "ratio_pattern"),
                TEXTS.line(A4B_BASIS_MISSING, "micro_mineral_pattern"),
                TEXTS.line(A4B_BASIS_MISSING, "background_load_pattern"),
                TEXTS.line(A4B_MARKERS_WITHOUT_VALUE, "macro_mineral_pattern", "['Xy']"),
                TEXTS.line(A4B_BUFFER_DIRECTION),
                TEXTS.line(A4B_EAP_DIFFERS, "GEREMD", ""),
                TEXTS.line(A4B_EMPTY_WITHOUT_EAP),
                TEXTS.line(A4B_STATUS_NO_EAP),
                TEXTS.line(A4B_FORBIDDEN_TERMS_FOUND, "['rood']")),
                check.problems());
        assertEquals(List.of(TEXTS.line(A4B_FOLLOWUP_FLAG, ""),
                TEXTS.line(A4B_CAUTION_FOUND, "geel"),
                TEXTS.line(A4B_SECTION_SHORT, "closing", "60")), check.warnings());
        assertEquals("", sc.get("followup_flag").asText());
    }

    @Test
    void anEapNeedsTwoIndependentClustersAndAMatchingIndex() {
        ObjectNode a = valid();
        ObjectNode sc = (ObjectNode) a.get("summary_components");
        sc.put("eap_profile", "OVERDRIVE").put("direction", "GEREMD").put("intensity", 0).put("buffer", "D")
                .put("eap_index", "1 - OVERDRIVE - D").put("eap_validation_status", "");
        ((ObjectNode) sc.get("eap_decision_basis").get(1)).put("independent_cluster", false);

        List<String> problems = Prompt2A4b.check(a, Prompt2A4b.positions(hma(), doc14()), null, TEXTS).problems();

        assertEquals(List.of(
                TEXTS.line(A4B_VALUE, "buffer", "'D'"),
                TEXTS.line(A4B_VALUE, "eap_validation_status", "''"),
                TEXTS.line(A4B_TOO_FEW_CLUSTERS, "OVERDRIVE"),
                TEXTS.line(A4B_CONFLICT, "OVERDRIVE"),
                TEXTS.line(A4B_DIRECTION_DIFFERS),
                TEXTS.line(A4B_INTENSITY),
                TEXTS.line(A4B_BUFFER_VALUE),
                TEXTS.line(A4B_INDEX, "1 - OVERDRIVE - D", "0 - OVERDRIVE - D"),
                TEXTS.line(A4B_STATUS_EAP)), problems);
    }

    @Test
    void finishAppendsTheFixedToxicTextOnce() {
        ObjectNode a = valid();
        ((ObjectNode) a.get("sections")).put("lab_report_context", "Context.  ");

        Prompt2A4b.finish(a, doc14());
        Prompt2A4b.finish(a, doc14());

        assertEquals("Context.\n\nVaste tekst een.\n\nVaste tekst twee.", a.path("sections").path("lab_report_context").asText());
    }

    @Test
    void theModuleCarriesTheCheckedAnswer() throws IOException {
        Map<String, String[]> files = new LinkedHashMap<>(Prompt2TestFiles.files());
        files.put("14_Test_HMA_v3.11.md", new String[]{Prompt2Release.DOCUMENT, doc14()});
        Prompt2Release release = Prompt2Release.of(null, "test", Prompt2TestFiles.texts(files));
        String answer = valid().toString();

        Prompt2Turns.ModuleRun run = Prompt2A4b.run(hma(), release,
                new Prompt2Turns((label, instructions, input, previous, schema) -> new Prompt2Turns.Reply(answer, "r1", null), TEXTS));

        assertEquals(Prompt2Turns.LOCKED, run.lock());
        assertEquals(List.of("hma_positions.tsv", "hma_ankers_controle.tsv", "A4b.sm.txt", "A4b.prompt.txt", "antwoord_A4b.txt",
                "A4b_controle.txt", "A4b.json"), List.copyOf(run.files().keySet()));
        JsonNode out = run.output();
        assertEquals(List.of("module_id", "status", "module_lock_status", "sections", "summary_components", "uncertainty_label"),
                names(out));
        assertEquals("A4b_HMA", out.get("module_id").asText());
        assertEquals("HRV_mogelijk", out.path("summary_components").path("followup_flag").asText());
        assertTrue(out.path("sections").path("lab_report_context").asText().endsWith("\n\nVaste tekst een.\n\nVaste tekst twee."));
        assertEquals(Prompt2Py.dumpsIndent1(out), run.files().get("A4b.json"));
    }

    @Test
    void withoutAnHmaTheModuleIsNotPresent() {
        Prompt2Turns.ModuleRun run = Prompt2A4b.run(null, null, null);

        assertEquals("locked_not_present", run.lock());
        assertEquals("A4b_HMA", run.output().get("module_id").asText());
    }

    private static List<String> names(JsonNode node) {
        List<String> out = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(name -> out.add(name));
        return out;
    }
}
