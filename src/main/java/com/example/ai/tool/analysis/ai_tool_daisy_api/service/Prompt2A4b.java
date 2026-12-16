package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2HmaAnchors.Anchor;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2HmaAnchors.LayerDirection;
import com.fasterxml.jackson.databind.JsonNode;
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
 * Module A4b (hair mineral analysis), Jan's {@code p2_a4b.py} (prototype v0.5) and its setup in
 * {@code p2_run_modules.py}, so the same HMA file gives the same prompt, checks and module output:
 * <ul>
 *   <li>{@link #positions}: each element against the report band and the report ratios (doc 14 Bijlage B);</li>
 *   <li>{@link #backendEap}: the direction anchors per layer, the EAP direction and the buffer (Bijlage C);</li>
 *   <li>{@link #prompt}: the doc 14 keys, the HMA date and hair type, the positions and anchors;</li>
 *   <li>{@link #check}: Jan's checks; the backend sets {@code followup_flag} (§3.9);</li>
 *   <li>{@link #finish}: the fixed toxic-elements text of Bijlage A appended to lab_report_context.</li>
 * </ul>
 */
final class Prompt2A4b {

    static final String MODULE_ID = "A4b_HMA";
    /** The doc 14 keys of the prompt; 14:BIJLAGE_A is added by the backend (finish). */
    static final List<String> KEYS = List.of("14:2.2", "14:2.3", "14:2.4", "14:2.5", "14:2.6", "14:2.7", "14:2.8",
            "14:3.2", "14:3.3", "14:3.4", "14:3.5", "14:3.7", "14:3.8", "14:3.9", "14:3.11",
            "14:4.1", "14:4.2", "14:4.2A", "14:4.3", "14:4.4", "14:4.5",
            "14:5.2", "14:5.4", "14:5.6", "14:6.3", "14:6.4", "14:6.6");
    static final List<String> SECTIONS = List.of("epistemic_positioning", "lab_report_context", "overall_pattern",
            "eap_profile_narrative", "eap_index_client_explanation", "pattern_minerals_ratios", "hma_adaptation_context",
            "followup_exploration", "summary", "closing");
    private static final Set<String> TOXIC = Set.of("Pb", "Hg", "Cd", "As", "Al");
    private static final Set<String> MICRO = Set.of("Fe", "Cu", "Mn", "Zn", "Cr", "Se");
    private static final List<String> CLUSTER_TYPES = List.of("macro_mineral_pattern", "micro_mineral_pattern",
            "ratio_pattern", "buffer_pattern", "background_load_pattern");
    private static final List<String> DIRECTIONS = List.of("OVERDRIVE", "GEREMD", "LABIEL", "no_direction");
    private static final Map<String, List<String>> ENUMS = new LinkedHashMap<>();
    private static final Map<String, String> CLUSTER_LAYERS = Map.of("macro_mineral_pattern", "macro",
            "ratio_pattern", "ratio", "micro_mineral_pattern", "micro");

    static {
        ENUMS.put("eap_profile", List.of("", "OVERDRIVE", "GEREMD", "LABIEL"));
        ENUMS.put("direction", List.of("", "OVERDRIVE", "GEREMD", "LABIEL"));
        ENUMS.put("buffer", List.of("", "A", "B", "C"));
        ENUMS.put("eap_validation_status", List.of("valid_eap_assigned", "valid_no_eap", "invalid"));
    }

    private static final int U = Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern SYMBOL = Pattern.compile("[A-Z][a-z]?");
    private static final Pattern RATIO = Pattern.compile("[A-Z][a-z]?/[A-Z][a-z]?");
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    /** An element's position: the values as in the file, the band, ideal and percentage when doc 14 has a band. */
    record Position(String symbol, JsonNode element, JsonNode group, JsonNode value, String band, Double ideal,
                    String position, Long pctOfIdeal) {
    }

    /** A report ratio: measured (2 decimals) and percentage of ideal, or niet_berekenbaar. */
    record RatioRow(String ratio, double ideal, Double measured, Long pctOfIdeal, String status) {
    }

    record Positions(List<Position> elements, List<RatioRow> ratios) {

        /** The elements below the report band. */
        Set<String> belowBand() {
            Set<String> low = new HashSet<>();
            elements.stream().filter(p -> p.position().equals("onder_band")).forEach(p -> low.add(p.symbol()));
            return low;
        }
    }

    /** The backend's anchors, layer directions, EAP direction ("" for none) and buffer status. */
    record Eap(List<Anchor> anchors, Map<String, LayerDirection> layers, String eap, String buffer) {
    }

    private Prompt2A4b() {
    }

    // ---------- fixed rules ----------

    /** Doc 14 Bijlage B: symbol → (low, high, ideal) and ratio → ideal. */
    static Map<String, double[]> referenceElements(String bijlageB, Map<String, Double> ratios) {
        Map<String, double[]> elements = new LinkedHashMap<>();
        for (String line : Prompt2Py.splitLines(bijlageB)) {
            List<String> c = new ArrayList<>();
            for (String cell : Prompt2Text.strip(Prompt2Text.pyStrip(line), "|").split("\\|", -1)) {
                c.add(Prompt2Text.pyStrip(cell));
            }
            if (c.size() == 5 && SYMBOL.matcher(c.get(1)).matches()) {
                elements.put(c.get(1), new double[]{number(c.get(2)), number(c.get(3)), number(c.get(4))});
            } else if (c.size() == 2 && RATIO.matcher(c.get(0)).matches()) {
                ratios.put(c.get(0), number(c.get(1)));
            }
        }
        if (elements.isEmpty() || ratios.isEmpty()) {
            throw new IllegalStateException("doc 14 Bijlage B could not be read");
        }
        return elements;
    }

    private static double number(String text) {
        return Double.parseDouble(text.replace(",", "."));
    }

    /** symbol → value in mg% (null when not measured); a later element with the same symbol wins. */
    static Map<String, Double> values(JsonNode hma) {
        Map<String, Double> values = new LinkedHashMap<>();
        hma.path("structured_data").path("elements").forEach(e -> values.put(e.path("symbol").asText(),
                e.path("value").isNumber() ? e.path("value").doubleValue() : null));
        return values;
    }

    /** The position of each element relative to the report band, and the report ratios (doc 14 Bijlage B). */
    static Positions positions(JsonNode hma, String doc14) {
        Map<String, Double> ratios = new LinkedHashMap<>();
        Map<String, double[]> bands = referenceElements(key(doc14, "14:BIJLAGE_B"), ratios);
        Map<String, Double> values = values(hma);
        List<Position> rows = new ArrayList<>();
        for (JsonNode e : hma.path("structured_data").path("elements")) {
            String symbol = e.path("symbol").asText();
            JsonNode value = e.has("value") ? e.get("value") : NODES.nullNode();
            if (bands.containsKey(symbol) && value.isNumber()) {
                double v = value.doubleValue();
                double[] band = bands.get(symbol);
                String position = v < band[0] ? "onder_band" : v > band[1] ? "boven_band" : "binnen_band";
                rows.add(new Position(symbol, e.get("element"), e.get("group"), value,
                        Prompt2Py.formatG(band[0]) + "–" + Prompt2Py.formatG(band[1]), band[2], position,
                        (long) Math.rint(v / band[2] * 100)));
            } else {
                rows.add(new Position(symbol, e.get("element"), e.get("group"), value, "", null,
                        value.isNull() ? "ontbreekt" : "geen_band", null));
            }
        }
        List<RatioRow> ratioRows = new ArrayList<>();
        ratios.forEach((ratio, ideal) -> {
            String[] ab = ratio.split("/");
            Double a = values.get(ab[0]);
            Double b = values.get(ab[1]);
            if (a == null || b == null || b == 0) {
                ratioRows.add(new RatioRow(ratio, ideal, null, null, "niet_berekenbaar"));
            } else {
                double m = a / b;
                ratioRows.add(new RatioRow(ratio, ideal, Prompt2Py.round(m, 2), (long) Math.rint(m / ideal * 100), "berekend"));
            }
        });
        return new Positions(rows, ratioRows);
    }

    /** The positions as Jan's hma_positions.tsv (without the final newline). */
    static String positionsTsv(Positions positions) {
        List<String> out = new ArrayList<>();
        out.add("symbol\telement\tgroup\tvalue_mg%\tband\tideal\tposition\tpct_of_ideal");
        for (Position r : positions.elements()) {
            out.add(r.symbol() + "\t" + Prompt2Py.str(r.element()) + "\t" + Prompt2Py.str(r.group()) + "\t" + Prompt2Py.str(r.value()) + "\t"
                    + r.band() + "\t" + (r.ideal() == null ? "" : Prompt2Py.floatRepr(r.ideal())) + "\t" + r.position() + "\t"
                    + (r.pctOfIdeal() == null ? "" : r.pctOfIdeal()));
        }
        out.add("");
        out.add("ratio\tideal\tmeasured\tpct_of_ideal\tstatus");
        for (RatioRow r : positions.ratios()) {
            out.add(r.ratio() + "\t" + Prompt2Py.floatRepr(r.ideal()) + "\t"
                    + (r.measured() == null ? "" : Prompt2Py.floatRepr(r.measured())) + "\t"
                    + (r.pctOfIdeal() == null ? "" : r.pctOfIdeal()) + "\t" + r.status());
        }
        return String.join("\n", out);
    }

    /** Bijlage C + §3.11.2: layer directions, EAP direction (at least 2 layers agree, none equal or stronger against), buffer. */
    static Eap backendEap(JsonNode hma, Positions positions, Prompt2Texts wording) {
        List<Anchor> anchors = Prompt2HmaAnchors.anchors(values(hma), wording);
        Map<String, LayerDirection> layers = Prompt2HmaAnchors.layerDirections(anchors, wording);
        List<String> ds = layers.values().stream().map(l -> l.direction())
                .filter(d -> !d.equals(Prompt2HmaAnchors.NO_DIRECTION)).toList();
        Prompt2HmaAnchors.Lead lead = Prompt2HmaAnchors.lead(ds);
        return new Eap(anchors, layers, lead.decides() ? lead.directions().get(0) : "",
                Prompt2HmaAnchors.bufferStatus(positions.belowBand()));
    }

    /** The anchors as Jan's hma_ankers_controle.tsv (pattern names included; never sent to the model). */
    static String anchorsTsv(Eap eap) {
        StringBuilder out = new StringBuilder("id\tlaag\trichting\tmarkers\tomschrijving\tbron\n");
        eap.anchors().forEach(a -> out.append(a.id()).append('\t').append(a.layer()).append('\t').append(a.direction())
                .append('\t').append(String.join(", ", a.markers())).append('\t').append(a.description()).append('\t')
                .append(a.source()).append('\n'));
        eap.layers().forEach((layer, d) -> out.append("LAAG\t").append(layer).append('\t').append(d.direction())
                .append("\t\t").append(d.reason()).append("\t\n"));
        out.append("EAP\t\t").append(eap.eap().isEmpty() ? "geen" : eap.eap()).append("\t\tbuffer ").append(eap.buffer())
                .append("\t\n");
        return out.toString();
    }

    /** The anchors as the model sees them: neutral descriptions per layer, the layer directions, buffer and tempo. */
    static String anchorsBlock(JsonNode hma, Positions positions, Prompt2Texts wording) {
        Map<String, Double> values = values(hma);
        List<Anchor> anchors = Prompt2HmaAnchors.anchors(values, wording);
        Map<String, LayerDirection> layers = Prompt2HmaAnchors.layerDirections(anchors, wording);
        String degree = Prompt2HmaAnchors.tempo(values).degree();
        List<String> out = new ArrayList<>();
        for (String[] layer : List.of(new String[]{"macro", "macro_mineral_pattern"}, new String[]{"ratio", "ratio_pattern"},
                new String[]{"micro", "micro_mineral_pattern"},
                new String[]{"combined", wording.line(A4B_LAYER_COMBINED)})) {
            out.add(layer[1] + ":");
            List<String> lines = anchors.stream().filter(a -> a.layer().equals(layer[0]))
                    .map(a -> wording.line(A4B_ANCHOR, a.direction(), a.description(), String.join(", ", a.markers())))
                    .toList();
            out.addAll(lines.isEmpty() ? List.of(wording.line(A4B_NO_ANCHOR)) : lines);
            if (layers.containsKey(layer[0])) {
                LayerDirection d = layers.get(layer[0]);
                out.add(wording.line(A4B_LAYER_DIRECTION, d.direction(), d.reason()));
            }
        }
        out.add(wording.line(A4B_BUFFER, positions.elements().isEmpty() ? "-" : Prompt2HmaAnchors.bufferStatus(positions.belowBand())));
        if (degree != null) {
            out.add(wording.line(A4B_TEMPO, degree));
        }
        return String.join("\n", out);
    }

    /** The A4b turn prompt, with the contract note in place of the contract (the API enforces the contract). */
    static String prompt(String doc14, JsonNode hma, Positions positions, Prompt2Texts wording) {
        List<String> parts = new ArrayList<>(List.of(wording.line(A4B_HEAD_SM), wording.line(A4B_SEE_INSTRUCTIONS), "",
                wording.line(A4B_HEAD_KEYS)));
        for (String k : KEYS) {
            parts.addAll(List.of("", "KEY: " + k, key(doc14, k)));
        }
        ObjectNode source = NODES.objectNode();
        source.set("analysis_date", hma.has("analysis_date") ? hma.get("analysis_date") : NODES.nullNode());
        source.set("hair_type", hma.has("hair_type") ? hma.get("hair_type") : NODES.nullNode());
        parts.addAll(List.of("", wording.line(A4B_HEAD_SOURCE), Prompt2Py.dumps(source),
                "", wording.line(A4B_HEAD_POSITIONS),
                positionsTsv(positions),
                "", wording.line(A4B_HEAD_ANCHORS),
                anchorsBlock(hma, positions, wording),
                "", wording.line(A4B_ANSWER_CONTRACT), wording.line(CONTRACT_NOTE)));
        return String.join("\n", parts);
    }

    /** A doc 14 key as p2_a4b reads it; a missing key stops the module, as in Jan's code. */
    private static String key(String doc14, String key) {
        String text = Prompt2Text.docKeyAnywhere(doc14, key);
        if (text == null) {
            throw new IllegalStateException("KEY " + key + " not found");
        }
        return text;
    }

    /** Doc 14 Bijlage A without its heading: the fixed text for toxic elements (§6.3). */
    static String fixedToxicText(String doc14) {
        List<String> paragraphs = new ArrayList<>();
        for (String p : key(doc14, "14:BIJLAGE_A").split("\n\n", -1)) {
            if (!Prompt2Text.pyStrip(p).isEmpty() && !Prompt2Text.pyStrip(p).startsWith("#")) {
                paragraphs.add(Prompt2Text.pyStrip(p));
            }
        }
        return String.join("\n\n", paragraphs);
    }

    /** Fixed rule (14:6.3, Bijlage A): the backend appends the fixed toxic-elements text to lab_report_context. */
    static List<String> finish(JsonNode a, String doc14) {
        ObjectNode sec = objectOrNew(a.get("sections"));
        String block = fixedToxicText(doc14);
        String context = sec.has("lab_report_context") ? Prompt2Py.str(sec.get("lab_report_context")) : "";
        if (!context.contains(block)) {
            sec.put("lab_report_context", Prompt2Text.pyStrip(Prompt2Text.pyRstrip(context) + "\n\n" + block));
        }
        return List.of();
    }

    // ---------- checks ----------

    /** Jan's {@code validate_a4b} with the HMA: problems block the lock; the backend sets followup_flag. */
    static Prompt2Turns.Check check(JsonNode a, Positions positions, JsonNode hma, Prompt2Texts wording) {
        List<String> p = new ArrayList<>();
        List<String> w = new ArrayList<>();
        ObjectNode sc = objectOrNew(a.get("summary_components"));
        ObjectNode sec = objectOrNew(a.get("sections"));
        TreeSet<String> got = new TreeSet<>();
        sec.fieldNames().forEachRemaining(k -> got.add(k));
        if (!got.equals(new TreeSet<>(SECTIONS))) {
            TreeSet<String> missing = new TreeSet<>(SECTIONS);
            missing.removeAll(got);
            TreeSet<String> extra = new TreeSet<>(got);
            SECTIONS.forEach(k -> extra.remove(k));
            p.add(wording.line(A4B_SECTIONS_DIFFER, Prompt2Py.repr(missing), Prompt2Py.repr(extra)));
        }
        ENUMS.forEach((k, allowed) -> {
            JsonNode v = sc.get(k);
            boolean absent = v == null || v.isNull();
            boolean ok = Prompt2Py.truthy(v) ? Prompt2Py.textIn(v, allowed) : allowed.contains("");
            if (!ok && !(k.equals("eap_validation_status") && absent)) {
                p.add(wording.line(A4B_VALUE, k, Prompt2Py.repr(v)));
            }
        });
        if (!Prompt2Py.textIn(a.get("uncertainty_label"), Prompt2A4a.UNCERTAINTY)) {
            p.add(wording.line(UNCERTAINTY_LABEL));
        }
        List<JsonNode> basis = new ArrayList<>();
        JsonNode basisNode = sc.get("eap_decision_basis");
        if (basisNode != null && basisNode.isArray()) {
            basisNode.forEach(c -> basis.add(c));
        }
        for (JsonNode c : basis) {
            if (!Prompt2Py.textIn(c.get("cluster_type"), CLUSTER_TYPES)) {
                p.add(wording.line(A4B_CLUSTER_TYPE, Prompt2Py.repr(c.get("cluster_type"))));
            }
            if (!Prompt2Py.textIn(c.get("direction_supported"), DIRECTIONS)) {
                p.add(wording.line(A4B_DIRECTION_SUPPORTED, Prompt2Py.repr(c.get("direction_supported"))));
            }
        }
        Set<String> present = new HashSet<>();
        positions.elements().stream().filter(r -> !r.value().isNull()).forEach(r -> present.add(r.symbol()));
        List<String> types = basis.stream().map(c -> c.get("cluster_type") == null ? null : c.get("cluster_type").asText(null)).toList();
        List<String> need = new ArrayList<>(List.of("macro_mineral_pattern", "ratio_pattern", "buffer_pattern"));
        if (present.stream().anyMatch(s -> MICRO.contains(s))) {
            need.add("micro_mineral_pattern");
        }
        if (present.stream().anyMatch(s -> TOXIC.contains(s))) {
            need.add("background_load_pattern");
        }
        for (String t : need) {
            if (!types.contains(t)) {
                p.add(wording.line(A4B_BASIS_MISSING, t));
            }
        }
        for (JsonNode c : basis) {
            List<String> bad = new ArrayList<>();
            JsonNode markers = c.get("hma_markers");
            if (markers != null && markers.isArray()) {
                for (JsonNode marker : markers) {
                    Matcher m = SYMBOL.matcher(Prompt2Py.str(marker));
                    boolean anyPresent = false;
                    while (m.find()) {
                        anyPresent |= present.contains(m.group());
                    }
                    if (!anyPresent) {
                        bad.add(Prompt2Py.str(marker));
                    }
                }
            }
            String type = Prompt2Py.str(c.get("cluster_type"));
            if (!bad.isEmpty()) {
                p.add(wording.line(A4B_MARKERS_WITHOUT_VALUE, type, Prompt2Py.repr(bad)));
            }
            String note = c.has("cluster_note") ? Prompt2Py.str(c.get("cluster_note")) : "";
            if (textIs(c.get("direction_supported"), "no_direction") && codePoints(Prompt2Text.pyStrip(note)) < 20) {
                p.add(wording.line(A4B_NO_REASON, type));
            }
            if (textIs(c.get("cluster_type"), "background_load_pattern") && !textIs(c.get("direction_supported"), "no_direction")) {
                p.add(wording.line(A4B_BACKGROUND_DIRECTION));
            }
        }
        if (hma != null) {
            p.addAll(checkBackend(sc, basis, hma, positions, wording));
        }
        String prof = orEmpty(sc.get("eap_profile"));
        String d = orEmpty(sc.get("direction"));
        String buf = orEmpty(sc.get("buffer"));
        String idx = orEmpty(sc.get("eap_index"));
        JsonNode intensity = sc.get("intensity");
        boolean intensityGiven = Prompt2Py.truthy(intensity);
        double inten = !intensityGiven ? 0 : intensity.isNumber() ? intensity.doubleValue() : Double.NaN;
        String intenText = intensityGiven ? Prompt2Py.str(intensity) : "0";
        JsonNode status = sc.get("eap_validation_status");
        if (!prof.isEmpty()) {
            Set<String> support = new HashSet<>();
            int conflicts = 0;
            for (JsonNode c : basis) {
                boolean independent = Prompt2Py.truthy(c.get("independent_cluster"));
                if (textIs(c.get("direction_supported"), prof) && independent) {
                    support.add(Prompt2Py.str(c.get("cluster_type")));
                }
                if (!textIs(c.get("direction_supported"), prof) && !textIs(c.get("direction_supported"), "no_direction") && independent) {
                    conflicts++;
                }
            }
            if (support.size() < 2) {
                p.add(wording.line(A4B_TOO_FEW_CLUSTERS, prof));
            }
            if (conflicts >= support.size()) {
                p.add(wording.line(A4B_CONFLICT, prof));
            }
            if (!d.equals(prof)) {
                p.add(wording.line(A4B_DIRECTION_DIFFERS));
            }
            if (!(1 <= inten && inten <= 3)) {
                p.add(wording.line(A4B_INTENSITY));
            }
            if (!List.of("A", "B", "C").contains(buf)) {
                p.add(wording.line(A4B_BUFFER_VALUE));
            }
            String expected = intenText + " - " + prof + " - " + buf;
            if (!idx.equals(expected)) {
                p.add(wording.line(A4B_INDEX, idx, expected));
            }
            if (!textIs(status, "valid_eap_assigned")) {
                p.add(wording.line(A4B_STATUS_EAP));
            }
        } else {
            if (!d.isEmpty() || !buf.isEmpty() || !idx.isEmpty() || intensityGiven) {
                p.add(wording.line(A4B_EMPTY_WITHOUT_EAP));
            }
            if (!textIs(status, "valid_no_eap")) {
                p.add(wording.line(A4B_STATUS_NO_EAP));
            }
        }
        String flag = !prof.isEmpty() && (inten >= 2 || buf.equals("B") || buf.equals("C") || prof.equals("LABIEL"))
                ? "HRV_mogelijk" : "";
        JsonNode givenFlag = sc.has("followup_flag") ? sc.get("followup_flag") : NODES.textNode("");
        if (!(textIs(givenFlag, "") || textIs(givenFlag, flag))) {
            w.add(wording.line(A4B_FOLLOWUP_FLAG, flag));
        }
        sc.put("followup_flag", flag);
        sec.properties().forEach(entry -> {
            String k = entry.getKey();
            JsonNode v = entry.getValue();
            if (k.equals("followup_exploration") && flag.isEmpty()) {
                return;  // only filled when 14:3.9 applies
            }
            if (!v.isTextual() || Prompt2Text.pyStrip(v.textValue()).isEmpty()) {
                p.add(wording.line(A4B_SECTION_EMPTY, k));
            }
        });
        List<String> texts = new ArrayList<>();
        sec.properties().forEach(entry -> {
            if (entry.getValue().isTextual()) {
                texts.add(entry.getValue().textValue());
            }
        });
        basis.forEach(c -> texts.add(c.has("cluster_note") ? Prompt2Py.str(c.get("cluster_note")) : ""));
        String txt = String.join(" ", texts).toLowerCase(Locale.ROOT);
        TreeSet<String> forbidden = new TreeSet<>();
        for (String term : wording.words(A4B_FORBIDDEN)) {
            if (Pattern.compile("(?<![a-zà-ÿ])" + Pattern.quote(term), U).matcher(txt).find()) {
                forbidden.add(term);
            }
        }
        if (!forbidden.isEmpty()) {
            p.add(wording.line(A4B_FORBIDDEN_TERMS_FOUND, Prompt2Py.repr(forbidden)));
        }
        for (String word : wording.words(A4B_CAUTION)) {
            if (txt.contains(word)) {
                w.add(wording.line(A4B_CAUTION_FOUND, word));
            }
        }
        for (Map.Entry<String, Integer> minimum : List.of(Map.entry("overall_pattern", 120), Map.entry("closing", 60))) {
            String text = sec.has(minimum.getKey()) ? Prompt2Py.str(sec.get(minimum.getKey())) : "";
            if (Prompt2Text.pyWordCount(text) < minimum.getValue()) {
                w.add(wording.line(A4B_SECTION_SHORT, minimum.getKey(), minimum.getValue()));
            }
        }
        if (!prof.isEmpty() && !txt.contains(prof.toLowerCase(Locale.ROOT))) {
            w.add(wording.line(A4B_DIRECTION_NOT_IN_TEXT));
        }
        return new Prompt2Turns.Check(p, w);
    }

    /** Doc 14 Bijlage C + §3.11.2/3.11.3C: layer directions, EAP direction and buffer are fixed by the backend. */
    private static List<String> checkBackend(ObjectNode sc, List<JsonNode> basis, JsonNode hma, Positions positions,
                                              Prompt2Texts wording) {
        List<String> p = new ArrayList<>();
        Eap eap = backendEap(hma, positions, wording);
        for (JsonNode c : basis) {
            JsonNode type = c.get("cluster_type");
            String ds = Prompt2Py.str(c.get("direction_supported"));
            if (type != null && type.isTextual() && CLUSTER_LAYERS.containsKey(type.textValue())) {
                LayerDirection layer = eap.layers().get(CLUSTER_LAYERS.get(type.textValue()));
                if (!textIs(c.get("direction_supported"), layer.direction())) {
                    p.add(wording.line(A4B_LAYER_DIFFERS, type.textValue(), layer.direction(), layer.reason(), ds));
                }
            }
            if (textIs(type, "buffer_pattern") && !textIs(c.get("direction_supported"), "no_direction")) {
                p.add(wording.line(A4B_BUFFER_DIRECTION));
            }
        }
        String profile = orEmpty(sc.get("eap_profile"));
        if (!profile.equals(eap.eap())) {
            p.add(wording.line(A4B_EAP_DIFFERS, eap.eap(), profile));
        }
        String buffer = orEmpty(sc.get("buffer"));
        if (!eap.eap().isEmpty() && !buffer.equals(eap.buffer())) {
            p.add(wording.line(A4B_BUFFER_DIFFERS, eap.buffer(), buffer));
        }
        return p;
    }

    /** {@code a.get(k) or {}}: the object itself when it is a non-empty object, else a new one (changes then get lost). */
    private static ObjectNode objectOrNew(JsonNode node) {
        return node instanceof ObjectNode object && !object.isEmpty() ? object : NODES.objectNode();
    }

    /** {@code x or ""} printed: "" for a falsy value, else Prompt2Py.str(x). */
    private static String orEmpty(JsonNode node) {
        return Prompt2Py.truthy(node) ? Prompt2Py.str(node) : "";
    }

    private static boolean textIs(JsonNode node, String text) {
        return node != null && node.isTextual() && node.textValue().equals(text);
    }

    private static int codePoints(String text) {
        return text.codePointCount(0, text.length());
    }

    // ---------- the module run ----------

    /**
     * Runs A4b on the client's HMA file (Jan's {@code setup_a4b} and the single-turn branch of
     * {@code p2_run_modules.main}): hma_positions.tsv and hma_ankers_controle.tsv, one turn, then A4b.json with the
     * checked answer. Without an HMA file the module is not present.
     */
    static Prompt2Turns.ModuleRun run(JsonNode hma, Prompt2Release release, Prompt2Turns turns) {
        Map<String, String> files = new LinkedHashMap<>();
        if (hma == null) {
            ObjectNode out = Prompt2Turns.notPresent("A4b");
            files.put("A4b.json", Prompt2Py.dumpsIndent1(out));
            return new Prompt2Turns.ModuleRun(out, out.path("module_lock_status").asText(), files);
        }
        String doc14 = release.documents().get("14");
        Prompt2Texts wording = release.texts();
        Positions positions = positions(hma, doc14);
        files.put("hma_positions.tsv", positionsTsv(positions) + "\n");
        files.put("hma_ankers_controle.tsv", anchorsTsv(backendEap(hma, positions, wording)));
        Prompt2Turns.Result result = turns.run(new Prompt2Turns.Turn("A4b", release.parts().get("A4b"),
                prompt(doc14, hma, positions, wording),
                Prompt2Turns.strictSchema(release.answerContracts().get("A4b")),
                answer -> check(answer, positions, hma, wording), null, answer -> finish(answer, doc14)), files);
        ObjectNode out = NODES.objectNode();
        out.put("module_id", MODULE_ID);
        out.put("status", "present");
        out.put("module_lock_status", result.lock());
        if (Prompt2Py.truthy(result.answer()) && result.answer() instanceof ObjectNode answer) {
            out.setAll(answer);
        }
        files.put("A4b.json", Prompt2Py.dumpsIndent1(out));
        return new Prompt2Turns.ModuleRun(out, result.lock(), files);
    }
}
