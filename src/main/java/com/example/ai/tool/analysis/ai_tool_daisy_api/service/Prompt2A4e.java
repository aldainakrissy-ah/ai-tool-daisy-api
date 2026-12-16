package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Words.*;

/**
 * Module A4e (temporary observation integration, doc 10 §10.9 and §10.9A), Jan's {@code p2_a4e.py} (prototype v0.2)
 * and its setup in {@code p2_run_modules.py}. A4e brings the locked outcomes of A4a–A4d together as source-neutral
 * observations; it derives nothing itself. The backend cuts the neutral parts of each module outcome into source units
 * with a neutral reference (BRON_A4x_NN), one model turn writes the observations, the backend checks them, and a valid
 * answer becomes one extra Prompt 1 client source ({@code A4e_prompt1_bron.json}) for the core run.
 */
final class Prompt2A4e {

    static final String MODULE_ID = "A4e";
    static final List<String> MODULES = List.of("A4a", "A4b", "A4c", "A4d");
    static final Map<String, Integer> ORDER = Map.of("Laag", 0, "Gemiddeld", 1, "Hoog", 2);
    static final List<String> RELATIONS = List.of("enkelvoudig", "convergent", "discrepant", "begrenzend");
    static final List<String> MODEL_FIELDS = List.of("observations", "uncertainty_label");
    static final List<String> OBS_FIELDS = List.of("text", "source_refs", "relation", "uncertainty_label", "uncertainty_note");

    private static final String WORD = "a-zà-ÿ0-9";
    /** A measured value with its unit (A4e names what was measured and its position, not the value; doc 23 §4.3). */
    private static final Pattern VALUE_UNIT = Pattern.compile(
            "\\d+(?:[.,]\\d+)?\\s*(?:%|mg|µg|ug|ng|pg|mmol|µmol|umol|nmol|pmol|mu/l|mie|g/l|/ml|/l\\b)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern SOURCE_REF_IN_TEXT = Pattern.compile("\\bBRON_A4", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern BRACKETS = Pattern.compile("[<>\\[\\]{}]");
    private static final Pattern SPACES = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern VERZAMELT = Pattern.compile("^Verzamelt\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern HETA_PREFIX = Pattern.compile("^HETA [\\d.]+ ", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern QUESTIONNAIRE_ID = Pattern.compile("[a-z0-9-]{3,}");
    private static final Pattern DIGIT_OR_DASH = Pattern.compile("[\\d-]", Pattern.UNICODE_CHARACTER_CLASS);
    private static final List<String> SHORT_QUESTIONNAIRES = List.of("fss", "psqi", "ysq", "ipaq");
    private static final List<String> A4A_SUBMODULES = List.of("A4a1_ethos", "A4a2_qest", "A4a3_heta");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private Prompt2A4e() {
    }

    /** A locked module outcome: the module run it comes from (its name, e.g. p2_modules_run38) and that run. */
    record Locked(String run, Prompt2Turns.ModuleRun module) {
    }

    /** One assessed outcome with its neutral reference; trace, module and HETA name stay with the backend. */
    record Unit(String ref, String module, String trace, String label, String content, String uncertaintyLabel,
                String hetaName) {
    }

    // ---------- the lock and the source units ----------

    /** Jan's {@code lock_problems}: a present module that is not locked_valid stops A4e. */
    static List<String> lockProblems(Map<String, Locked> lock, Prompt2Texts wording) {
        List<String> out = new ArrayList<>();
        for (String m : MODULES) {
            Locked l = lock.get(m);
            if (l == null) {
                continue;
            }
            JsonNode d = l.module().output();
            if (Prompt2Py.textIn(d.get("status"), List.of("present"))
                    && !Prompt2Py.textIn(d.get("module_lock_status"), List.of(Prompt2Turns.LOCKED))) {
                out.add(wording.line(A4E_MODULE_NOT_LOCKED, m, l.run(), Prompt2Py.str(d.get("module_lock_status"))));
            }
        }
        return out;
    }

    /** Plain content area of a questionnaire for the model; a HETA module gets no name (§10.9A, HETA modules). */
    static String a4aLabel(JsonNode item, String doc07, Prompt2Texts wording) {
        if (item.has("heta_json_identifier")) {
            return wording.line(A4E_AREA_HETA);
        }
        JsonNode q = item.get("qest_json_identifier");
        String qid = q == null ? "" : q.isTextual() ? q.textValue() : null;
        for (String line : Prompt2Py.splitLines(doc07 == null ? "" : doc07)) {
            List<String> cells = new ArrayList<>();
            for (String cell : Prompt2Text.strip(Prompt2Text.pyStrip(line), "|").split("\\|", -1)) {
                cells.add(Prompt2Text.strip(cell, " *"));
            }
            if (cells.size() >= 4 && qid != null && cells.contains(qid)) {
                int i = cells.indexOf(qid);
                if (i + 1 >= cells.size()) {
                    return wording.line(A4E_AREA_OTHER);
                }
                String area = VERZAMELT.matcher(SPACES.matcher(cells.get(i + 1)).replaceAll(" ")).replaceFirst("");
                return wording.line(A4E_AREA_QUESTIONS, codePointPrefix(area, 400));
            }
        }
        return wording.line(A4E_AREA_OTHER);
    }

    /** Jan's {@code source_units}: one unit per assessed outcome, in module order, each with its neutral reference. */
    static List<Unit> sourceUnits(Map<String, Locked> lock, String doc07, Prompt2Texts wording) {
        List<Unit> units = new ArrayList<>();
        Locked a4a = present(lock, "A4a");
        if (a4a != null) {
            JsonNode d = a4a.module().output();
            for (String sub : A4A_SUBMODULES) {
                JsonNode block = d.get(sub);
                JsonNode items = Prompt2Py.truthy(block) ? block.get("items") : null;
                for (JsonNode it : items == null ? List.<JsonNode>of() : items) {
                    JsonNode q = it.get("qest_json_identifier");
                    String iid = Prompt2Py.str(Prompt2Py.truthy(q) ? q : it.get("heta_json_identifier"));
                    String answer = a4a.module().files().get("A4a_" + iid + ".answer.json");
                    JsonNode unc = answer == null ? null : readJson(answer).get("uncertainty_label");
                    List<String> axes = new ArrayList<>();
                    for (String k : List.of("direction", "amplitude", "congruence")) {
                        axes.add(k + ": " + orText(it.get(k), wording.line(NOT_DETERMINABLE)));
                    }
                    List<String> narrative = new ArrayList<>();
                    JsonNode n = it.get("narrative");
                    if (Prompt2Py.truthy(n)) {
                        n.forEach(x -> narrative.add(Prompt2Py.str(x)));
                    }
                    String content = wording.line(A4E_CONTENT_A4A, String.join("; ", axes),
                            Prompt2Py.get(it, "congruence_note", ""), String.join(" ", narrative));
                    JsonNode context = it.get("heta_context");
                    String first = Prompt2Py.truthy(context) ? Prompt2Py.str(context.get(0)) : "";
                    String heta = HETA_PREFIX.matcher(first).replaceFirst("");
                    add(units, "A4a", a4a.run() + " " + sub + " " + iid, a4aLabel(it, doc07, wording), content, unc, heta);
                }
            }
        }
        Locked a4b = present(lock, "A4b");
        if (a4b != null) {
            JsonNode d = a4b.module().output();
            JsonNode s = d.path("sections");
            JsonNode c = d.path("summary_components");
            String content = wording.line(A4E_CONTENT_A4B, orText(c.get("direction"), "geen"), orText(c.get("intensity"), "-"), orText(c.get("buffer"), "-"),
                    Prompt2Py.get(s, "overall_pattern", ""), Prompt2Py.get(s, "summary", ""));
            add(units, "A4b", a4b.run() + " A4b", wording.line(A4E_AREA_HMA),
                    content, d.get("uncertainty_label"), "");
        }
        Locked a4c = present(lock, "A4c");
        if (a4c != null) {
            JsonNode d = a4c.module().output();
            JsonNode s = d.path("sections");
            JsonNode dc = d.path("domain_classifications");
            List<String> lines = new ArrayList<>();
            for (String k : List.of("global_load_recovery", "night_recovery_sleep_rhythm", "activity_day_distribution")) {
                lines.add(k + " (" + Prompt2Py.get(dc, k, "-") + "): " + Prompt2Py.get(s, k, ""));
            }
            String content = wording.line(A4E_CONTENT_A4C, String.join("\n", lines),
                    Prompt2Py.get(s, "rap_profile", ""), Prompt2Py.get(s, "summary", ""));
            add(units, "A4c", a4c.run() + " A4c", wording.line(A4E_AREA_HRV),
                    content, d.get("uncertainty_label"), "");
        }
        Locked a4d = present(lock, "A4d");
        if (a4d != null) {
            for (JsonNode rep : a4d.module().output().path("sections").path("lab_reports")) {
                String content = wording.line(A4E_CONTENT_A4D, joined(rep.get("neutral_observation_patterns"), " | "),
                        joined(rep.get("observed_patterns"), " | "),
                        joined(rep.get("uncertainty_basis"), " | "));
                add(units, "A4d", a4d.run() + " A4d " + Prompt2Py.get(rep, "lab_report_id", ""),
                        wording.line(A4E_AREA_LAB, Prompt2Py.get(rep, "lab_type", ""), Prompt2Py.get(rep, "sample_timeframe", "")),
                        content, rep.get("uncertainty_label"), "");
            }
        }
        return units;
    }

    private static Locked present(Map<String, Locked> lock, String module) {
        Locked l = lock.get(module);
        return l != null && Prompt2Py.textIn(l.module().output().get("status"), List.of("present")) ? l : null;
    }

    private static void add(List<Unit> units, String module, String trace, String label, String content,
                            JsonNode uncertainty, String hetaName) {
        long count = units.stream().filter(u -> u.module().equals(module)).count();
        String ref = "BRON_" + module + "_" + String.format("%02d", count + 1);
        String unc = Prompt2Py.textIn(uncertainty, ORDER.keySet()) ? uncertainty.textValue() : "Hoog";
        units.add(new Unit(ref, module, trace, label, content, unc, hetaName));
    }

    /** Jan's {@code mapping_tsv}: the control file that maps each neutral reference to its module run and unit. */
    static String mappingTsv(List<Unit> units) {
        StringBuilder out = new StringBuilder("ref\tmodule\tbron\tgebied\tonzekerheid\n");
        units.forEach(u -> out.append(u.ref()).append('\t').append(u.module()).append('\t').append(u.trace()).append('\t')
                .append(u.label()).append('\t').append(u.uncertaintyLabel()).append('\n'));
        return out.toString();
    }

    /** Jan's {@code build_prompt}, with the contract note in place of the contract (as {@code run_turn} sends it). */
    static String prompt(List<Unit> units, Prompt2Texts wording) {
        List<String> out = new ArrayList<>(List.of(
                wording.line(A4E_HEAD_UNITS)));
        for (Unit u : units) {
            out.addAll(List.of("", wording.line(A4E_UNIT, u.ref(), u.label(), u.uncertaintyLabel()), u.content()));
        }
        out.addAll(List.of("", wording.line(ANSWER_CONTRACT), wording.line(CONTRACT_NOTE)));
        return String.join("\n", out);
    }

    // ---------- the checks ----------

    private static boolean has(String t, String w) {
        return Pattern.compile("(?<![" + WORD + "])" + Pattern.quote(w)).matcher(t).find();
    }

    /**
     * Module label check. Short labels (four letters or fewer) count only as a whole word, so that 'rap' does not hit
     * 'rapportband'. In an observation that cites a laboratory unit, 'index' as the end of a compound ('-index') is the
     * name of a measured quantity, not a module label.
     */
    private static boolean hasTerm(String t, String w, boolean lab) {
        if (lab && w.equals("index")) {
            return Pattern.compile("(?<![" + WORD + "-])index").matcher(t).find();
        }
        if (w.codePointCount(0, w.length()) <= 4) {
            return Pattern.compile("(?<![" + WORD + "])" + Pattern.quote(w) + "(?![" + WORD + "])").matcher(t).find();
        }
        return has(t, w);
    }

    /** The questionnaire names of doc 07 (its second and third column) that an observation may not mention. */
    static Set<String> questionnaireNames(String doc07) {
        Set<String> names = new HashSet<>();
        for (String line : Prompt2Py.splitLines(doc07 == null ? "" : doc07)) {
            String[] cells = line.split("\\|", -1);
            for (int i = 2; i < Math.min(4, cells.length); i++) {
                String q = Prompt2Text.strip(cells[i], " *").toLowerCase(Locale.ROOT);
                if (QUESTIONNAIRE_ID.matcher(q).matches() && !Prompt2Text.strip(q, "-").isEmpty()
                        && (DIGIT_OR_DASH.matcher(q).find() || SHORT_QUESTIONNAIRES.contains(q))) {
                    names.add(q);
                }
            }
        }
        return names;
    }

    /** Jan's {@code validate_a4e}. */
    static Prompt2Turns.Check check(JsonNode a, List<Unit> units, String doc07, Prompt2Texts wording) {
        List<String> p = new ArrayList<>();
        List<String> w = new ArrayList<>();
        Map<String, Unit> by = new LinkedHashMap<>();
        units.forEach(u -> by.put(u.ref(), u));
        List<String> miss = MODEL_FIELDS.stream().filter(k -> !a.has(k)).toList();
        if (!miss.isEmpty()) {
            p.add(wording.line(FIELDS_MISSING, Prompt2Py.repr(miss)));
        }
        JsonNode obsNode = a.get("observations");
        List<JsonNode> obs = new ArrayList<>();
        if (obsNode != null && obsNode.isArray()) {
            obsNode.forEach(o -> obs.add(o));
        }
        if (obs.isEmpty()) {
            p.add(wording.line(A4E_NO_OBSERVATIONS));
        }
        Set<String> used = new HashSet<>();
        Set<String> qnames = questionnaireNames(doc07);
        for (int i = 1; i <= obs.size(); i++) {
            JsonNode o = obs.get(i - 1);
            String tag = wording.line(A4E_OBSERVATION, i);
            if (!o.isObject()) {
                p.add(wording.line(ITEM_NO_OBJECT, tag));
                continue;
            }
            List<String> missing = OBS_FIELDS.stream().filter(k -> !o.has(k)).toList();
            if (!missing.isEmpty()) {
                p.add(wording.line(ITEM_FIELDS_MISSING, tag, Prompt2Py.repr(missing)));
            }
            List<String> extra = new ArrayList<>();
            o.fieldNames().forEachRemaining(k -> {
                if (!OBS_FIELDS.contains(k)) {
                    extra.add(k);
                }
            });
            if (!extra.isEmpty()) {
                p.add(wording.line(ITEM_FIELDS_EXTRA, tag, Prompt2Py.repr(extra)));
            }
            List<JsonNode> refs = new ArrayList<>();
            JsonNode refsNode = o.get("source_refs");
            if (refsNode != null && refsNode.isArray()) {
                refsNode.forEach(r -> refs.add(r));
            }
            ArrayNode bad = NODES.arrayNode();
            refs.stream().filter(r -> !known(r, by)).forEach(r -> bad.add(r));
            if (refs.isEmpty() || !bad.isEmpty()) {
                p.add(wording.line(A4E_SOURCE_REFS, tag, Prompt2Py.repr(bad)));
            }
            List<Unit> cited = refs.stream().filter(r -> known(r, by)).map(r -> by.get(r.textValue())).toList();
            cited.forEach(u -> used.add(u.ref()));
            JsonNode rel = o.get("relation");
            if (!Prompt2Py.textIn(rel, RELATIONS)) {
                p.add(wording.line(A4E_RELATION, tag, Prompt2Py.repr(rel), String.join(", ", RELATIONS)));
            } else if ((new HashSet<>(refs).size() == 1) != rel.textValue().equals("enkelvoudig")) {
                p.add(wording.line(A4E_RELATION_SINGLE, tag));
            }
            JsonNode unc = o.get("uncertainty_label");
            String floor = "Laag";
            int floorOrder = -1;
            for (Unit u : cited) {
                if (ORDER.get(u.uncertaintyLabel()) > floorOrder) {
                    floor = u.uncertaintyLabel();
                    floorOrder = ORDER.get(floor);
                }
            }
            if (!Prompt2Py.textIn(unc, ORDER.keySet())) {
                p.add(wording.line(A4E_OBSERVATION_UNCERTAINTY, tag));
            } else if (ORDER.get(unc.textValue()) < ORDER.get(floor)) {
                p.add(wording.line(A4E_UNCERTAINTY_LOWERED, tag, unc.textValue(), floor));
            }
            if (Prompt2Py.textIn(rel, List.of("discrepant", "begrenzend"))
                    && codePoints(Prompt2Text.pyStrip(Prompt2Py.get(o, "uncertainty_note", ""))) < 15) {
                p.add(wording.line(A4E_NOTE_MISSING, tag));
            }
            String text = Prompt2Py.get(o, "text", "");
            String t = text.toLowerCase(Locale.ROOT);
            if (codePoints(Prompt2Text.pyStrip(text)) < 20) {
                p.add(wording.line(A4E_TEXT_TOO_SHORT, tag));
            }
            if (BRACKETS.matcher(text).find()) {
                p.add(wording.line(ITEM_FORBIDDEN_CHARACTERS, tag));
            }
            boolean lab = cited.stream().anyMatch(u -> u.module().equals("A4d"));
            TreeSet<String> mt = new TreeSet<>();
            wording.words(A4E_MODULE_TERMS).stream().filter(term -> hasTerm(t, term, lab)).forEach(term -> mt.add(term));
            if (!mt.isEmpty()) {
                p.add(wording.line(A4E_MODULE_LANGUAGE, tag, Prompt2Py.repr(mt)));
            }
            TreeSet<String> fb = new TreeSet<>();
            wording.words(A4E_FORBIDDEN).stream().filter(term -> has(t, term)).forEach(term -> fb.add(term));
            if (!fb.isEmpty()) {
                p.add(wording.line(A4E_FORBIDDEN_LANGUAGE, tag, Prompt2Py.repr(fb)));
            }
            TreeSet<String> qn = new TreeSet<>();
            qnames.stream().filter(q -> has(t, q)).forEach(q -> qn.add(q));
            if (!qn.isEmpty()) {
                p.add(wording.line(A4E_NAMES_QUESTIONNAIRE, tag, Prompt2Py.repr(qn)));
            }
            TreeSet<String> hn = new TreeSet<>();
            cited.stream().filter(u -> !u.hetaName().isEmpty() && has(t, u.hetaName().toLowerCase(Locale.ROOT)))
                    .forEach(u -> hn.add(u.hetaName()));
            if (!hn.isEmpty()) {
                p.add(wording.line(A4E_NAMES_HETA, tag, Prompt2Py.repr(hn)));
            }
            Matcher value = VALUE_UNIT.matcher(text);
            if (lab && value.find()) {
                w.add(wording.line(A4E_MEASURED_VALUE, tag, value.group()));
            }
            if (SOURCE_REF_IN_TEXT.matcher(text).find()) {
                w.add(wording.line(A4E_NAMES_SOURCE, tag));
            }
        }
        List<String> unused = by.keySet().stream().filter(r -> !used.contains(r)).toList();
        if (!unused.isEmpty()) {
            p.add(wording.line(A4E_UNUSED_SOURCES, Prompt2Py.repr(unused)));
        }
        if (!Prompt2Py.textIn(a.get("uncertainty_label"), ORDER.keySet())) {
            p.add(wording.line(A4E_OVERALL_UNCERTAINTY));
        }
        return new Prompt2Turns.Check(p, w);
    }

    private static boolean known(JsonNode ref, Map<String, Unit> by) {
        return ref.isTextual() && by.containsKey(ref.textValue());
    }

    // ---------- the Prompt 1 source ----------

    /** Jan's {@code prompt1_source}: the observations as one extra Prompt 1 client source (one structured field each). */
    static ObjectNode prompt1Source(JsonNode a, String caseId, Prompt2Texts wording) {
        ObjectNode out = NODES.objectNode();
        out.put("document_type", "a4e_observation_space");
        out.put("client_name", "");
        out.put("title", wording.line(A4E_TITLE));
        out.put("case_id", caseId);
        ArrayNode observations = out.putObject("structured_data").putArray("observations");
        for (JsonNode o : a.get("observations")) {
            ObjectNode row = observations.addObject();
            row.set("observation", o.get("text"));
            List<String> refs = new ArrayList<>();
            o.get("source_refs").forEach(r -> refs.add(r.textValue()));
            row.put("bronnen", String.join(", ", refs));
            row.set("relatie", o.get("relation"));
            row.set("onzekerheid", o.get("uncertainty_label"));
            row.set("onzekerheid_toelichting", o.has("uncertainty_note") ? o.get("uncertainty_note") : NODES.textNode(""));
        }
        return out;
    }

    // ---------- the module run ----------

    /**
     * Runs A4e on the locked outcomes of A4a–A4d (Jan's {@code setup_a4e} and the single-turn branch of
     * {@code p2_run_modules.main}): A4e_bronnen_controle.tsv, one turn, A4e_prompt1_bron.json when the answer is valid,
     * then A4e.json. Without any assessed outcome the module is not present.
     *
     * @param lock   module (A4a … A4d) → its locked outcome; a module that was not run is left out
     * @param caseId the case of the client, written into the Prompt 1 source
     * @throws IllegalStateException when no module was run or a present module is not locked_valid (Jan stops there)
     */
    static Prompt2Turns.ModuleRun run(Map<String, Locked> lock, String caseId, Prompt2Release release, Prompt2Turns turns) {
        Prompt2Texts wording = release.texts();
        if (lock.isEmpty()) {
            throw new IllegalStateException(wording.line(A4E_NO_MODULES));
        }
        List<String> bad = lockProblems(lock, wording);
        if (!bad.isEmpty()) {
            throw new IllegalStateException(wording.line(A4E_STOPPED, String.join("\n- ", bad)));
        }
        String doc07 = release.documents().get("07");
        List<Unit> units = sourceUnits(lock, doc07, wording);
        Map<String, String> files = new LinkedHashMap<>();
        if (units.isEmpty()) {
            ObjectNode out = Prompt2Turns.notPresent(MODULE_ID);
            files.put("A4e.json", Prompt2Py.dumpsIndent1(out));
            return new Prompt2Turns.ModuleRun(out, out.path("module_lock_status").asText(), files);
        }
        files.put("A4e_bronnen_controle.tsv", mappingTsv(units));
        Prompt2Turns.Result result = turns.run(new Prompt2Turns.Turn(MODULE_ID, release.parts().get(MODULE_ID),
                prompt(units, wording),
                Prompt2Turns.strictSchema(release.answerContracts().get(MODULE_ID)),
                answer -> check(answer, units, doc07, wording), null, answer -> {
                    files.put("A4e_prompt1_bron.json", Prompt2Py.dumpsIndent1(prompt1Source(answer, caseId, wording)) + "\n");
                    return List.of();
                }), files);
        ObjectNode out = NODES.objectNode();
        out.put("module_id", MODULE_ID);
        out.put("status", "present");
        out.put("module_lock_status", result.lock());
        if (Prompt2Py.truthy(result.answer()) && result.answer() instanceof ObjectNode answer) {
            out.setAll(answer);
        }
        files.put("A4e.json", Prompt2Py.dumpsIndent1(out));
        return new Prompt2Turns.ModuleRun(out, result.lock(), files);
    }

    // ---------- small Python helpers ----------

    /** {@code f"{x or alt}"}. */
    private static String orText(JsonNode node, String alt) {
        return Prompt2Py.truthy(node) ? Prompt2Py.str(node) : alt;
    }

    /** {@code sep.join(x or [])}. */
    private static String joined(JsonNode node, String sep) {
        List<String> out = new ArrayList<>();
        if (Prompt2Py.truthy(node)) {
            node.forEach(x -> out.add(Prompt2Py.str(x)));
        }
        return String.join(sep, out);
    }

    private static JsonNode readJson(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException("A4a answer file is no JSON", e);
        }
    }

    private static int codePoints(String text) {
        return text.codePointCount(0, text.length());
    }

    private static String codePointPrefix(String text, int count) {
        return codePoints(text) <= count ? text : text.substring(0, text.offsetByCodePoints(0, count));
    }
}
