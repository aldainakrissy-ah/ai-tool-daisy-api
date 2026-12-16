package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
 * Module A5, the pre-intake analysis (doc 10 §12, Prompt 2 SM chapter 21), Jan's {@code p2_a5.py} (prototype v0.7) and
 * its setup in {@code p2_run_modules.py}. A5 comes after the core run and changes nothing upstream; it is no Prompt 3
 * source. The backend gathers A1 and A3 of the core run, the A4e observations, the client's intake and the health fields
 * of the personal data (never name or contact details), the analyses already present and the doc 17 candidates; one model
 * turn writes the intake attention points, red flags and lab proposals with their basis; the backend checks them. For the
 * platform the three lists get IDs ({@link #production}), and a red flag names the analyses behind it.
 */
final class Prompt2A5 {

    static final String MODULE_ID = "A5_pre_intake_analysis";
    static final String TURN = "A5";
    static final Map<String, Integer> ORDER = Map.of("Laag", 0, "Gemiddeld", 1, "Hoog", 2);
    static final List<String> CATS = List.of("information_gap", "discrepancy", "underspecified_pattern", "residual_uncertainty");
    static final List<String> LAB_CATS = List.of("information_gap", "underspecified_pattern", "residual_uncertainty");
    static final List<String> LAB_TYPES = List.of("blood", "urine", "saliva", "stool", "other");
    static final List<String> TOP = List.of("intake_attention_points", "red_flags", "additional_lab_analysis", "uncertainty_label");
    static final List<String> ITEM = List.of("attention_category", "text", "basis_refs");
    static final List<String> LAB_ITEM = List.of("canonical_lab_analysis", "lab_type", "attention_category", "rationale", "basis_refs");
    /** The health fields of the personal data that A5 sees (decision 18-11-2026); never name, contact details or biography. */
    static final List<String> PERSONAL_FIELDS = List.of("food_supplements", "allergies", "food_intolerances", "addictions",
            "cigarettes_cigars_per_day", "specialists", "other_health_professionals", "medications", "vaccinations",
            "family_bloodline_specific_diseases", "surgeries");

    private static final String WORD = "a-zà-ÿ0-9";
    private static final int U = Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern BRACKETED = Pattern.compile("\\([^)]*\\)");
    private static final Pattern SPACES = Pattern.compile("\\s+", U);
    private static final Pattern DOC23_SUBHEAD = Pattern.compile("^(####\\s+[\\d.]+\\s+|KEY:)[^\\n]*$", Pattern.MULTILINE | Pattern.UNIX_LINES | U);
    private static final Pattern A1_IDS = Pattern.compile("\\b(FTF|FD)_\\d+\\b|\\bM\\d{3}\\b|\\b22\\.\\d+\\b", U);
    private static final Pattern A3_IDS = Pattern.compile("\\bM\\d{3}\\b,? ?(en )?", U);
    private static final Pattern BRACKETS = Pattern.compile("[<>\\[\\]{}]");
    private static final Pattern IE_NUMBER = Pattern.compile("\\b22\\.\\d+\\b", U);
    private static final Pattern HIJ_HEM = Pattern.compile("\\b(hij|hem)\\b", U);
    private static final Pattern ZIJ = Pattern.compile("\\bzij\\b", U);
    private static final Pattern INTERNAL_REF = Pattern.compile("\\b(OBS|BRON|INTAKE)_\\w+|\\bPERSONAL\\b|\\b(FTF|FD)_\\d+|\\bM\\d{3}\\b", U);
    private static final Pattern NON_WORD = Pattern.compile("\\W+", U);
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?](?:\\s|$)", U);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private Prompt2A5() {
    }

    /** One doc 17 analysis: its number, name, lab type, module, the analyses it counts as present with, what it measures. */
    record Lab(int nr, String name, String labType, String module, List<String> presentWith, String measures, List<String> aliases) {
    }

    /** An A4e observation as A5 refers to it (OBS_nn). */
    record Obs(String ref, JsonNode observation) {
    }

    /** The core run A5 rests on: its name, production and control JSON, and the A4e module run it was made on. */
    record Core(String run, JsonNode output, JsonNode control, String a4eRun) {
    }

    // ---------- the gate ----------

    /**
     * Jan's {@code newest_core} and {@code gate} (SM 21.1): A5 only after locked A4a–A4d, a locked_valid A4e and a valid
     * core run made on that A4e. Jan compares file times (core run newer than the A4e); here the core run names the A4e
     * it was made on, which says the same and does not depend on clocks.
     */
    static List<String> gate(List<String> lockProblems, Prompt2A4e.Locked a4e, Core core, Prompt2Texts wording) {
        requireValid(core, wording);
        List<String> p = new ArrayList<>(lockProblems);
        if (a4e == null) {
            p.add(wording.line(A5_NO_A4E));
        } else if (!locked(a4e)) {
            p.add(notLocked("A4e", a4e));
        } else if (!a4e.run().equals(core.a4eRun())) {
            p.add(wording.line(A5_CORE_OLDER, core.run(), a4e.run()));
        }
        return p;
    }

    /** Jan's {@code newest_core}: the core run must be valid. */
    static void requireValid(Core core, Prompt2Texts wording) {
        if (!"valid".equals(core.control().path("run_status").asText(null))) {
            throw new IllegalStateException(wording.line(A5_CORE_NOT_VALID, core.run(), Prompt2Py.get(core.control(), "run_status", "None")));
        }
    }

    /** Whether a module run's outcome (A4e, A5) is locked_valid. */
    static boolean locked(Prompt2A4e.Locked run) {
        return Prompt2Turns.LOCKED.equals(run.module().output().path("module_lock_status").asText(null));
    }

    /** "&lt;name> in &lt;run> is &lt;module_lock_status>", as Jan reports an outcome that is not locked_valid. */
    static String notLocked(String name, Prompt2A4e.Locked run) {
        return name + " in " + run.run() + " is " + lockStatus(run);
    }

    /** {@code str(d.get("module_lock_status"))}: "None" when missing. */
    static String lockStatus(Prompt2A4e.Locked run) {
        return Prompt2Py.get(run.module().output(), "module_lock_status", "None");
    }

    // ---------- doc 17, the existing set and the candidates ----------

    /** Jan's {@code norm}: without the parts in brackets, single spaces, lower case. */
    static String norm(String name) {
        return Prompt2Text.pyStrip(SPACES.matcher(BRACKETED.matcher(name).replaceAll("")).replaceAll(" ")).toLowerCase(Locale.ROOT);
    }

    /**
     * Jan's {@code lab_index}: the doc 17 table rows, columns by their header ("Geldt als aanwezig bij" and "Wat meet de
     * analyse" are optional), plus the aliases named as "Nr N komt in laboratoriumrapporten ook voor als …".
     */
    static List<Lab> labIndex(String doc17, Prompt2Texts wording) {
        List<String[]> rows = new ArrayList<>();
        List<Map<String, Integer>> heads = new ArrayList<>();
        Map<String, Integer> head = new HashMap<>();
        for (String line : Prompt2Py.splitLines(doc17)) {
            String[] raw = Prompt2Text.strip(Prompt2Text.pyStrip(line), "|").split("\\|", -1);
            String[] cells = new String[raw.length];
            for (int i = 0; i < raw.length; i++) {
                cells[i] = Prompt2Text.pyStrip(raw[i]);
            }
            if (cells[0].equals("Nr")) {
                head = new HashMap<>();
                for (int i = 0; i < cells.length; i++) {
                    head.put(cells[i].toLowerCase(Locale.ROOT), i);
                }
            } else if (cells.length >= 4 && isDigits(cells[0])) {
                rows.add(cells);
                heads.add(head);
            }
        }
        Map<Integer, List<String>> aliases = new HashMap<>();
        Matcher m = Pattern.compile(wording.line(A5_ALIAS_PATTERN), U).matcher(doc17);
        while (m.find()) {
            aliases.computeIfAbsent(Integer.parseInt(m.group(1)), k -> new ArrayList<>()).add(Prompt2Text.pyStrip(m.group(2)));
        }
        List<Lab> out = new ArrayList<>();
        for (int r = 0; r < rows.size(); r++) {
            String[] cells = rows.get(r);
            Map<String, Integer> h = heads.get(r);
            List<String> presentWith = new ArrayList<>();
            for (String x : column(cells, h, wording.line(A5_COLUMN_PRESENT_WITH)).split(";", -1)) {
                if (!Prompt2Text.pyStrip(x).isEmpty()) {
                    presentWith.add(Prompt2Text.pyStrip(x));
                }
            }
            int nr = Integer.parseInt(cells[0]);
            out.add(new Lab(nr, cells[1], LAB_TYPES.contains(cells[2]) ? cells[2] : "other", cells[3], presentWith,
                    column(cells, h, wording.line(A5_COLUMN_MEASURES)), aliases.getOrDefault(nr, List.of())));
        }
        return out;
    }

    private static boolean isDigits(String s) {
        return !s.isEmpty() && s.codePoints().allMatch(c -> Character.isDigit(c));
    }

    private static String column(String[] cells, Map<String, Integer> head, String name) {
        Integer i = head.get(name);
        return i != null && i < cells.length ? cells[i] : "";
    }

    /** The existing analysis set and its warnings. */
    record Existing(Set<String> present, List<String> warnings) {
    }

    /**
     * Jan's {@code existing_set} (A4_EXISTING_ANALYSIS_SET, SM 21.6.1): HMA when A4b is present, HRV when A4c is present,
     * every A4d report by canonical name (without the part in brackets, or an alias), plus what counts as present through
     * the doc 17 column. Unlike Jan's, an HRV measurement also counts without A4c, so A5 never proposes one the client has.
     */
    static Existing existingSet(List<Lab> index, Map<String, Prompt2A4e.Locked> lock, boolean hrvMeasured, Prompt2Texts wording) {
        Set<String> present = new TreeSet<>();
        List<String> w = new ArrayList<>();
        Set<String> names = new HashSet<>();
        index.forEach(r -> names.add(r.name()));
        if ("present".equals(status(lock, "A4b")) && names.contains(wording.line(A5_HMA_NAME))) {
            present.add(wording.line(A5_HMA_NAME));
        }
        if ((hrvMeasured || "present".equals(status(lock, "A4c"))) && names.contains(wording.line(A5_HRV_NAME))) {
            present.add(wording.line(A5_HRV_NAME));
        }
        if ("present".equals(status(lock, "A4d"))) {
            for (JsonNode rep : lock.get("A4d").module().output().path("sections").path("lab_reports")) {
                String c = Prompt2Py.get(rep, "canonical_lab_analysis", "");
                List<String> hit = new ArrayList<>();
                for (Lab r : index) {
                    Set<String> known = new HashSet<>(List.of(norm(r.name())));
                    r.aliases().forEach(a -> known.add(norm(a)));
                    if (known.contains(norm(c))) {
                        hit.add(r.name());
                    }
                }
                if (!hit.isEmpty()) {
                    present.addAll(hit);
                } else {
                    w.add(wording.line(A5_REPORT_NOT_IN_INDEX, Prompt2Py.get(rep, "lab_report_id", ""), c));
                }
            }
        }
        for (Lab r : index) {  // doc 17 column 'Geldt als aanwezig bij'
            if (r.presentWith().stream().anyMatch(p -> present.contains(p))) {
                present.add(r.name());
            }
        }
        return new Existing(present, w);
    }

    private static String status(Map<String, Prompt2A4e.Locked> lock, String module) {
        Prompt2A4e.Locked l = lock.get(module);
        return l == null ? null : l.module().output().path("status").asText(null);
    }

    static List<Lab> candidates(List<Lab> index, Set<String> present) {
        return index.stream().filter(r -> !present.contains(r.name())).toList();
    }

    // ---------- the intake ----------

    /** Jan's {@code _flat}: a value as one line ("k: v; …" for an object, "a; b" for a list). */
    static String flat(JsonNode v) {
        if (v != null && v.isObject()) {
            List<String> parts = new ArrayList<>();
            v.properties().forEach(e -> {
                if (!flat(e.getValue()).isEmpty()) {
                    parts.add(e.getKey() + ": " + flat(e.getValue()));
                }
            });
            return String.join("; ", parts);
        }
        if (v != null && v.isArray()) {
            List<String> parts = new ArrayList<>();
            v.forEach(x -> {
                if (!flat(x).isEmpty()) {
                    parts.add(flat(x));
                }
            });
            return String.join("; ", parts);
        }
        String text = Prompt2Py.truthy(v) ? Prompt2Py.str(v) : "";
        return Prompt2Text.pyStrip(SPACES.matcher(text).replaceAll(" "));
    }

    /** The intake text and its valid references (INTAKE_&lt;id&gt;, PERSONAL). */
    record Intake(String text, Set<String> refs) {
    }

    /**
     * Jan's {@code intake_block}: the intake questions with an answer as INTAKE_&lt;id&gt;, and the health fields of the
     * personal data as PERSONAL. Name, contact details and biography are left out.
     */
    static Intake intakeBlock(JsonNode intake, JsonNode personal, Prompt2Texts wording) {
        List<String> lines = new ArrayList<>();
        Set<String> refs = new LinkedHashSet<>();
        for (JsonNode sec : orEmpty(orEmpty(intake).path("structured_data")).path("sections")) {
            lines.add("-- " + Prompt2Py.get(sec, "title", ""));
            walk(sec, lines, refs);
        }
        JsonNode pd = orEmpty(orEmpty(personal).path("structured_data"));
        List<String> pl = new ArrayList<>();
        for (String k : PERSONAL_FIELDS) {
            if (!flat(pd.get(k)).isEmpty()) {
                pl.add(k + ": " + flat(pd.get(k)));
            }
        }
        if (!pl.isEmpty()) {
            refs.add("PERSONAL");
            lines.add("");
            lines.add(wording.line(A5_PERSONAL));
            lines.addAll(pl);
        }
        return new Intake(String.join("\n", lines), refs);
    }

    private static void walk(JsonNode sec, List<String> lines, Set<String> refs) {
        for (JsonNode q : list(sec.get("questions"))) {
            String a = flat(q.get("answer"));
            if (!a.isEmpty() && Prompt2Py.truthy(q.get("id"))) {
                String ref = "INTAKE_" + Prompt2Py.str(q.get("id"));
                refs.add(ref);
                lines.add(ref + " | " + flat(q.get("question")) + "\n" + a);
            }
        }
        for (JsonNode sub : list(sec.get("subsections"))) {
            walk(sub, lines, refs);
        }
    }

    /** {@code x or {}}: an empty object for a falsy value. */
    private static JsonNode orEmpty(JsonNode node) {
        return Prompt2Py.truthy(node) ? node : NODES.objectNode();
    }

    /** {@code x or []} for a list (nothing for another value). */
    private static List<JsonNode> list(JsonNode node) {
        List<JsonNode> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(x -> out.add(x));
        }
        return out;
    }

    // ---------- the prompt ----------

    /**
     * Jan's {@code scopes} (v0.3): what each candidate measures: the doc 17 column "Wat meet de analyse", and only when
     * that cell is empty the start of its doc 23 section (without subheadings and KEY lines, at most 700 characters).
     */
    static Map<String, String> scopes(List<Lab> cands, List<Prompt2A4d.Route> routes, String doc23) {
        int limit = 700;
        Map<String, String> out = new LinkedHashMap<>();
        cands.stream().filter(r -> !r.measures().isEmpty()).forEach(r -> out.put(r.name(), r.measures()));
        for (Lab r : cands) {
            if (out.containsKey(r.name())) {
                continue;
            }
            String key = routes.stream().filter(route -> norm(route.canonicalLabAnalysis()).equals(norm(r.name())))
                    .map(route -> route.docKey()).findFirst().orElse(null);
            if (key == null) {
                continue;
            }
            String num = key.split(":", -1)[1];
            Matcher m = Pattern.compile("^###\\s+" + Pattern.quote(num) + "\\s.*?$(.*?)(?=^###\\s|\\z)",
                    Pattern.MULTILINE | Pattern.DOTALL | Pattern.UNIX_LINES | U).matcher(doc23);
            if (!m.find()) {
                continue;
            }
            String body = DOC23_SUBHEAD.matcher(m.group(1)).replaceAll(" ").replace("**", "");
            String text = Prompt2Text.pyStrip(SPACES.matcher(body).replaceAll(" "));
            int length = text.codePointCount(0, text.length());
            out.put(r.name(), length > limit ? text.substring(0, text.offsetByCodePoints(0, limit)) + "…" : text);
        }
        return out;
    }

    /** Jan's {@code observations}: the A4e observations as OBS_01, OBS_02, …. */
    static List<Obs> observations(JsonNode a4e) {
        List<Obs> out = new ArrayList<>();
        List<JsonNode> all = list(a4e.get("observations"));
        for (int i = 0; i < all.size(); i++) {
            out.add(new Obs(String.format("OBS_%02d", i + 1), all.get(i)));
        }
        return out;
    }

    /** Jan's {@code build_prompt}: A1 with the tension fields it represents, A3, the observations, the intake, the sets. */
    static String prompt(JsonNode ctl, List<Obs> obs, Set<String> present, List<Lab> cands, String intakeText,
                         Map<String, String> scopes, Prompt2Texts wording) {
        JsonNode a1 = orEmpty(ctl.get("a1"));
        Map<String, JsonNode> ftfs = new HashMap<>();
        list(ctl.get("ftfs")).forEach(f -> ftfs.put(Prompt2Py.str(f.get("ftf_id")), f));
        List<String> out = new ArrayList<>(List.of(wording.line(A5_HEAD_A1)));
        List<String[]> kinds = new ArrayList<>();
        List<JsonNode> ies = new ArrayList<>(List.of(orEmpty(a1.get("primary_ie"))));
        kinds.add(new String[]{"primary"});
        for (JsonNode s : list(a1.get("secondary_ie"))) {
            ies.add(s);
            kinds.add(new String[]{"secondary"});
        }
        for (int i = 0; i < ies.size(); i++) {
            JsonNode x = ies.get(i);
            out.add(kinds.get(i)[0] + ": " + Prompt2Py.get(x, "ie_title", ""));
            for (JsonNode fid : list(x.get("represented_ftf_ids"))) {
                JsonNode f = ftfs.get(Prompt2Py.str(fid));
                if (f != null && f.size() > 0) {
                    out.add("  - " + Prompt2Py.get(f, "identity", "") + ": " + Prompt2Py.get(f, "functional_directionality", ""));
                }
            }
        }
        if (Prompt2Py.truthy(a1.get("primary_selection_basis"))) {
            out.add(wording.line(A5_BASIS, Prompt2Text.pyStrip(A1_IDS.matcher(Prompt2Py.str(a1.get("primary_selection_basis"))).replaceAll(""))));
        }
        out.addAll(List.of("", wording.line(A5_HEAD_A3)));
        for (JsonNode x : list(ctl.get("a3"))) {
            String c = x.path("classification").asText(null);
            if ("direct".equals(c) || "indirect".equals(c)) {
                out.add(c + ": " + Prompt2Py.get(x, "heta_name", "") + ": "
                        + Prompt2Text.pyStrip(A3_IDS.matcher(Prompt2Py.get(x, "basis", "")).replaceAll("")));
            }
        }
        out.addAll(List.of("", wording.line(A5_HEAD_OBSERVATIONS)));
        for (Obs o : obs) {
            JsonNode x = o.observation();
            out.add(wording.line(A5_OBSERVATION, o.ref(), Prompt2Py.get(x, "relation", ""),
                    Prompt2Py.get(x, "uncertainty_label", ""), Prompt2Py.get(x, "text", ""),
                    (Prompt2Py.truthy(x.get("uncertainty_note")) ? wording.line(A5_UNCERTAINTY_NOTE, Prompt2Py.str(x.get("uncertainty_note"))) : "")));
        }
        if (!intakeText.isEmpty()) {
            out.addAll(List.of("", wording.line(A5_HEAD_INTAKE),
                    intakeText));
        }
        out.addAll(List.of("", wording.line(A5_HEAD_PRESENT)));
        out.addAll(present.isEmpty() ? List.of("geen") : new TreeSet<>(present));
        out.addAll(List.of("", wording.line(A5_HEAD_CANDIDATES)));
        if (cands.isEmpty()) {
            out.add(wording.line(A5_NO_CANDIDATES));
        }
        for (Lab r : cands) {
            String scope = scopes.get(r.name());
            out.add(wording.line(A5_CANDIDATE, r.name(), r.labType(), scope != null && !scope.isEmpty() ? wording.line(A5_MEASURES, scope) : ""));
        }
        out.addAll(List.of("", wording.line(ANSWER_CONTRACT), wording.line(CONTRACT_NOTE)));
        return String.join("\n", out);
    }

    // ---------- the checks ----------

    private static boolean has(String t, String w) {
        return Pattern.compile("(?<![" + WORD + "])" + Pattern.quote(w) + "(?![" + WORD + "])").matcher(t).find();
    }

    private static boolean starts(String t, String w) {
        return Pattern.compile("(?<![" + WORD + "])" + Pattern.quote(w)).matcher(t).find();
    }

    /**
     * Jan's {@code validate_a5}: fields and enums, basis references that exist, lab proposals exactly from the candidates
     * with the doc 17 lab type and no duplicates, no item-type leakage, no diagnosis, cause, advice or urgency, no method
     * terms or internal IDs, and an uncertainty not below that of its basis. Problems start with the SM failure code where
     * one applies.
     */
    static Prompt2Turns.Check check(JsonNode a, List<Obs> obs, List<Lab> cands, Set<String> present, List<Lab> index,
                                    List<String> hetaNames, Set<String> intakeRefs, Prompt2Texts wording) {
        List<String> p = new ArrayList<>();
        List<String> w = new ArrayList<>();
        Map<String, JsonNode> by = new LinkedHashMap<>();
        obs.forEach(o -> by.put(o.ref(), o.observation()));
        Set<String> refsOk = new HashSet<>(by.keySet());
        refsOk.addAll(List.of("A1", "A3"));
        refsOk.addAll(intakeRefs);
        List<String> miss = TOP.stream().filter(k -> !a.has(k)).toList();
        if (!miss.isEmpty()) {
            p.add(wording.line(FIELDS_MISSING, Prompt2Py.repr(miss)));
        }
        List<String> extra = new ArrayList<>();
        a.fieldNames().forEachRemaining(k -> {
            if (!TOP.contains(k)) {
                extra.add(k);
            }
        });
        if (!extra.isEmpty()) {
            p.add(wording.line(FIELDS_EXTRA, Prompt2Py.repr(extra)));
        }
        Map<String, Lab> cand = new LinkedHashMap<>();
        cands.forEach(r -> cand.put(r.name(), r));
        Set<String> labNames = new HashSet<>();
        index.forEach(r -> {
            labNames.add(norm(r.name()));
            r.aliases().forEach(x -> labNames.add(norm(x)));
        });
        Set<String> cited = new HashSet<>();
        Map<String, String> seen = new HashMap<>();
        Map<String, String> rfUnits = new HashMap<>();

        String[][] lists = {{"intake_attention_points", "intake"}, {"red_flags", "flag"}, {"additional_lab_analysis", "lab"}};
        for (String[] list : lists) {
            String key = list[0];
            String kind = list[1];
            JsonNode items = a.get(key);
            if (items == null || !items.isArray()) {
                p.add(wording.line(NOT_A_LIST, key));
                continue;
            }
            List<String> fields = kind.equals("lab") ? LAB_ITEM : ITEM;
            for (int i = 0; i < items.size(); i++) {
                JsonNode it = items.get(i);
                String tag = key + " " + (i + 1);
                if (!it.isObject()) {
                    p.add(wording.line(ITEM_NO_OBJECT, tag));
                    continue;
                }
                List<String> missing = fields.stream().filter(k -> !it.has(k)).toList();
                if (!missing.isEmpty()) {
                    p.add(wording.line(ITEM_FIELDS_MISSING, tag, Prompt2Py.repr(missing)));
                }
                List<String> outside = new ArrayList<>();
                it.fieldNames().forEachRemaining(k -> {
                    if (!fields.contains(k)) {
                        outside.add(k);
                    }
                });
                if (!outside.isEmpty()) {
                    p.add(wording.line(ITEM_FIELDS_EXTRA, tag, Prompt2Py.repr(outside)));
                }
                if (!Prompt2Py.textIn(it.get("attention_category"), kind.equals("lab") ? LAB_CATS : CATS)) {
                    p.add(wording.line(A5_CATEGORY, tag, Prompt2Py.repr(it.get("attention_category"))));
                }
                // refs_check
                List<JsonNode> refs = it.get("basis_refs") != null && it.get("basis_refs").isArray() ? list(it.get("basis_refs")) : List.of();
                ArrayNode bad = NODES.arrayNode();
                refs.stream().filter(r -> !Prompt2Py.textIn(r, refsOk)).forEach(r -> bad.add(r));
                if (refs.isEmpty() || !bad.isEmpty()) {
                    p.add(wording.line(A5_BASIS_REFS, tag, Prompt2Py.repr(bad)));
                }
                refs.stream().filter(r -> Prompt2Py.textIn(r, by.keySet())).forEach(r -> cited.add(r.textValue()));
                textChecks(tag, Prompt2Py.get(it, kind.equals("lab") ? "rationale" : "text", ""), kind, hetaNames, labNames, seen, p, w, wording);
                if (kind.equals("flag")) {
                    String text = Prompt2Text.pyStrip(Prompt2Py.get(it, "text", ""));
                    if (text.endsWith("?")) {
                        w.add(wording.line(A5_FLAG_IS_QUESTION, tag));
                    }
                    int sentences = 0;
                    for (Matcher m = SENTENCE_END.matcher(text); m.find(); ) {
                        sentences++;
                    }
                    if (sentences > 2) {
                        w.add(wording.line(A5_FLAG_TOO_LONG, tag));
                    }
                    // v0.7: one red flag per analysis (warning only, no repair turn)
                    Set<String> units = new TreeSet<>();
                    for (JsonNode r : pyIter(it.get("basis_refs"))) {
                        if (Prompt2Py.textIn(r, by.keySet())) {
                            for (JsonNode u : pyIter(by.get(r.textValue()).get("source_refs"))) {
                                if (!Prompt2Py.str(u).startsWith("BRON_A4a")) {
                                    units.add(Prompt2Py.str(u));
                                }
                            }
                        }
                    }
                    for (String u : units) {
                        if (rfUnits.containsKey(u)) {
                            w.add(wording.line(A5_FLAG_SAME_ANALYSIS, tag, u, rfUnits.get(u)));
                        } else {
                            rfUnits.put(u, tag);
                        }
                    }
                }
                if (kind.equals("lab")) {
                    JsonNode n = it.get("canonical_lab_analysis");
                    if (Prompt2Py.textIn(n, present)) {
                        p.add(wording.line(A5_ALREADY_PRESENT, tag, Prompt2Py.repr(n)));
                    } else if (!Prompt2Py.textIn(n, cand.keySet())) {
                        p.add(wording.line(A5_NOT_A_CANDIDATE, tag, Prompt2Py.repr(n)));
                    } else if (!Prompt2Py.textIn(it.get("lab_type"), List.of(cand.get(n.textValue()).labType()))) {
                        p.add(wording.line(A5_LAB_TYPE, tag, Prompt2Py.repr(it.get("lab_type")), cand.get(n.textValue()).labType()));
                    }
                }
            }
            if (kind.equals("lab")) {
                List<JsonNode> names = new ArrayList<>();
                items.forEach(it -> {
                    if (it.isObject()) {
                        names.add(it.has("canonical_lab_analysis") ? it.get("canonical_lab_analysis") : NODES.nullNode());
                    }
                });
                if (names.size() != new HashSet<>(names).size()) {
                    p.add(wording.line(A5_DUPLICATE_ANALYSIS));
                }
            }
        }
        JsonNode unc = a.get("uncertainty_label");
        List<JsonNode> pool = new ArrayList<>();
        cited.forEach(r -> pool.add(by.get(r)));
        if (pool.isEmpty()) {
            pool.addAll(by.values());
        }
        String floor = "Laag";
        for (JsonNode o : pool) {
            JsonNode label = o.get("uncertainty_label");
            if (Prompt2Py.textIn(label, ORDER.keySet()) && ORDER.get(label.textValue()) > ORDER.get(floor)) {
                floor = label.textValue();
            }
        }
        if (!Prompt2Py.textIn(unc, ORDER.keySet())) {
            p.add(wording.line(UNCERTAINTY_LABEL));
        } else if (ORDER.get(unc.textValue()) < ORDER.get(floor)) {
            p.add(wording.line(A5_UNCERTAINTY_LOWERED, unc.textValue(), floor));
        }
        return new Prompt2Turns.Check(p, w);
    }

    /** Jan's {@code text_checks} for one item text. */
    private static void textChecks(String tag, String text, String kind, List<String> hetaNames, Set<String> labNames,
                                   Map<String, String> seen, List<String> p, List<String> w, Prompt2Texts wording) {
        String t = text.toLowerCase(Locale.ROOT);
        String stripped = Prompt2Text.pyStrip(text);
        if (stripped.codePointCount(0, stripped.length()) < 20) {
            p.add(wording.line(A5_TEXT_TOO_SHORT, tag));
        }
        if (BRACKETS.matcher(text).find()) {
            p.add(wording.line(ITEM_FORBIDDEN_CHARACTERS, tag));
        }
        Set<String> fb = new TreeSet<>();
        wording.words(A5_FORBIDDEN).stream().filter(x -> starts(t, x)).forEach(x -> fb.add(x));
        wording.words(A5_FORBIDDEN_WHOLE).stream().filter(x -> has(t, x)).forEach(x -> fb.add(x));
        if (!fb.isEmpty()) {
            p.add(wording.line(A5_FORBIDDEN_LANGUAGE, tag, Prompt2Py.repr(fb)));
        }
        Set<String> methodTerms = new TreeSet<>();
        wording.words(A5_METHOD_TERMS).stream().filter(x -> has(t, x)).forEach(x -> methodTerms.add(x));
        hetaNames.stream().filter(h -> h != null && !h.isEmpty() && has(t, h.toLowerCase(Locale.ROOT))).forEach(h -> methodTerms.add(h));
        List<String> mt = new ArrayList<>(methodTerms);
        if (IE_NUMBER.matcher(text).find()) {
            mt.add("IE/HETA-nummer");
        }
        if (!mt.isEmpty()) {
            p.add(wording.line(A5_METHOD_LANGUAGE, tag, Prompt2Py.repr(mt)));
        }
        if (HIJ_HEM.matcher(t).find()) {
            p.add(wording.line(A5_PRONOUN, tag));
        }
        if (ZIJ.matcher(t).find()) {
            w.add(wording.line(A5_PRONOUN_ZIJ, tag));
        }
        if (kind.equals("intake") && text.chars().filter(c -> c == '?').count() > 1) {
            w.add(wording.line(A5_MORE_QUESTIONS, tag));
        }
        if (INTERNAL_REF.matcher(text).find()) {
            p.add(wording.line(A5_INTERNAL_REF, tag));
        }
        if (!kind.equals("lab")) {
            Set<String> lk = new TreeSet<>();
            wording.words(A5_LAB_WORDS).stream().filter(x -> has(t, x)).forEach(x -> lk.add(x));
            labNames.stream().filter(n -> !n.isEmpty() && t.contains(n)).forEach(n -> lk.add(n));
            if (!lk.isEmpty()) {
                p.add(wording.line(A5_NAMES_ANALYSIS, tag, Prompt2Py.repr(lk)));
            }
        } else {
            if (text.contains("?")) {
                p.add(wording.line(A5_LAB_QUESTION, tag));
            }
            Set<String> cf = new TreeSet<>();
            wording.words(A5_CONFIRMING_WORDS).stream().filter(x -> starts(t, x)).forEach(x -> cf.add(x));
            if (!cf.isEmpty()) {
                p.add(wording.line(A5_CONFIRMATION, tag, Prompt2Py.repr(cf)));
            }
        }
        String key = Prompt2Text.pyStrip(NON_WORD.matcher(t).replaceAll(" "));
        if (seen.containsKey(key)) {
            p.add(wording.line(A5_SAME_CONTENT, tag, seen.get(key)));
        }
        seen.put(key, tag);
    }

    /** {@code for x in value or []}: the items of a list, the characters of a text, the keys of an object. */
    private static List<JsonNode> pyIter(JsonNode value) {
        List<JsonNode> out = new ArrayList<>();
        if (!Prompt2Py.truthy(value)) {
            return out;
        }
        if (value.isArray()) {
            value.forEach(x -> out.add(x));
        } else if (value.isTextual()) {
            value.textValue().codePoints().forEach(c -> out.add(TextNode.valueOf(new String(Character.toChars(c)))));
        } else if (value.isObject()) {
            value.fieldNames().forEachRemaining(k -> out.add(TextNode.valueOf(k)));
        }
        return out;
    }

    // ---------- the run ----------

    /**
     * Runs A5 (Jan's {@code setup_a5} and the single-turn branch of {@code p2_run_modules.main}): the gate,
     * A5_bronnen_controle.tsv, one turn, then A5.json with the sources it rests on and the existing analysis set.
     *
     * @param lock     the locked outcomes of A4a–A4d
     * @param a4e      the newest A4e module run
     * @param core     the core run A5 rests on
     * @param intake   the client's intake questionnaire file (as Prompt 1 reads it), or null
     * @param personal the client's personal data file, or null
     * @param hrvMeasured the client's sources have an HRV measurement, also when A4c did not assess it
     * @throws IllegalStateException when the gate fails (INVALID_A5_DERIVATION_ORDER) or the core run is not valid
     */
    static Prompt2Turns.ModuleRun run(Map<String, Prompt2A4e.Locked> lock, Prompt2A4e.Locked a4e, Core core, JsonNode intake,
                                      JsonNode personal, boolean hrvMeasured, Prompt2Release release, Prompt2Turns turns) {
        Prompt2Texts wording = release.texts();
        List<String> bad = gate(Prompt2A4e.lockProblems(lock, wording), a4e, core, wording);
        if (!bad.isEmpty()) {
            throw new IllegalStateException(wording.line(A5_STOPPED, String.join("\n- ", bad)));
        }
        List<Lab> index = labIndex(release.documents().get("17"), wording);
        Existing existing = existingSet(index, lock, hrvMeasured, wording);
        Set<String> present = existing.present();
        List<Lab> cands = candidates(index, present);
        List<Obs> obs = observations(a4e.module().output());
        Map<String, String> files = new LinkedHashMap<>();
        StringBuilder tsv = new StringBuilder("soort\twaarde\nkernrun\t" + core.run() + "\nA4e\t" + a4e.run() + "\n");
        present.forEach(n -> tsv.append("aanwezig\t").append(n).append('\n'));
        cands.forEach(r -> tsv.append("kandidaat\t").append(r.name()).append('\t').append(r.labType()).append('\n'));
        for (Obs o : obs) {
            List<String> refs = new ArrayList<>();
            list(o.observation().get("source_refs")).forEach(r -> refs.add(Prompt2Py.str(r)));
            tsv.append(o.ref()).append('\t').append(Prompt2Py.get(o.observation(), "uncertainty_label", "")).append('\t')
                    .append(String.join(", ", refs)).append('\n');
        }
        existing.warnings().forEach(x -> tsv.append("waarschuwing\t").append(x).append('\n'));
        files.put("A5_bronnen_controle.tsv", tsv.toString());
        List<String> hetaNames = new ArrayList<>();
        for (JsonNode x : list(core.control().get("a3"))) {
            if (Prompt2Py.textIn(x.get("classification"), List.of("direct", "indirect"))) {
                hetaNames.add(Prompt2Py.get(x, "heta_name", ""));
            }
        }
        Intake intakeBlock = intakeBlock(intake, personal, wording);
        String prompt = prompt(core.control(), obs, present, cands, intakeBlock.text(),
                scopes(cands, Prompt2A4d.routes(wording), release.documents().get("23")), wording);
        Prompt2Turns.Result result = turns.run(new Prompt2Turns.Turn(TURN, release.parts().get(TURN), prompt,
                Prompt2Turns.strictSchema(release.answerContracts().get(TURN)),
                answer -> check(answer, obs, cands, present, index, hetaNames, intakeBlock.refs(), wording), null, answer -> List.of()), files);
        ObjectNode out = NODES.objectNode();
        out.put("module_id", MODULE_ID);
        out.put("status", "present");
        out.put("module_lock_status", result.lock());
        if (Prompt2Py.truthy(result.answer()) && result.answer() instanceof ObjectNode answer) {
            out.setAll(answer);
        }
        ObjectNode sources = out.putObject("sources");
        sources.put("core_run", core.run());
        sources.put("A4e", a4e.run());
        ArrayNode existingSet = out.putArray("a4_existing_analysis_set");
        present.forEach(n -> existingSet.add(n));
        files.put("A5.json", Prompt2Py.dumpsIndent1(out));
        return new Prompt2Turns.ModuleRun(out, result.lock(), files);
    }

    // ---------- the platform form ----------

    /**
     * Jan's {@code obs_analyses} (v0.5): per A4e observation (OBS_nn) the analyses behind it (A4b HMA, A4c HRV, A4d
     * reports), through its source references and the A4e control file. Questionnaires (A4a) give no analysis.
     */
    static Map<String, List<ObjectNode>> obsAnalyses(JsonNode a4eObservations, List<Map<String, String>> unitRows, JsonNode labReports,
                                                     Prompt2Texts wording) {
        Map<String, ObjectNode> labs = new LinkedHashMap<>();
        for (JsonNode r : list(labReports)) {
            ObjectNode a = NODES.objectNode();
            a.set("analysis_module_id", r.has("analysis_module_id") ? r.get("analysis_module_id") : TextNode.valueOf(""));
            a.set("title", r.has("canonical_lab_analysis") ? r.get("canonical_lab_analysis") : TextNode.valueOf(""));
            labs.put(Prompt2Py.get(r, "lab_report_id", ""), a);
        }
        Map<String, ObjectNode> byRef = new HashMap<>();
        for (Map<String, String> row : unitRows) {
            String mod = row.getOrDefault("module", "");
            List<String> words = Prompt2Text.pySplit(row.getOrDefault("bron", ""));
            String last = words.isEmpty() ? null : words.get(words.size() - 1);
            if (mod.equals("A4b")) {
                byRef.put(row.get("ref"), analysis("A4b_HMA", wording.line(A5_HMA_NAME)));
            } else if (mod.equals("A4c")) {
                byRef.put(row.get("ref"), analysis("A4c_HRV", wording.line(A5_HRV_NAME)));
            } else if (mod.equals("A4d") && last != null && labs.containsKey(last)) {
                byRef.put(row.get("ref"), labs.get(last));
            }
        }
        Map<String, List<ObjectNode>> out = new LinkedHashMap<>();
        List<JsonNode> all = list(a4eObservations);
        for (int i = 0; i < all.size(); i++) {
            List<ObjectNode> seen = new ArrayList<>();
            for (JsonNode r : pyIter(all.get(i).get("source_refs"))) {
                ObjectNode a = r.isTextual() ? byRef.get(r.textValue()) : null;
                if (a != null && !seen.contains(a)) {
                    seen.add(a);
                }
            }
            out.put(String.format("OBS_%02d", i + 1), seen);
        }
        return out;
    }

    private static ObjectNode analysis(String moduleId, String title) {
        ObjectNode a = NODES.objectNode();
        a.put("analysis_module_id", moduleId);
        a.put("title", title);
        return a;
    }

    /** Jan's {@code lab_module_ids}: doc 17 name → module ID: the A4d routes plus HMA (A4b_HMA) and HRV (A4c_HRV). */
    static Map<String, String> labModuleIds(Prompt2Texts wording) {
        Map<String, String> ids = new LinkedHashMap<>();
        Prompt2A4d.routes(wording).forEach(r -> ids.put(r.canonicalLabAnalysis(), r.analysisModuleId()));
        ids.put(wording.line(A5_HMA_NAME), "A4b_HMA");
        ids.put(wording.line(A5_HRV_NAME), "A4c_HRV");
        return ids;
    }

    /**
     * Jan's {@code production_a5} (decision 18-11-2026, v0.6): three lists in fixed order, each item with an ID:
     * intake attention points (IAP_nn), red flags (RF_nn: title and module ID of the analyses behind it, several joined
     * with " + ", empty when it rests only on questionnaires or the intake) and lab proposals (LAB_nn with the module ID).
     */
    static ObjectNode production(JsonNode a5, Map<String, String> moduleIds, Map<String, List<ObjectNode>> obsSrc) {
        ObjectNode out = NODES.objectNode();
        ArrayNode iap = out.putArray("intake_attention_points");
        List<JsonNode> points = list(a5 == null ? null : a5.get("intake_attention_points"));
        for (int i = 0; i < points.size(); i++) {
            ObjectNode x = iap.addObject();
            x.put("ID", String.format("IAP_%02d", i + 1));
            x.set("attention_category", points.get(i).get("attention_category"));
            x.set("text", points.get(i).get("text"));
        }
        ArrayNode rf = out.putArray("red_flags");
        List<JsonNode> flags = list(a5 == null ? null : a5.get("red_flags"));
        for (int i = 0; i < flags.size(); i++) {
            List<ObjectNode> src = new ArrayList<>();
            for (JsonNode r : pyIter(flags.get(i).get("basis_refs"))) {
                for (ObjectNode s : r.isTextual() ? obsSrc.getOrDefault(r.textValue(), List.of()) : List.<ObjectNode>of()) {
                    if (!src.contains(s)) {
                        src.add(s);
                    }
                }
            }
            ObjectNode x = rf.addObject();
            x.put("ID", String.format("RF_%02d", i + 1));
            x.put("title", String.join(" + ", src.stream().map(s -> s.path("title").asText()).toList()));
            x.put("analysis_module_id", String.join(" + ", src.stream().map(s -> s.path("analysis_module_id").asText()).toList()));
            x.set("text", flags.get(i).get("text"));
        }
        ArrayNode lab = out.putArray("additional_lab_analysis");
        List<JsonNode> labs = list(a5 == null ? null : a5.get("additional_lab_analysis"));
        for (int i = 0; i < labs.size(); i++) {
            JsonNode x = labs.get(i);
            ObjectNode y = lab.addObject();
            y.put("ID", String.format("LAB_%02d", i + 1));
            y.put("analysis_module_id", moduleIds.getOrDefault(Prompt2Py.str(x.get("canonical_lab_analysis")), ""));
            y.set("title", x.get("canonical_lab_analysis"));
            y.set("lab_type", x.get("lab_type"));
            y.set("attention_category", x.get("attention_category"));
            y.set("text", x.get("rationale"));
        }
        return out;
    }
}
