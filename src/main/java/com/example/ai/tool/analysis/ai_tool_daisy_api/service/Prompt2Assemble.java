package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;

/**
 * The final step of Prompt 2 (Jan's {@code p2_assemble.py} v0.6c, backend only, no model): from the locked module
 * outcomes, the A4e observations, the core run and A5 it writes the three results, each checked against its schema:
 * output.json for the platform, output_controle.json for control, and input_prompt3.json, the transfer object for
 * Prompt 3 (A4a–A4d and the closed Step 1 meanings, nothing of A1–A3, A4e or A5). A failed check makes the run invalid
 * and names the reasons in validation_errors.
 */
final class Prompt2Assemble {

    /** The HRV domains: their field and their title. */
    private static final Map<String, Prompt2Texts.Line> DOMAINS = new LinkedHashMap<>();

    static {
        DOMAINS.put("global_load_recovery", DOMAIN_LOAD_RECOVERY);
        DOMAINS.put("night_recovery_sleep_rhythm", DOMAIN_NIGHT);
        DOMAINS.put("activity_day_distribution", DOMAIN_DAY);
    }

    static final List<String> SUBS = List.of("A4a1_ethos", "A4a2_qest", "A4a3_heta");
    /** v0.6: personal-data fields that identify or contact the client; their meanings stay out of the transfer. */
    static final Set<String> CONTACT_LABELS = Set.of("client_name", "first_name", "family_name", "telephone_number", "email",
            "street", "number_additional", "postal_code", "place");
    static final Map<String, String> KIND_OF_REF = Map.of("A4a", "questionnaire_A4a", "A4b", "measurement_A4b_HMA",
            "A4c", "measurement_A4c_HRV", "A4d", "measurement_A4d_LAB");
    /** v0.6: table form (decision 20-11-2026): the column names once, one row per meaning or link. */
    static final List<String> M_COLS = List.of("meaning_id", "observation_id", "source_kind", "source_ref", "source_label", "origin",
            "meaning_type", "admission", "recognized_meaning", "qualifications", "source_excerpt", "admission_basis");
    static final List<String> L_COLS = List.of("link_id", "from_meaning_id", "to_meaning_id", "relation_type", "scope");

    private static final int U = Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern STARS = Pattern.compile("\\*+");
    private static final Pattern HETA_PREFIX = Pattern.compile("^HETA\\s+22\\.\\d+\\s+", U);
    private static final Pattern EMPTY_MEANING = Pattern.compile("^M[0-9]+n+$");
    private static final Pattern REF_SPLIT = Pattern.compile("[,;\\s]+", U);
    private static final Pattern MODULE_REF = Pattern.compile("^BRON_(A4[abcd])_", Pattern.CASE_INSENSITIVE);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private Prompt2Assemble() {
    }

    /**
     * The Prompt 1 basis as the client configuration names it ({@code prompt1_basis}: case_id, run, sm_version) and its
     * meanings.tsv (to tell Prompt 1 meanings from those the core run added).
     */
    record Basis(JsonNode entry, String meanings) {
    }

    /** The core run: its name, results, the A4e it was made on, its working files and its Prompt 1 SM version. */
    record CoreRun(Prompt2A5.Core core, Map<String, String> files, String smVersion) {
    }

    /** The three results, the files as written, and notes (e.g. why A5 was left out). */
    record Result(ObjectNode production, ObjectNode control, ObjectNode prompt3, Map<String, String> files, List<String> notes) {
    }

    // ---------- the platform JSON ----------

    /** Doc 07: the questionnaire name is the cell before its QEST-JSON identifier. */
    static String qestTitle(String doc07, String qid) {
        for (String line : Prompt2Py.splitLines(doc07)) {
            List<String> cells = new ArrayList<>();
            for (String c : Prompt2Text.strip(Prompt2Text.pyStrip(line), "|").split("\\|", -1)) {
                cells.add(Prompt2Text.pyStrip(STARS.matcher(c).replaceAll("")));
            }
            if (cells.indexOf(qid) > 0) {
                return cells.get(cells.indexOf(qid) - 1);
            }
        }
        return qid;
    }

    /** 'HETA 22.43 Leptine' (heta_context, doc 06) → 'Leptine (HETA-13-LEP)'. */
    static String hetaTitle(JsonNode item) {
        String name = "";
        for (JsonNode c : list(item.get("heta_context"))) {
            if (!Prompt2Text.pyStrip(c.asText()).isEmpty()) {
                name = HETA_PREFIX.matcher(c.asText()).replaceFirst("");
                break;
            }
        }
        String id = Prompt2Py.str(item.get("heta_json_identifier"));
        return name.isEmpty() ? id : name + " (" + id + ")";
    }

    /** Jan's {@code production}: the platform JSON (no B fields, no A2). */
    static ObjectNode production(JsonNode coreOut, Map<String, JsonNode> mods, String doc07, JsonNode a5,
                                 Map<String, List<ObjectNode>> obsSrc, Prompt2Texts wording) {
        ObjectNode out = NODES.objectNode();
        out.put("prompt_id", "Prompt_2");
        out.set("date", value(coreOut, "date"));
        out.set("client-name", value(coreOut, "client-name"));
        ObjectNode a1 = out.putObject("A1");
        a1.set("primary_ie", coreOut.path("A1").get("primary_ie"));
        a1.set("secondary_ie", copy(coreOut.path("A1").get("secondary_ie")));
        ObjectNode a3 = out.putObject("A3");
        a3.set("direct", copy(coreOut.path("A3").get("direct")));
        a3.set("indirect", copy(coreOut.path("A3").get("indirect")));
        ArrayNode items = out.putArray("A4a");
        JsonNode a4a = mods.get("A4a");
        if (Prompt2Py.truthy(a4a) && !"not_present".equals(a4a.path("status").asText(null))) {
            for (String sub : SUBS) {
                JsonNode block = Prompt2Py.truthy(a4a.get(sub)) ? a4a.get(sub) : NODES.objectNode();
                for (JsonNode it : list(block.get("items"))) {
                    ObjectNode item = items.addObject();
                    boolean heta = it.has("heta_json_identifier");
                    item.set("ID", Prompt2Py.truthy(it.get("heta_json_identifier"))
                            ? it.get("heta_json_identifier") : value(it, "qest_json_identifier"));
                    item.put("title", heta ? hetaTitle(it) : qestTitle(doc07, Prompt2Py.get(it, "qest_json_identifier", "")));
                    ArrayNode conclusion = item.putArray("conclusion");
                    for (JsonNode s : list(it.get("narrative"))) {
                        if (conclusion.size() < 3 && !Prompt2Text.pyStrip(s.asText()).isEmpty()) {
                            conclusion.add(s);
                        }
                    }
                }
            }
        }
        JsonNode b = mods.get("A4b");
        if (Prompt2Py.truthy(b) && "present".equals(b.path("status").asText(null))) {
            JsonNode s = orEmpty(b.get("sections"));
            JsonNode c = orEmpty(b.get("summary_components"));
            ObjectNode x = out.putObject("A4b");
            x.set("module_id", b.has("module_id") ? b.get("module_id") : NODES.textNode("A4b_HMA"));
            x.put("title", wording.line(HMA_TITLE));
            x.set("overall_pattern", value(s, "overall_pattern"));
            x.put("eap_explanation", wording.line(EAP_EXPLANATION));
            x.set("eap_profile", value(s, "eap_profile_narrative"));
            x.set("eap_index", value(c, "eap_index"));
            x.set("eap_index_client_explanation", value(s, "eap_index_client_explanation"));
            x.set("pattern_minerals_ratios", value(s, "pattern_minerals_ratios"));
            x.set("followup_exploration", value(s, "followup_exploration"));
        } else {
            out.putNull("A4b");
        }
        JsonNode h = mods.get("A4c");
        if (Prompt2Py.truthy(h) && "present".equals(h.path("status").asText(null))) {
            JsonNode s = orEmpty(h.get("sections"));
            JsonNode cls = orEmpty(h.get("domain_classifications"));
            boolean rap = Prompt2Py.truthy(h.get("rap_present"));
            ObjectNode x = out.putObject("A4c");
            x.set("module_id", h.has("module_id") ? h.get("module_id") : NODES.textNode("A4c_HRV"));
            x.put("title", wording.line(HRV_TITLE));
            x.put("rap_explanation", wording.line(RAP_EXPLANATION));
            x.set("rap_profile",
                    rap ? (Prompt2Py.truthy(s.get("rap_profile")) ? s.get("rap_profile") : NODES.textNode("")) : NODES.textNode(wording.line(NO_RAP)));
            x.set("rap_index", rap ? value(s, "rap_index") : NODES.textNode(""));
            ArrayNode domains = x.putArray("domains");
            DOMAINS.forEach((field, title) -> {
                ObjectNode domain = domains.addObject();
                domain.put("domain", wording.line(title));
                domain.set("classification", value(cls, field));
                domain.set("text", value(s, field));
            });
            x.set("summary", value(s, "summary"));
        } else {
            out.putNull("A4c");
        }
        ArrayNode labs = out.putArray("A4d");
        JsonNode d = mods.get("A4d");
        if (Prompt2Py.truthy(d) && "present".equals(d.path("status").asText(null))) {
            for (JsonNode r : list(orEmpty(d.get("sections")).get("lab_reports"))) {
                String text = Prompt2Text.pyStrip(Prompt2Py.truthy(r.get("relational_interpretation"))
                        ? Prompt2Py.str(r.get("relational_interpretation")) : "");
                ObjectNode lab = labs.addObject();
                lab.set("lab_report_id", value(r, "lab_report_id"));
                lab.set("analysis_module_id", value(r, "analysis_module_id"));
                lab.set("title", value(r, "canonical_lab_analysis"));
                ArrayNode interpretation = lab.putArray("interpretation");
                if (!text.isEmpty()) {
                    interpretation.add(text);
                } else {
                    list(r.get("neutral_observation_patterns")).stream().filter(p -> !Prompt2Text.pyStrip(p.asText()).isEmpty())
                            .forEach(p -> interpretation.add(p));
                }
                lab.put("interpretation_kind", text.isEmpty() ? "neutral_observations" : "relational");
            }
        }
        out.set("A5", Prompt2A5.production(a5, Prompt2A5.labModuleIds(wording), obsSrc));
        return out;
    }

    // ---------- the control JSON ----------

    /** Jan's {@code debug}: the full module outputs, A1/A3 with their bases and the C decisions per HETA, A4e, the sources. */
    static ObjectNode control(Prompt2A5.Core core, Map<String, Prompt2A4e.Locked> lock, Prompt2A4e.Locked a4e, JsonNode prompt1Basis,
                              Prompt2A4e.Locked a5run, Prompt2Texts wording) {
        JsonNode coreOut = core.output();
        JsonNode ctl = core.control();
        JsonNode a1 = orEmpty(ctl.get("a1"));
        JsonNode hj = orEmpty(ctl.get("heta_json"));
        ObjectNode out = NODES.objectNode();
        out.put("prompt_id", "Prompt_2");
        out.set("current_date", value(coreOut, "date"));
        out.set("client-name", value(coreOut, "client-name"));
        out.put("run_status", "valid");
        out.put("failure_code", "");
        out.putArray("validation_errors");
        ObjectNode sources = out.putObject("sources");
        sources.set("prompt1_basis", prompt1Basis);
        sources.put("core_run", core.run());
        ObjectNode modules = sources.putObject("modules");
        new TreeMap<>(lock).forEach((m, l) -> modules.put(m, l.run()));
        sources.put("A4e", a4e == null ? "" : a4e.run());
        sources.put("A5", a5run == null ? "" : a5run.run());
        ObjectNode a1Out = out.putObject("A1");
        a1Out.put("status", "valid");
        JsonNode primary = orEmpty(a1.get("primary_ie"));
        a1Out.set("primary_ie_ref", value(primary, "ie_ref"));
        a1Out.set("primary_ie_title", value(primary, "ie_title"));
        ArrayNode secondary = a1Out.putArray("secondary_ie");
        list(a1.get("secondary_ie")).forEach(x -> secondary.addObject().setAll(ieItem(x)));
        a1Out.set("teleonic_pattern", value(coreOut.path("A1"), "teleonic_pattern"));
        a1Out.set("primary_selection_basis", value(a1, "primary_selection_basis"));
        ObjectNode a3 = out.putObject("A3");
        a3.put("status", "valid");
        a3.put("a3_lock_status", "applied");
        a3.set("direct", copy(coreOut.path("A3").get("direct")));
        a3.set("indirect", copy(coreOut.path("A3").get("indirect")));
        ArrayNode decisions = a3.putArray("a3_decisions");
        for (JsonNode x : list(ctl.get("a3"))) {
            ObjectNode dec = decisions.addObject();
            dec.set("heta_ref", x.get("heta_ref"));
            dec.set("heta_json_identifier", value(hj, x.path("heta_ref").asText()));
            dec.set("heta_name", value(x, "heta_name"));
            dec.set("classification", x.get("classification"));
            dec.set("decision_route", value(x, "decision_route"));
            dec.set("decisive_meaning_ids", Prompt2Py.truthy(x.get("decisive_meaning_ids")) ? x.get("decisive_meaning_ids") : NODES.arrayNode());
            dec.set("basis", value(x, "basis"));
        }
        for (String m : Prompt2A4e.MODULES) {  // v0.8 (03-12-2026): an absent module in its schema form
            JsonNode x = lock.containsKey(m) ? lock.get(m).module().output() : null;
            out.set(m, x == null || !Prompt2Py.truthy(x) || "not_present".equals(x.path("status").asText(null)) ? Prompt2Turns.notPresent(m) : x);
        }
        ObjectNode a4eOut = out.putObject("A4e");
        JsonNode a4eModule = a4e == null ? null : a4e.module().output();
        a4eOut.set("module_lock_status", a4eModule == null ? NODES.textNode("") : value(a4eModule, "module_lock_status"));
        a4eOut.set("observations", a4eModule == null ? NODES.arrayNode()
                : a4eModule.has("observations") ? a4eModule.get("observations") : NODES.arrayNode());
        a4eOut.set("uncertainty_label", a4eModule == null ? NODES.textNode("") : value(a4eModule, "uncertainty_label"));
        JsonNode a5 = a5run == null ? NODES.objectNode() : a5run.module().output();
        boolean ok = a5run != null && Prompt2A5.locked(a5run);
        ObjectNode a5Out = out.putObject("A5");
        a5Out.put("status", ok ? "valid" : a5.size() > 0 ? "invalid" : "not_performed");
        a5Out.put("module_id", Prompt2A5.MODULE_ID);
        a5Out.put("ID", "pre_intake_analysis");
        a5Out.put("label", wording.line(A5_LABEL));
        a5Out.put("mode", "pre_intake_analysis");
        for (String k : List.of("intake_attention_points", "red_flags", "additional_lab_analysis")) {
            a5Out.set(k, ok && a5.has(k) ? a5.get(k) : NODES.arrayNode());
        }
        a5Out.set("a4_existing_analysis_set", a5.has("a4_existing_analysis_set") ? a5.get("a4_existing_analysis_set") : NODES.arrayNode());
        a5Out.set("uncertainty_label", ok ? value(a5, "uncertainty_label") : NODES.textNode(""));
        return out;
    }

    private static ObjectNode ieItem(JsonNode x) {
        ObjectNode out = NODES.objectNode();
        out.set("ie_ref", x.get("ie_ref"));
        out.set("ie_title", x.get("ie_title"));
        return out;
    }

    // ---------- the Prompt 3 transfer ----------

    /** input_prompt3.json: the Prompt 3 SM v2.8 §9.1 fields plus closed_meanings (v0.6, transfer schema v2). */
    static ObjectNode transfer(ObjectNode dbg, ObjectNode closedMeanings) {
        ObjectNode out = NODES.objectNode();
        out.put("prompt_id", "Prompt_2");
        out.set("client-name", dbg.get("client-name"));
        out.set("run_status", dbg.get("run_status"));
        out.set("failure_code", dbg.get("failure_code"));
        out.set("validation_errors", dbg.get("validation_errors").deepCopy());
        for (String m : Prompt2A4e.MODULES) {
            out.set(m, noEpistemic(dbg.get(m)));
        }
        out.set("closed_meanings", closedMeanings);
        return out;
    }

    /** v0.6a (decision 20-11-2026): sections.epistemic_positioning (A4b, A4c) is not used downstream; left out. */
    private static JsonNode noEpistemic(JsonNode mod) {
        if (mod == null || !mod.isObject() || !mod.path("sections").has("epistemic_positioning")) {
            return mod;
        }
        ObjectNode out = ((ObjectNode) mod).deepCopy();
        ObjectNode sections = NODES.objectNode();
        mod.get("sections").properties().forEach(e -> {
            if (!e.getKey().equals("epistemic_positioning")) {
                sections.set(e.getKey(), e.getValue());
            }
        });
        out.set("sections", sections);
        return out;
    }

    /** {@code " ".join(str(v or "").split())}: one line, no tabs. */
    private static String text(String v) {
        return String.join(" ", Prompt2Text.pySplit(v == null ? "" : v));
    }

    /**
     * Jan's {@code closed_meanings} (v0.6): the closed Step 1 meanings and links of the Prompt 1 basis and the core run
     * (measurement meanings included), without the meanings of empty intake fields and contact fields and the links that
     * touch them.
     *
     * @param smFile the Prompt 2 SM file name; the hash is over the text of its part P2_core
     */
    static ObjectNode closedMeanings(CoreRun core, Basis basis, String smFile, String p2CorePart) {
        Map<String, Map<String, String>> src = new LinkedHashMap<>();
        Prompt2Py.tsv(core.files().get("manifest.tsv")).forEach(r -> src.put(r.get("source_id"), r));
        Map<String, Map<String, String>> obs = new LinkedHashMap<>();
        Prompt2Py.tsv(core.files().get("observations.tsv")).forEach(o -> obs.put(o.get("observation_id"), o));
        String basisRun = basis.entry().path("run").asText("");
        Set<String> baseIds = new HashSet<>();
        if (!basisRun.isEmpty()) {
            Prompt2Py.tsv(basis.meanings()).forEach(r -> baseIds.add(r.get("meaning_id")));
        }
        List<List<String>> keep = new ArrayList<>();
        Set<String> empty = new TreeSet<>();
        Set<String> contact = new TreeSet<>();
        for (Map<String, String> m : Prompt2Py.tsv(core.files().get("meanings.tsv"))) {
            Map<String, String> o = obs.getOrDefault(m.getOrDefault("observation_id", ""), Map.of());
            String sourceType = src.getOrDefault(o.getOrDefault("source_id", ""), Map.of()).get("source_type");
            if (EMPTY_MEANING.matcher(m.get("meaning_id")).find()) {
                empty.add(m.get("meaning_id"));
                continue;
            }
            if ("personal_data".equals(sourceType) && CONTACT_LABELS.contains(o.get("source_label"))) {
                contact.add(m.get("meaning_id"));
                continue;
            }
            String[] kindRef = kindRef(o, sourceType);
            keep.add(List.of(m.get("meaning_id"), m.get("observation_id"), kindRef[0], text(kindRef[1]),
                    text(o.getOrDefault("source_label", "")), baseIds.contains(m.get("meaning_id")) ? "prompt1" : "prompt2_core",
                    Prompt2Text.pyStrip(m.get("meaning_type")), Prompt2Text.pyStrip(m.get("admission")),
                    text(m.get("recognized_meaning")), text(m.get("qualifications")), text(m.get("source_excerpt")),
                    text(m.get("admission_basis"))));
        }
        Set<String> gone = new HashSet<>(empty);
        gone.addAll(contact);
        List<List<String>> links = new ArrayList<>();
        int lost = 0;
        for (Map<String, String> l : Prompt2Py.tsv(core.files().get("links.tsv"))) {
            if (gone.contains(l.get("from_meaning_id")) || gone.contains(l.get("to_meaning_id"))) {
                lost++;
                continue;
            }
            links.add(List.of(l.get("link_id"), l.get("from_meaning_id"), l.get("to_meaning_id"),
                    Prompt2Text.pyStrip(l.get("relation_type")), text(l.get("scope"))));
        }
        ObjectNode out = NODES.objectNode();
        ObjectNode provenance = out.putObject("provenance");
        provenance.put("prompt1_run", basisRun);
        provenance.put("prompt1_sm_version", Prompt2Text.lstrip(basis.entry().path("sm_version").asText(""), "v"));
        provenance.put("prompt2_core_run", core.core().run());
        provenance.put("prompt2_core_sm_version", core.smVersion());
        provenance.put("prompt2_sm_part", smFile + "#P2_core sha256:" + sha256(p2CorePart).substring(0, 12));
        ObjectNode excluded = out.putObject("excluded");
        excluded.put("empty_field_meanings", empty.size());
        excluded.put("contact_meanings", contact.size());
        excluded.put("links", lost);
        out.set("meanings", table(M_COLS, keep));
        out.set("links", table(L_COLS, links));
        return out;
    }

    /** The source kind and reference of an observation (Jan's {@code kind_ref}). */
    private static String[] kindRef(Map<String, String> o, String sourceType) {
        if ("personal_data".equals(sourceType) || "intake_questionnaire".equals(sourceType)) {
            return new String[]{sourceType, o.getOrDefault("source_locator", "")};
        }
        List<String> refs = new ArrayList<>();
        try {
            JsonNode value = MAPPER.readTree(o.getOrDefault("source_value", ""));
            if (value == null || !value.isObject()) {
                throw new IllegalArgumentException();
            }
            String bronnen = value.has("bronnen") ? Prompt2Py.str(value.get("bronnen")) : "";
            for (String r : REF_SPLIT.split(bronnen, -1)) {
                if (!r.isEmpty()) {
                    refs.add(r);
                }
            }
        } catch (Exception e) {
            refs.clear();
        }
        Set<String> mods = new TreeSet<>();
        for (String r : refs) {
            Matcher m = MODULE_REF.matcher(r);
            if (m.find()) {
                mods.add(m.group(1));
            }
        }
        String kind = mods.size() == 1 ? KIND_OF_REF.get(mods.iterator().next()) : null;
        return new String[]{kind == null ? "questionnaire_A4a" : kind, String.join(",", refs)};
    }

    private static ObjectNode table(List<String> cols, List<List<String>> rows) {
        ObjectNode out = NODES.objectNode();
        ArrayNode columns = out.putArray("columns");
        cols.forEach(c -> columns.add(c));
        ArrayNode data = out.putArray("rows");
        rows.forEach(r -> {
            ArrayNode row = data.addArray();
            r.forEach(c -> row.add(c));
        });
        return out;
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------- the run ----------

    /**
     * Jan's {@code main}: checks that every present module and the A4e are locked_valid and the core run is valid, uses
     * A5 only when it rests on this core run and this A4e (otherwise A5 is not_performed), builds the three results and
     * checks each against its schema. A schema error or an A5 that is not locked_valid makes the run invalid.
     *
     * @param a5run the newest A5 module run, or null
     * @throws IllegalStateException when a module or the A4e is not locked_valid, or the core run is not valid
     */
    static Result run(Map<String, Prompt2A4e.Locked> allLocks, Prompt2A4e.Locked a4e, CoreRun coreRun, Basis basis,
                      Prompt2A4e.Locked a5run, Prompt2Release release) {
        Prompt2Texts wording = release.texts();
        Map<String, Prompt2A4e.Locked> lock = new LinkedHashMap<>();
        allLocks.forEach((m, l) -> {
            if (Prompt2A4e.MODULES.contains(m)) {
                lock.put(m, l);
            }
        });
        List<String> probs = new ArrayList<>(Prompt2A4e.lockProblems(lock, wording));
        if (a4e != null && !Prompt2A5.locked(a4e)) {
            probs.add(Prompt2A5.notLocked("A4e", a4e));
        }
        if (!probs.isEmpty()) {
            throw new IllegalStateException(wording.line(MODULES_NOT_LOCKED, String.join("\n", probs)));
        }
        Prompt2A5.Core core = coreRun.core();
        Prompt2A5.requireValid(core, wording);
        List<String> notes = new ArrayList<>();
        if (a5run != null) {  // newest_a5: only when it rests on this core run and this A4e
            JsonNode s = orEmpty(a5run.module().output().get("sources"));
            String a4eName = a4e == null ? "" : a4e.run();
            if (!core.run().equals(s.path("core_run").asText(null)) || !a4eName.equals(s.path("A4e").asText(null))) {
                notes.add(wording.line(A5_OTHER_RUN, a5run.run(), Prompt2Py.get(s, "core_run", "None"),
                        Prompt2Py.get(s, "A4e", "None"), core.run(), a4e == null ? "-" : a4e.run()));
                a5run = null;
            }
        }
        boolean a5ok = a5run != null && Prompt2A5.locked(a5run);
        if (a5run != null && !a5ok) {
            notes.add(wording.line(RUN_BECOMES_INVALID, Prompt2A5.notLocked("A5", a5run)));
        }
        Map<String, JsonNode> mods = new LinkedHashMap<>();
        lock.forEach((m, l) -> mods.put(m, l.module().output()));
        JsonNode a5 = a5ok ? a5run.module().output() : null;
        ObjectNode prod = production(core.output(), mods, release.documents().get("07"), a5, a4eObsAnalyses(a4e, mods, wording), wording);
        ObjectNode dbg = control(core, lock, a4e, basis.entry(), a5run, wording);
        List<String> errs = Prompt1ProductionJson.schemaErrors(prod, release.productionSchema());
        List<String> derrs = Prompt1ProductionJson.schemaErrors(dbg, release.debugSchema());
        ArrayNode validation = dbg.putArray("validation_errors");
        errs.stream().limit(30).forEach(e -> validation.add("production: " + e));
        derrs.stream().limit(30).forEach(e -> validation.add("debug: " + e));
        if (a5run != null && !a5ok) {
            validation.add("A5: " + a5run.run() + " is " + Prompt2A5.lockStatus(a5run));
        }
        dbg.put("run_status", validation.isEmpty() ? "valid" : "invalid");
        ObjectNode cm = closedMeanings(coreRun, basis, release.systemMessageFile(), release.parts().get("P2_core"));
        ObjectNode p3 = transfer(dbg, cm);
        List<String> terrs = Prompt1ProductionJson.schemaErrors(p3, release.prompt3Schema());
        if (!terrs.isEmpty()) {
            terrs.stream().limit(30).forEach(e -> validation.add("input_prompt3: " + e));
            dbg.put("run_status", "invalid");
            p3 = transfer(dbg, cm);
        }
        Map<String, String> files = new LinkedHashMap<>();
        files.put("output.json", Prompt2Py.dumpsIndent1(prod) + "\n");
        files.put("output_controle.json", Prompt2Py.dumpsIndent1(dbg) + "\n");
        files.put("input_prompt3.json", Prompt2Py.dumpsIndent1(p3) + "\n");
        return new Result(prod, dbg, p3, files, notes);
    }

    /** v0.5: OBS_nn → the analyses behind it, from the A4e observations, its control file and the A4d reports. */
    static Map<String, List<ObjectNode>> a4eObsAnalyses(Prompt2A4e.Locked a4e, Map<String, JsonNode> mods, Prompt2Texts wording) {
        if (a4e == null) {
            return Map.of();
        }
        List<Map<String, String>> rows = Prompt2Py.tsv(a4e.module().files().get("A4e_bronnen_controle.tsv"));
        JsonNode d = mods.get("A4d");
        JsonNode reports = d == null ? null : orEmpty(d.get("sections")).get("lab_reports");
        return Prompt2A5.obsAnalyses(a4e.module().output().get("observations"), rows, reports, wording);
    }

    // ---------- small Python helpers ----------

    /** {@code d.get(key, "")} as a JSON value: the value itself, "" when missing. */
    private static JsonNode value(JsonNode node, String key) {
        return node != null && node.has(key) ? node.get(key) : NODES.textNode("");
    }

    /** {@code list(x or [])}: a copy of a truthy list, else an empty list. */
    private static ArrayNode copy(JsonNode node) {
        ArrayNode out = NODES.arrayNode();
        if (Prompt2Py.truthy(node) && node.isArray()) {
            node.forEach(x -> out.add(x));
        }
        return out;
    }

    private static JsonNode orEmpty(JsonNode node) {
        return Prompt2Py.truthy(node) ? node : NODES.objectNode();
    }

    private static List<JsonNode> list(JsonNode node) {
        List<JsonNode> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(x -> out.add(x));
        }
        return out;
    }
}
