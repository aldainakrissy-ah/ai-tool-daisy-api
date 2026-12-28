package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashMap;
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
 * Module A4d (laboratory), Jan's {@code p2_a4d.py} (prototype v0.4, doc 23 v1.7 keys) and its setup in
 * {@code p2_run_modules.py}: one turn per laboratory report, each with the generic doc 23 keys and the one
 * analysis module the backend selects.
 * <ul>
 *   <li>{@link #route}: the doc 23 module from the analysis and file name;</li>
 *   <li>{@link #fixedFields}: the fields the backend sets (never written by the model);</li>
 *   <li>{@link #source}: the report as the model sees it, the client's name and birth date redacted, repeating page
 *       headers and literature references removed;</li>
 *   <li>{@link #iodineRules}: the fixed classifications of the iodine module (doc 23 §5.8);</li>
 *   <li>{@link #check}: Jan's checks; {@link #run}: the module output with a report per lab.</li>
 * </ul>
 */
final class Prompt2A4d {

    static final String MODULE_ID = "A4d_LAB";
    /**
     * The doc 23 module per analysis: its key and module ID, the more specific analysis first (doc 23 §0.4, §5). The
     * analysis name and the words that recognise it come from the release texts.
     */
    static final Map<String, String> MODULES = new LinkedHashMap<>();

    static {
        MODULES.put("23:5.3", "A4D_STRESS_PROFIEL_PLUS");
        MODULES.put("23:5.2", "A4D_CORTISOL_SPEEKSEL");
        MODULES.put("23:5.1", "A4D_VITAMINE_D3");
        MODULES.put("23:5.4", "A4D_IR_COMBI");
        MODULES.put("23:5.5", "A4D_MAAGZUUR");
        MODULES.put("23:5.7", "A4D_GEZONDHEIDSCHECK_DARM");
        MODULES.put("23:5.6", "A4D_DARM_MICROBIOOM");
        MODULES.put("23:5.8", "A4D_JODIUM_BROMIDE");
        MODULES.put("23:5.9", "A4D_KYNURENINE");
    }

    /** The generic doc 23 keys of every turn (§7.1–7.2 are checked by the backend, not sent). */
    static final List<String> GENERIC_KEYS = List.of("23:1.1", "23:1.2", "23:1.3", "23:1.4", "23:2.3", "23:2.4", "23:2.5",
            "23:2.6", "23:2.7", "23:3.1", "23:3.2", "23:4.1", "23:4.2", "23:4.3", "23:4.4", "23:4.5",
            "23:6.2", "23:8.1", "23:8.2", "23:8.3");
    static final List<String> MODEL_FIELDS = List.of("measurement_context", "module_interpretation", "observed_patterns",
            "relational_interpretation", "neutral_observation_patterns", "uncertainty_label", "uncertainty_basis");
    static final String NO_VALUES = "alleen_toelichting_geen_waarden";
    static final String OCR = "ruwe_tekst_te_controleren";

    private static final List<String> ROLES = List.of("primary", "secondary", "context", "limitation");
    private static final Set<String> LAB_TYPES = Set.of("blood", "urine", "stool", "saliva");

    private static final int U = Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern NAME_WORD = Pattern.compile("[A-Za-zÀ-ÿ'‘’]{3,}");
    private static final Pattern NAME_SPLIT = Pattern.compile("[\\s,]+", U);
    private static final Pattern DATE = Pattern.compile("(?<!\\d)\\d{1,2}[./ -](?:\\d{1,2}|[A-Za-z]{3,9})[./ -](\\d{4})(?!\\d)", U);
    private static final Pattern ISO_YEAR = Pattern.compile("(\\d{4})-\\d\\d-\\d\\d", U);
    private static final Pattern REF_LINE = Pattern.compile("\\b(19|20)\\d{2}\\s*;\\s*\\d+|\\bdoi\\b|\\bPMID\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | U);
    private static final Pattern MEASURED = Pattern.compile("\\d+[.,]\\d+\\s*(%|mg|µg|ug|ng|pmol|nmol|mmol|mol|g/)", U);
    private static final Pattern SCHEMA_CHARACTERS = Pattern.compile("[<>\\[\\]{}]");
    private static final Pattern IES = Pattern.compile("\\bIE'?s?\\b", U);
    private static final Pattern DIGIT = Pattern.compile("\\d", U);
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)?", U);
    private static final Pattern CODE = Pattern.compile("[a-z0-9_]+");
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    /** A doc 23 module: the words that recognise it, its key, module ID and canonical analysis name. */
    record Route(List<String> words, String docKey, String analysisModuleId, String canonicalLabAnalysis) {
    }

    /** A backend classification: code, role and criterion. */
    record Classification(String code, String role, String criterion) {
    }

    /** The backend's classifications and what is not assessable. */
    record Classes(List<Classification> classifications, List<String> notAssessable) {
    }

    private Prompt2A4d() {
    }

    /** The doc 23 modules in the order they are tried. */
    static List<Route> routes(Prompt2Texts wording) {
        return MODULES.entrySet().stream().map(module -> {
            Prompt2Texts.Analysis analysis = wording.analysis(module.getKey());
            return new Route(analysis.words(), module.getKey(), module.getValue(), analysis.name());
        }).toList();
    }

    /** Doc 23 §2.1–2.2: the module from the analysis name and the file name; null when none is recognised. */
    static Route route(JsonNode lab, Prompt2Texts wording) {
        String name = (Prompt2Py.get(lab, "canonical_lab_analysis", "") + " " + Prompt2Py.get(lab, "source_file", "")).toLowerCase(Locale.ROOT);
        return routes(wording).stream().filter(r -> r.words().stream().anyMatch(w -> name.contains(w))).findFirst().orElse(null);
    }

    /** The fields the backend sets: report ID, canonical analysis, lab type, lab name, sample time frame, module ID. */
    static ObjectNode fixedFields(JsonNode lab, String fileId, Route route, Prompt2Texts wording) {
        JsonNode sample = Prompt2Py.truthy(lab.get("sample")) ? lab.get("sample") : NODES.objectNode();
        List<String> timeframe = new ArrayList<>();
        for (String[] k : List.of(new String[]{"collection_date", "afname"}, new String[]{"received_date", "ontvangst"},
                new String[]{"report_date", "rapport"})) {
            if (Prompt2Py.truthy(sample.get(k[0]))) {
                timeframe.add(k[1] + " " + Prompt2Py.str(sample.get(k[0])));
            }
        }
        JsonNode labType = lab.get("lab_type");
        ObjectNode out = NODES.objectNode();
        out.put("lab_report_id", fileId.toUpperCase(Locale.ROOT).startsWith("LAB") ? fileId : "LAB_" + fileId);
        out.put("canonical_lab_analysis", route.canonicalLabAnalysis());
        out.put("lab_type", labType != null && labType.isTextual() && LAB_TYPES.contains(labType.textValue())
                ? labType.textValue() : "other");
        out.set("lab_name", Prompt2Py.truthy(lab.get("laboratory")) ? lab.get("laboratory") : NODES.textNode(""));
        out.put("sample_timeframe", timeframe.isEmpty() ? wording.line(A4D_NO_TIMEFRAME) : String.join("; ", timeframe));
        out.put("analysis_module_id", route.analysisModuleId());
        return out;
    }

    // ---------- the source block ----------

    /**
     * Privacy: the client's name (also OCR variants, similarity at least 0.8) becomes CLIENT and every date at least
     * 16 years before the sample year (a birth date) GEBOORTEDATUM.
     */
    static String redact(String text, String clientName, int year) {
        List<String> parts = new ArrayList<>();
        for (String part : NAME_SPLIT.split(clientName == null ? "" : clientName, -1)) {
            if (part.length() > 2) {
                parts.add(part.toLowerCase(Locale.ROOT));
            }
        }
        String named = NAME_WORD.matcher(text).replaceAll(m -> {
            String word = m.group().toLowerCase(Locale.ROOT);
            return Matcher.quoteReplacement(parts.stream().anyMatch(p -> Prompt2Py.sequenceRatio(word, p) >= 0.8)
                    ? "CLIENT" : m.group());
        });
        return DATE.matcher(named).replaceAll(m -> Matcher.quoteReplacement(
                Integer.parseInt(m.group(1)) <= year - 16 ? "GEBOORTEDATUM" : m.group()));
    }

    /**
     * Raw pages without the lines that repeat on three or more pages (headers and footers; the first one stays) and
     * without literature-reference lines; values and the laboratory's own text are kept.
     */
    static List<JsonNode> cleanPages(List<JsonNode> pages) {
        Map<String, Set<Integer>> seenOn = new HashMap<>();
        for (int i = 0; i < pages.size(); i++) {
            for (String x : text(pages.get(i)).split("\n", -1)) {
                String l = Prompt2Text.pyStrip(x);
                if (!l.isEmpty()) {
                    seenOn.computeIfAbsent(l, k -> new HashSet<>()).add(i);
                }
            }
        }
        Set<String> repeated = new HashSet<>();
        seenOn.forEach((l, on) -> {
            if (on.size() >= 3) {
                repeated.add(l);
            }
        });
        Set<String> keptOnce = new HashSet<>();
        List<JsonNode> out = new ArrayList<>();
        for (JsonNode page : pages) {
            List<String> lines = new ArrayList<>();
            for (String x : text(page).split("\n", -1)) {
                String l = Prompt2Text.pyStrip(x);
                boolean drop = (repeated.contains(l) && keptOnce.contains(l))
                        || (!l.isEmpty() && REF_LINE.matcher(l).find() && !MEASURED.matcher(l).find());
                if (repeated.contains(l)) {
                    keptOnce.add(l);
                }
                if (!drop) {
                    lines.add(x);
                }
            }
            ObjectNode copy = page.isObject() ? ((ObjectNode) page).deepCopy() : NODES.objectNode();
            copy.put("text", String.join("\n", lines));
            out.add(copy);
        }
        return out;
    }

    private static String text(JsonNode page) {
        return page.has("text") ? Prompt2Py.str(page.get("text")) : "";
    }

    /** The report as the model sees it: results table, source labels and calculations, report text, raw pages. */
    static String source(JsonNode lab, Prompt2Texts wording) {
        JsonNode sd = Prompt2Py.truthy(lab.get("structured_data")) ? lab.get("structured_data") : NODES.objectNode();
        String clientName = Prompt2Py.truthy(lab.get("client_name")) ? Prompt2Py.str(lab.get("client_name")) : "";
        JsonNode sample = Prompt2Py.truthy(lab.get("sample")) ? lab.get("sample") : NODES.objectNode();
        String sampleJson = Prompt2Py.dumps(sample);
        int year = 2026;
        Matcher years = ISO_YEAR.matcher(sampleJson);
        boolean found = false;
        while (years.find()) {
            int y = Integer.parseInt(years.group(1));
            year = found ? Math.max(year, y) : y;
            found = true;
        }
        List<String> out = new ArrayList<>();
        out.add(wording.line(A4D_ANALYSIS, Prompt2Py.get(lab, "canonical_lab_analysis", "")));
        out.add(wording.line(A4D_MATERIAL, Prompt2Py.get(lab, "lab_type", ""), sampleJson));
        if (Prompt2Py.truthy(lab.get("extraction_status"))) {
            out.add(wording.line(A4D_EXTRACTION, Prompt2Py.str(lab.get("extraction_status")), Prompt2Py.get(lab, "extraction_method", "")));
        }
        List<JsonNode> results = list(sd.get("results"));
        if (!results.isEmpty()) {
            List<String> cols = new ArrayList<>();
            results.forEach(r -> r.fieldNames().forEachRemaining(k -> {
                if (!cols.contains(k)) {
                    cols.add(k);
                }
            }));
            out.addAll(List.of("", wording.line(A4D_RESULTS), String.join("\t", cols)));
            for (JsonNode r : results) {
                out.add(String.join("\t", cols.stream().map(c -> r.get(c) == null || r.get(c).isNull() ? ""
                        : Prompt2Py.str(r.get(c))).toList()));
            }
        }
        if (Prompt2Py.truthy(sd.get("source_labels"))) {
            out.addAll(List.of("", wording.line(A4D_SOURCE_LABELS)));
            sd.get("source_labels").properties().forEach(e -> out.add("- " + e.getKey() + ": " + Prompt2Py.str(e.getValue())));
        }
        if (Prompt2Py.truthy(sd.get("source_calculated"))) {
            out.addAll(List.of("", wording.line(A4D_CALCULATED)));
            sd.get("source_calculated").forEach(x -> out.add("- " + Prompt2Py.str(x)));
        }
        if (Prompt2Py.truthy(lab.get("source_report_text"))) {
            out.addAll(List.of("", wording.line(A4D_LAB_TEXT),
                    redact(Prompt2Py.str(lab.get("source_report_text")), clientName, year)));
        }
        for (JsonNode page : cleanPages(list(sd.get("raw_pages")))) {
            out.addAll(List.of("", wording.line(A4D_RAW_PAGE, Prompt2Py.str(page.get("page"))), redact(text(page), clientName, year)));
        }
        if (Prompt2Py.truthy(lab.get("conversion_notes"))) {
            out.addAll(List.of("", wording.line(A4D_CONVERSION_NOTES)));
            lab.get("conversion_notes").forEach(x -> out.add("- " + Prompt2Py.str(x)));
        }
        return String.join("\n", out);
    }

    /** The turn prompt of one report, with the contract note in place of the contract (the API enforces the contract). */
    static String prompt(String doc23, JsonNode lab, String fileId, Prompt2Texts wording) {
        Route route = route(lab, wording);
        List<String> parts = new ArrayList<>(List.of(wording.line(A4D_HEAD_GENERIC)));
        for (String k : GENERIC_KEYS) {
            parts.addAll(List.of("", "KEY: " + k, key(doc23, k, wording)));
        }
        parts.addAll(List.of("", wording.line(A4D_HEAD_MODULE),
                "KEY: " + route.docKey(), key(doc23, route.docKey(), wording)));
        String classes = classesBlock(lab, wording);
        if (classes != null) {
            parts.addAll(List.of("", wording.line(A4D_HEAD_CLASSES), classes));
        }
        parts.addAll(List.of("", wording.line(A4D_HEAD_FIXED),
                Prompt2Py.dumps(fixedFields(lab, fileId, route, wording)),
                "", wording.line(A4D_HEAD_SOURCE), source(lab, wording),
                "", wording.line(ANSWER_CONTRACT), wording.line(CONTRACT_NOTE)));
        return String.join("\n", parts);
    }

    /** p2_a4d's doc_key: a missing key gives a note in its place. */
    static String key(String doc23, String key, Prompt2Texts wording) {
        String text = Prompt2Text.docKey(doc23, key);
        return text != null ? text : wording.line(A4D_KEY_NOT_FOUND, key);
    }

    // ---------- fixed module rules (backend) ----------

    /** The value of the first result whose test name has all the words; null when not determined. */
    private static Double value(JsonNode lab, String... words) {
        for (JsonNode r : list(lab.path("structured_data").get("results"))) {
            String test = Prompt2Py.get(r, "test", "").toLowerCase(Locale.ROOT);
            if (List.of(words).stream().allMatch(w -> test.contains(w))) {
                return r.path("value").isNumber() ? r.get("value").doubleValue() : null;
            }
        }
        return null;
    }

    /** f"{x:g}" with a decimal comma. */
    private static String nl(double x) {
        return Prompt2Py.formatG(x).replace(".", ",");
    }

    private static String nlOrNone(Double x) {
        return x == null ? "None" : nl(x);
    }

    /** Doc 23 §5.8.3–5.8.4 (iodine / bromide), applied exactly. */
    static Classes iodineRules(JsonNode lab, Prompt2Texts wording) {
        Double spot = value(lab, "iodide", "spot");
        Double pct = value(lab, "iodide", "loading");
        Double brSpot = value(lab, "bromide", "spot");
        Double br24 = value(lab, "bromide", "24");
        Double flSpot = value(lab, "fluoride", "spot");
        Double fl24 = value(lab, "fluoride", "24");
        Double clSpot = value(lab, "chloride", "spot");
        Double cl24 = value(lab, "chloride", "24");
        List<Classification> c = new ArrayList<>();
        List<String> na = new ArrayList<>();
        if (pct == null) {
            c.add(new Classification("iodine_loading_not_assessable", "primary", wording.line(A4D_LOADING_MISSING)));
        } else if (pct < 90) {
            c.add(new Classification("iodine_loading_low_body_pool_primary", "primary",
                    wording.line(A4D_LOADING_LOW, nl(pct))));
        } else {
            c.add(new Classification("iodine_loading_sufficient_excretion", "primary",
                    wording.line(A4D_LOADING_SUFFICIENT, nl(pct))));
        }
        if (spot != null) {
            String code = spot < 0.15 ? "iodine_spot_deficient" : spot <= 0.30 ? "iodine_spot_low_or_suboptimal"
                    : spot <= 0.45 ? "iodine_spot_within_reference_context" : "iodine_spot_supplementation_signal";
            String range = Map.of("iodine_spot_deficient", wording.line(A4D_SPOT_DEFICIENT),
                    "iodine_spot_low_or_suboptimal", "0,15–0,30",
                    "iodine_spot_within_reference_context", "0,30–0,45",
                    "iodine_spot_supplementation_signal", wording.line(A4D_SPOT_HIGH)).get(code);
            c.add(new Classification(code, code.equals("iodine_spot_within_reference_context") ? "context" : "secondary",
                    wording.line(A4D_SPOT, nl(spot), range)));
        }
        if (pct != null && pct >= 90 && spot != null) {
            if (spot < 0.30) {
                c.set(0, new Classification("iodine_spot_loading_relation_shift", "primary", wording.line(A4D_RELATION_SHIFT, nl(pct), nl(spot))));
                c.add(new Classification("iodine_loading_sufficient_excretion", "secondary",
                        wording.line(A4D_LOADING_SUFFICIENT, nl(pct))));
            } else {
                c.add(new Classification("iodine_spot_loading_relation_coherent", "context", wording.line(A4D_RELATION_COHERENT, nl(pct), nl(spot))));
            }
        }
        if (pct == null || spot == null) {
            na.add(wording.line(A4D_RELATION_NOT_ASSESSABLE));
        }
        for (Object[] h : List.of(new Object[]{"bromide", brSpot, br24, 5.0, 5.0, "bromide_competition"},
                new Object[]{"fluoride", flSpot, fl24, 1.0, 1.3, "fluoride_competition"})) {
            String el = (String) h[0];
            Double s = (Double) h[1];
            Double d = (Double) h[2];
            double limS = (Double) h[3];
            double limH = (Double) h[4];
            String comp = (String) h[5];
            if (s == null && d == null) {
                na.add(wording.line(A4D_HALOGEN_NOT_ASSESSABLE, el, el));
            } else if ((s != null && s >= limS) || (d != null && d >= limH)) {
                c.add(new Classification(comp + "_relevant", "secondary",
                        wording.line(A4D_HALOGEN_RELEVANT, el, nlOrNone(s), nlOrNone(d))));
            } else if (s != null && d != null) {
                c.add(new Classification(comp + "_not_prominent", "context",
                        wording.line(A4D_HALOGEN_NOT_PROMINENT, el, nl(s), nl(limS), nl(d), nl(limH))));
            } else {
                na.add(wording.line(A4D_HALOGEN_ONE_VALUE, comp, el));
            }
        }
        if (clSpot == null && cl24 == null) {
            na.add(wording.line(A4D_CHLORIDE_NOT_ASSESSABLE));
        }
        for (Object[] h : List.of(new Object[]{clSpot, 0.888, 1.42, "spot", "mg/L"}, new Object[]{cl24, 3.9, 8.9, "24-uurs", "mg"})) {
            Double v = (Double) h[0];
            if (v == null) {
                continue;
            }
            double lo = (Double) h[1];
            double hi = (Double) h[2];
            String code = v < lo ? "chloride_low_intake_context" : v > hi ? "chloride_high_excretion_context"
                    : "chloride_within_reference_context";
            String position = v < lo ? "onder" : v > hi ? "boven" : "binnen";
            c.add(new Classification(code, code.equals("chloride_within_reference_context") ? "context" : "secondary",
                    wording.line(A4D_CHLORIDE, h[3], nl(v), h[4], position, nl(lo), nl(hi), h[4])));
        }
        List<String> have = new ArrayList<>();
        if (brSpot != null || br24 != null) {
            have.add("bromide");
        }
        if (flSpot != null || fl24 != null) {
            have.add("fluoride");
        }
        if (clSpot != null || cl24 != null) {
            have.add("chloride");
        }
        String panel = have.size() == 3 ? "halogen_panel_complete"
                : have.equals(List.of("bromide")) ? "halogen_panel_partial_bromide_only"
                : have.contains("bromide") && have.size() == 2 ? "halogen_panel_partial"
                : have.isEmpty() ? "halogen_panel_not_assessable" : "halogen_panel_partial";
        if (!panel.equals("halogen_panel_complete")) {
            c.add(new Classification(panel, "limitation", wording.line(A4D_PANEL, (have.isEmpty() ? "geen" : String.join(", ", have)))));
        }
        return new Classes(c, na);
    }

    /** The fixed classifications of the report's module (only the iodine module has them); null otherwise. */
    static Classes backendClasses(JsonNode lab, Prompt2Texts wording) {
        Route route = route(lab, wording);
        return route != null && route.docKey().equals("23:5.8") ? iodineRules(lab, wording) : null;
    }

    static String classesBlock(JsonNode lab, Prompt2Texts wording) {
        Classes classes = backendClasses(lab, wording);
        if (classes == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        classes.classifications().forEach(c -> out.add("- " + c.code() + " (" + c.role() + "): " + c.criterion()));
        out.add(wording.line(A4D_NOT_ASSESSABLE));
        classes.notAssessable().forEach(x -> out.add("- " + x));
        return String.join("\n", out);
    }

    // ---------- checks ----------

    /** Jan's {@code validate_a4d} for one report; {@code moduleText} is the doc 23 module of the report. */
    static Prompt2Turns.Check check(JsonNode a, JsonNode lab, String moduleText, Prompt2Texts wording) {
        List<String> p = new ArrayList<>();
        List<String> w = new ArrayList<>();
        List<String> missing = MODEL_FIELDS.stream().filter(k -> !a.has(k)).toList();
        List<String> extra = new ArrayList<>();
        a.fieldNames().forEachRemaining(k -> {
            if (!MODEL_FIELDS.contains(k)) {
                extra.add(k);
            }
        });
        if (!missing.isEmpty()) {
            p.add(wording.line(FIELDS_MISSING, Prompt2Py.repr(missing)));
        }
        if (!extra.isEmpty()) {
            p.add(wording.line(A4D_FIELDS_EXTRA, Prompt2Py.repr(extra)));
        }
        JsonNode mi = Prompt2Py.truthy(a.get("module_interpretation")) ? a.get("module_interpretation") : NODES.objectNode();
        List<JsonNode> sc = new ArrayList<>();
        JsonNode scNode = mi.get("status_classifications");
        JsonNode notAssessable = mi.get("not_assessable");
        if (scNode == null || !scNode.isArray() || notAssessable == null || !notAssessable.isArray()) {
            p.add(wording.line(A4D_INTERPRETATION_LISTS));
        } else {
            scNode.forEach(c -> sc.add(c));
        }
        for (JsonNode c : sc) {
            if (!Prompt2Py.textIn(c.get("role"), ROLES)) {
                p.add(wording.line(A4D_ROLE, Prompt2Py.str(c.get("label"))));
            }
            if (!Prompt2Py.truthy(c.get("criteria_met"))) {
                p.add(wording.line(A4D_NO_CRITERIA, Prompt2Py.str(c.get("label"))));
            }
        }
        if (sc.stream().filter(c -> Prompt2Py.textIn(c.get("role"), List.of("primary"))).count() > 1) {
            p.add(wording.line(A4D_ONE_PRIMARY));
        }
        if (!Prompt2Py.textIn(a.get("uncertainty_label"), Prompt2A4a.UNCERTAINTY)) {
            p.add(wording.line(UNCERTAINTY_LABEL));
        }
        if (!Prompt2Py.truthy(a.get("uncertainty_basis"))) {
            p.add(wording.line(A4D_NO_UNCERTAINTY_BASIS));
        }
        for (String k : List.of("observed_patterns", "neutral_observation_patterns", "uncertainty_basis")) {
            if (a.has(k) && !a.get(k).isArray()) {
                p.add(wording.line(NOT_A_LIST, k));
            }
        }
        List<String> texts = new ArrayList<>();
        MODEL_FIELDS.forEach(k -> strings(a.get(k), texts));
        if (texts.stream().anyMatch(t -> SCHEMA_CHARACTERS.matcher(t).find())) {
            p.add(wording.line(FORBIDDEN_CHARACTERS));
        }
        if (texts.stream().anyMatch(t -> t.codePointCount(0, t.length()) > 1500)) {
            p.add(wording.line(A4D_TEXT_TOO_LONG));
        }
        String low = String.join(" ", texts).toLowerCase(Locale.ROOT);
        TreeSet<String> bad = new TreeSet<>();
        for (String word : wording.words(A4D_FORBIDDEN)) {
            if (Pattern.compile("(?<![a-zà-ÿ])" + Pattern.quote(word) + "(?![a-zà-ÿ])", U).matcher(low).find()) {
                bad.add(word);
            }
        }
        if (!bad.isEmpty()) {
            p.add(wording.line(A4D_FORBIDDEN_LANGUAGE, Prompt2Py.repr(bad)));
        }
        if (IES.matcher(String.join(" ", texts)).find()) {
            p.add(wording.line(A4D_NAMES_IES));
        }
        for (String word : wording.words(A4D_CAUTION)) {
            if (low.contains(word)) {
                w.add(wording.line(A4D_CAUTION_FOUND, word));
            }
        }
        String src = Prompt2Py.dumps(lab);
        if (low.contains("homa") && !src.toLowerCase(Locale.ROOT).contains("homa")) {
            p.add(wording.line(A4D_HOMA));
        }
        List<String> neutral = new ArrayList<>();
        if (Prompt2Py.truthy(a.get("neutral_observation_patterns"))) {
            a.get("neutral_observation_patterns").forEach(x -> neutral.add(Prompt2Py.str(x)));
        }
        if (DIGIT.matcher(String.join(" ", neutral)).find()) {
            w.add(wording.line(A4D_NUMBERS_IN_PATTERNS));
        }
        Set<String> sourceNumbers = numbers(src);
        sourceNumbers.addAll(numbers(moduleText));
        Set<String> cited = new HashSet<>();
        for (JsonNode c : sc) {
            for (String k : List.of("criteria_met", "criteria_not_met")) {
                list(c.get(k)).forEach(t -> cited.addAll(numbers(Prompt2Py.str(t))));
            }
        }
        TreeSet<String> unknown = new TreeSet<>();
        cited.stream().filter(n -> !sourceNumbers.contains(n) && n.length() > 1 && !DIGIT.matcher(n).matches())
                .forEach(n -> unknown.add(n));
        if (!unknown.isEmpty()) {
            w.add(wording.line(A4D_UNKNOWN_NUMBERS, Prompt2Py.repr(unknown)));
        }
        Classes classes = backendClasses(lab, wording);
        if (classes != null) {
            String labels = String.join(" ", sc.stream().map(c -> label(c)).toList());
            for (Classification c : classes.classifications()) {
                if (!labels.contains(c.code())) {
                    p.add(wording.line(A4D_CLASS_MISSING, c.code(), c.role()));
                } else if (sc.stream().noneMatch(x -> label(x).contains(c.code()) && Prompt2Py.textIn(x.get("role"), List.of(c.role())))) {
                    p.add(wording.line(A4D_CLASS_ROLE, c.code(), c.role()));
                }
            }
            Set<String> known = new HashSet<>();
            classes.classifications().forEach(c -> known.add(c.code()));
            for (JsonNode x : sc) {
                String code = Prompt2Text.strip(Prompt2Text.pyFirstWord(label(x)), ":;,");
                if (CODE.matcher(code).matches() && !known.contains(code)) {
                    p.add(wording.line(A4D_CLASS_UNKNOWN, code));
                }
            }
        }
        JsonNode status = lab.get("extraction_status");
        boolean noValues = status != null && status.isTextual() && status.textValue().equals(NO_VALUES);
        boolean ocr = status != null && status.isTextual() && status.textValue().equals(OCR);
        if (noValues) {
            if (!Prompt2Py.textIn(a.get("uncertainty_label"), List.of("Hoog"))) {
                p.add(wording.line(A4D_NO_VALUES_UNCERTAINTY));
            }
            if (!Prompt2Py.truthy(mi.get("not_assessable"))) {
                p.add(wording.line(A4D_NO_VALUES_NOT_ASSESSABLE));
            }
        }
        if (ocr && Prompt2Py.textIn(a.get("uncertainty_label"), List.of("Laag"))) {
            p.add(wording.line(A4D_OCR_UNCERTAINTY));
        }
        if (sc.isEmpty() && !Prompt2Py.truthy(mi.get("not_assessable"))) {
            p.add(wording.line(A4D_EMPTY_OUTCOME));
        }
        return new Prompt2Turns.Check(p, w);
    }

    /** The numbers of a text: decimal comma as point, trailing zeros and point removed (Jan's _numbers, "100" → "1"). */
    static Set<String> numbers(String text) {
        Set<String> out = new HashSet<>();
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            String n = m.group().replace(",", ".");
            out.add(Prompt2Text.rstrip(Prompt2Text.rstrip(n, "0"), "."));
        }
        return out;
    }

    /** Every text in a value, depth first (dict values and list items in order). */
    private static void strings(JsonNode node, List<String> out) {
        if (node == null) {
            return;
        }
        if (node.isTextual()) {
            out.add(node.textValue());
        } else if (node.isContainerNode()) {
            node.forEach(child -> strings(child, out));
        }
    }

    private static String label(JsonNode c) {
        return c.has("label") ? Prompt2Py.str(c.get("label")) : "";
    }

    /** The items of a list ({@code x or []}); nothing for another value. */
    private static List<JsonNode> list(JsonNode node) {
        List<JsonNode> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(x -> out.add(x));
        }
        return out;
    }

    // ---------- the module run ----------

    /** A laboratory report of the client: its client file ID (LAB_IR_combi …) and document. */
    record Report(String fileId, JsonNode lab) {
    }

    /**
     * Runs A4d on the client's laboratory reports in their order (Jan's {@code setup_a4d} and the multi-turn branch of
     * {@code p2_run_modules.main}): one turn per report with a doc 23 module (others are skipped), each with its
     * {@code .answer.json}, then A4d.json with a report per turn. The module is locked only when every turn is (and
     * not when no report had a module). Without reports the module is not present.
     */
    static Prompt2Turns.ModuleRun run(List<Report> reports, Prompt2Release release, Prompt2Turns turns) {
        Map<String, String> files = new LinkedHashMap<>();
        if (reports.isEmpty()) {
            ObjectNode out = Prompt2Turns.notPresent("A4d");
            files.put("A4d.json", Prompt2Py.dumpsIndent1(out));
            return new Prompt2Turns.ModuleRun(out, out.path("module_lock_status").asText(), files);
        }
        String doc23 = release.documents().get("23");
        Prompt2Texts wording = release.texts();
        String sm = release.parts().get("A4d");
        JsonNode schema = Prompt2Turns.strictSchema(release.answerContracts().get("A4d"));
        ArrayNode labReports = NODES.arrayNode();
        boolean locked = true;
        int turnsRun = 0;
        for (Report report : reports) {
            Route route = route(report.lab(), wording);
            if (route == null) {
                continue;  // no doc 23 module recognised: skipped, as in Jan's runner
            }
            String label = "A4d_" + report.fileId();
            List<String> keys = new ArrayList<>(GENERIC_KEYS);
            keys.add(route.docKey());
            keys.stream().filter(k -> Prompt2Text.docKey(doc23, k) == null).forEach(k -> turns.missing(k));
            String moduleText = key(doc23, route.docKey(), wording);
            Prompt2Turns.Result result = turns.run(new Prompt2Turns.Turn(label, sm,
                    prompt(doc23, report.lab(), report.fileId(), wording), schema,
                    answer -> check(answer, report.lab(), moduleText, wording), null, null), files);
            JsonNode answer = Prompt2Py.truthy(result.answer()) ? result.answer() : NODES.objectNode();
            files.put(label + ".answer.json", Prompt2Py.dumps(answer));
            locked &= Prompt2Turns.LOCKED.equals(result.lock());
            turnsRun++;
            ObjectNode item = fixedFields(report.lab(), report.fileId(), route, wording);
            MODEL_FIELDS.forEach(k -> item.set(k, answer.has(k) ? answer.get(k).deepCopy() : NODES.nullNode()));
            labReports.add(item);
        }
        String lock = locked && turnsRun > 0 ? Prompt2Turns.LOCKED : Prompt2Turns.NOT_LOCKED;
        ObjectNode out = NODES.objectNode();
        out.put("module_id", MODULE_ID);
        out.put("status", "present");
        out.put("module_lock_status", lock);
        out.putObject("sections").set("lab_reports", labReports);
        files.put("A4d.json", Prompt2Py.dumpsIndent1(out));
        return new Prompt2Turns.ModuleRun(out, lock, files);
    }
}
