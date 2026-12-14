package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1ExperimentService.IntakeFile;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;

/**
 * The Prompt 2 side of the core run (Jan's {@code p2_run_core.py} v0.5): the background the Prompt 1 route gets for the
 * measurement observations of the A4e space ({@code A4_duiding.json}, v0.4): per measurement source reference of the A4e
 * run (BRON_A4b/c/d_..) the interpretation its module wrote. It is no source of its own (not in the Step 0 inventory).
 * The core run itself is the Prompt 1 runner with a {@link Prompt1P2Basis}.
 */
final class Prompt2Core {

    /** The parts of a module output that carry its interpretation (doc 14, 15, 23 applied by the module). */
    static final List<String> DUIDING_A4B = List.of("overall_pattern", "pattern_minerals_ratios", "hma_adaptation_context", "summary");
    static final List<String> DUIDING_A4C = List.of("global_load_recovery", "night_recovery_sleep_rhythm",
            "activity_day_distribution", "rap_profile", "summary");
    /** The name of the A4e observations as the core run's third client source (Jan's client folder). */
    static final String A4E_SOURCE = "A4e_observaties.json";
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private Prompt2Core() {
    }

    /**
     * What the Prompt 1 runner needs for a core run besides the client's personal data and intake (Jan's
     * {@code client_folder}): the basis, the A4e observations as a client file, and notes on measurement references
     * without a module output.
     */
    record Input(Prompt1P2Basis basis, IntakeFile a4eSource, List<String> notes) {
    }

    /**
     * The core run's input from the client's Prompt 1 basis run and the A4e outcome (Jan's {@code newest_a4e} and
     * {@code client_folder}).
     *
     * @param basisRun   the ID of the client's Prompt 1 basis run
     * @param basisFiles its working files, name → text
     * @param a4e        the newest A4e outcome
     * @param lock       the module outcomes that A4e was run on (module → locked run)
     * @throws IllegalStateException when there is no A4e outcome or it is not locked_valid (Jan stops there)
     */
    static Input input(String basisRun, Map<String, String> basisFiles, Prompt2Release release, Prompt2Turns.ModuleRun a4e,
                       Map<String, Prompt2A4e.Locked> lock) {
        Prompt2Texts wording = release.texts();
        if (a4e == null) {
            throw new IllegalStateException(wording.line(CORE_NO_A4E));
        }
        String source = a4e.files().get("A4e_prompt1_bron.json");
        if (!Prompt2Turns.LOCKED.equals(a4e.output().path("module_lock_status").asText()) || source == null) {
            throw new IllegalStateException(wording.line(CORE_A4E_NOT_LOCKED));
        }
        Duiding duiding = measurementDuiding(a4e.files().getOrDefault("A4e_bronnen_controle.tsv", ""), (run, module) -> {
            Prompt2A4e.Locked locked = lock.get(module);
            return locked != null && locked.run().equals(run) ? locked.module().output() : null;
        }, wording);
        List<String> notes = duiding.notes().stream().map(note -> wording.line(CORE_NOTE, note)).toList();
        return new Input(new Prompt1P2Basis(basisRun, basisFiles, release.parts().get("P2_core"), duiding.byRef()),
                new IntakeFile(A4E_SOURCE, source.getBytes(StandardCharsets.UTF_8)), notes);
    }

    /** The module interpretations per measurement reference, and notes on references whose module output is missing. */
    record Duiding(ObjectNode byRef, List<String> notes) {

        /** {@code A4_duiding.json} as Jan writes it. */
        String json() {
            return Prompt2Py.dumpsIndent1(byRef) + "\n";
        }
    }

    /**
     * Jan's {@code measurement_duiding}: for every measurement reference (A4b, A4c, A4d) of the A4e run, the
     * interpretation from the module run that its {@code A4e_bronnen_controle.tsv} row names.
     *
     * @param mappingTsv   the A4e run's A4e_bronnen_controle.tsv
     * @param moduleOutput (module run, module) → that run's module JSON, or null when it is not there
     */
    static Duiding measurementDuiding(String mappingTsv, BiFunction<String, String, JsonNode> moduleOutput,
                                     Prompt2Texts wording) {
        ObjectNode out = NODES.objectNode();
        List<String> notes = new ArrayList<>();
        for (Map<String, String> r : Prompt2Py.tsv(mappingTsv)) {
            String mod = r.getOrDefault("module", "");
            if (!List.of("A4b", "A4c", "A4d").contains(mod)) {
                continue;
            }
            List<String> parts = Prompt2Text.pySplit(r.getOrDefault("bron", ""));
            JsonNode d = parts.isEmpty() ? null : moduleOutput.apply(parts.get(0), mod);
            if (d == null) {
                notes.add(wording.line(CORE_MODULE_NOT_FOUND, r.get("ref"), mod, parts.isEmpty() ? "?" : parts.get(0)));
                continue;
            }
            JsonNode sec = d.path("sections");
            String unit = parts.size() > 2 ? parts.get(2) : "";
            String text;
            if (mod.equals("A4b")) {
                text = wording.line(CORE_HMA, joinTruthy(sec, DUIDING_A4B), Prompt2Py.get(d.path("summary_components"), "eap_index", ""));
            } else if (mod.equals("A4c")) {
                text = joinTruthy(sec, DUIDING_A4C);
                JsonNode dc = d.get("domain_classifications");
                if (Prompt2Py.truthy(dc)) {
                    List<String> domains = new ArrayList<>();
                    dc.properties().forEach(e -> domains.add(e.getKey() + ": " + Prompt2Py.str(e.getValue())));
                    text += wording.line(CORE_DOMAINS, String.join("; ", domains));
                }
            } else {
                JsonNode lab = null;
                for (JsonNode x : sec.path("lab_reports")) {
                    if (Prompt2Py.textIn(x.get("lab_report_id"), List.of(unit))) {
                        lab = x;
                        break;
                    }
                }
                if (lab == null) {
                    notes.add(wording.line(CORE_REPORT_NOT_FOUND, r.get("ref"), unit, parts.get(0)));
                    continue;
                }
                text = labText(lab, wording);
            }
            ObjectNode entry = out.putObject(r.get("ref"));
            entry.put("module", mod);
            entry.put("unit", unit);
            entry.put("interpretation", text);
        }
        return new Duiding(out, notes);
    }

    /** Jan's {@code _lab_text}: the analysis, its classifications, what could not be assessed, the patterns and coherence. */
    static String labText(JsonNode r, Prompt2Texts wording) {
        JsonNode mi = Prompt2Py.truthy(r.get("module_interpretation")) ? r.get("module_interpretation") : NODES.objectNode();
        List<String> out = new ArrayList<>(List.of(wording.line(CORE_ANALYSIS, Prompt2Py.get(r, "canonical_lab_analysis", ""),
                Prompt2Py.get(r, "analysis_module_id", ""), Prompt2Py.get(r, "measurement_context", ""))));
        for (JsonNode c : items(mi.get("status_classifications"))) {
            out.add(wording.line(CORE_CLASSIFICATION, Prompt2Py.get(c, "role", ""), Prompt2Py.get(c, "label", "")));
        }
        for (JsonNode x : items(mi.get("not_assessable"))) {
            out.add(wording.line(CORE_NOT_ASSESSABLE, x.isTextual() ? x.textValue() : Prompt2Py.dumps(x)));
        }
        items(r.get("observed_patterns")).forEach(x -> out.add(wording.line(CORE_PATTERN, Prompt2Py.str(x))));
        if (Prompt2Py.truthy(r.get("relational_interpretation"))) {
            out.add(wording.line(CORE_COHERENCE, Prompt2Py.str(r.get("relational_interpretation"))));
        }
        return String.join("\n", out);
    }

    /** {@code "\n".join(sec[k] for k in keys if sec.get(k))}. */
    private static String joinTruthy(JsonNode sec, List<String> keys) {
        List<String> out = new ArrayList<>();
        keys.stream().filter(k -> Prompt2Py.truthy(sec.get(k))).forEach(k -> out.add(Prompt2Py.str(sec.get(k))));
        return String.join("\n", out);
    }

    /** {@code x or []}: the items of a truthy list. */
    private static List<JsonNode> items(JsonNode node) {
        List<JsonNode> out = new ArrayList<>();
        if (Prompt2Py.truthy(node)) {
            node.forEach(x -> out.add(x));
        }
        return out;
    }
}
