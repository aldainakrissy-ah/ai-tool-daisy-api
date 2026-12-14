package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;

/**
 * HMA direction anchors (Jan's {@code p2_hma_anchors.py} v0.1): the fixed rules of doc 14 Bijlage C. The laboratory
 * rule base gives the anchors; each carries one direction (GEREMD / OVERDRIVE / LABIEL / geen). The laboratory's
 * pattern names stay in {@link Anchor#source} and the control files; the model only gets the neutral descriptions.
 */
final class Prompt2HmaAnchors {

    static final String G = "GEREMD";
    static final String O = "OVERDRIVE";
    static final String L = "LABIEL";
    static final String N = "geen";
    static final String NO_DIRECTION = "no_direction";
    static final List<String> LAYERS = List.of("macro", "ratio", "micro");
    /** The anchors of the rule base; their texts are in the release (the single-ratio anchors B_… are worded by a rule). */
    static final List<String> IDS = List.of("M1", "M2", "M3", "M4", "M5", "M6", "M7", "M8", "M9", "M10", "M11", "M12", "M13", "M14", 
            "M15", "R1", "R2", "R3", "R4", "R5", "R6", "R7", "R8", "R9", "R10", "R11", "C1", "C2", 
            "C3", "C4", "C5", "C6", "C7", "U1", "U2", "U3");
    /** The anchors whose description names the degree of the energy tempo. */
    static final Set<String> WITH_DEGREE = Set.of("R1", "R2");


    record Anchor(String id, String layer, String direction, List<String> markers, String description, String source) {
    }

    /** A layer's direction (or no_direction) and the reason. */
    record LayerDirection(String direction, String reason) {
    }

    /** The energy tempo (laag, hoog, wisselend) and, for laag and hoog, its degree; both null without Ca/K or Na/Mg. */
    record Tempo(String kind, String degree) {
    }

    private Prompt2HmaAnchors() {
    }

    /** a/b when a is given and b is given and not 0; otherwise null. */
    private static Double ratio(Map<String, Double> v, String a, String b) {
        Double x = v.get(a);
        Double y = v.get(b);
        return x != null && y != null && y != 0 ? x / y : null;
    }

    /** Energy tempo from Ca/K and Na/Mg (columns AP–BA). */
    static Tempo tempo(Map<String, Double> v) {
        Double ck = ratio(v, "Ca", "K");
        Double nm = ratio(v, "Na", "Mg");
        if (ck == null || nm == null) {
            return new Tempo(null, null);
        }
        if (ck > 4 && nm < 4.17) {
            return new Tempo("laag", ck <= 20 ? "licht" : ck <= 40 ? "matig" : "duidelijk");
        }
        if (ck <= 4 && nm >= 4.17) {
            return new Tempo("hoog", ck > 1.5 ? "licht" : ck > 0.4 ? "matig" : "duidelijk");
        }
        return new Tempo("wisselend", null);
    }

    /** The anchors of the values (symbol → mg%, null when not measured), exactly as the laboratory rule base. */
    static List<Anchor> anchors(Map<String, Double> v, Prompt2Texts wording) {
        Double ca = v.get("Ca");
        Double mg = v.get("Mg");
        Double na = v.get("Na");
        Double k = v.get("K");
        Double cm = ratio(v, "Ca", "Mg");
        Double nk = ratio(v, "Na", "K");
        String t = tempo(v).kind();
        String deg = tempo(v).degree();
        List<Anchor> a = new ArrayList<>();
        boolean macro = ca != null && mg != null && na != null && k != null;
        if (macro) {
            boolean[] hi = {ca > 40, mg > 6, na > 25, k > 10};
            boolean[] lo = {ca < 40, mg < 6, na < 25, k < 10};
            int highs = count(hi);
            int lows = count(lo);
            boolean fourHi = highs == 4;
            List<String> all = List.of("Ca", "Mg", "Na", "K");
            add(a, wording, "M1", "macro", G, List.of("Ca"), ca > 170);
            add(a, wording, "M2", "macro", G, List.of("Mg"), mg > 20);
            add(a, wording, "M3", "macro", O, List.of("Ca"), ca < 15);
            add(a, wording, "M4", "macro", O, List.of("Mg"), mg < 2);
            add(a, wording, "M5", "macro", O, List.of("Na"), na > 100);
            add(a, wording, "M6", "macro", G, List.of("Na"), na <= 4);
            add(a, wording, "M7", "macro", G, List.of("K"), k < 4);
            add(a, wording, "M8", "macro", G, List.of("Ca", "K"), ca > 170 && k < 4);
            add(a, wording, "M9", "macro", G, List.of("Ca", "Mg"), ca > 100 && mg > 9);
            add(a, wording, "M10", "macro", L, all, highs == 3);
            boolean threeLoOneHi = lows == 3;
            add(a, wording, "M11", "macro", L, all, threeLoOneHi);
            add(a, wording, "M12", "macro", L, all, threeLoOneHi && k < 4);
            add(a, wording, "M13", "macro", L, all, fourHi);
            add(a, wording, "M14", "macro", G, all, lows == 4);
            add(a, wording, "M15", "macro", G, all, ca > 170 && mg > 6 && na > 25 && k > 10);
        }
        if ("laag".equals(t)) {
            add(a, wording, "R1", "ratio", G, List.of("Ca/K", "Na/Mg"), true, deg);
        }
        if ("hoog".equals(t)) {
            add(a, wording, "R2", "ratio", O, List.of("Ca/K", "Na/Mg"), true, deg);
        }
        if ("wisselend".equals(t)) {
            add(a, wording, "R3", "ratio", L, List.of("Ca/K", "Na/Mg"), true);
        }
        if (cm != null && nk != null) {
            add(a, wording, "R4", "ratio", G, List.of("Ca/Mg", "Na/K"), cm > 9.5 && nk > 6);
            add(a, wording, "R5", "ratio", G, List.of("Ca/Mg", "Na/K"), cm < 4 && nk < 2.5);
            add(a, wording, "R6", "ratio", G, List.of("Ca/Mg", "Na/K"), cm > 9.5 && nk < 2.5);
            add(a, wording, "R7", "ratio", N, List.of("Ca/Mg", "Na/K"), cm < 5 && nk > 6);
            add(a, wording, "R8", "ratio", L, List.of("Ca/K", "Na/Mg", "Na/K"), "hoog".equals(t) && nk < 2.5);
            add(a, wording, "R9", "ratio", G, List.of("Ca/K", "Na/Mg", "Ca/Mg", "Na/K"), "laag".equals(t) && cm > 9.5 && nk > 6);
            add(a, wording, "R10", "ratio", L, List.of("Ca/K", "Na/Mg", "Ca/Mg", "Na/K"), "hoog".equals(t) && cm < 4 && nk < 2.5);
            add(a, wording, "R11", "ratio", G, List.of("Ca/Mg", "Na/K"), cm > 13.5 && nk < 1);
        }
        // single ratios outside the good range of the laboratory (report text, chapter 8)
        for (Object[] r : List.of(new Object[]{"Na/K", 2.0, 6.0, O, G}, new Object[]{"Ca/Mg", 4.0, 9.5, G, O},
                new Object[]{"Ca/K", 2.0, 6.0, G, O}, new Object[]{"Na/Mg", 2.0, 6.5, O, G})) {
            String name = (String) r[0];
            String[] ab = name.split("/");
            Double x = ratio(v, ab[0], ab[1]);
            if (x == null) {
                continue;
            }
            double lo = (Double) r[1];
            double hi = (Double) r[2];
            addRange(a, wording, HMA_ABOVE_RANGE, name, (String) r[3], lo, hi, x > hi);
            addRange(a, wording, HMA_BELOW_RANGE, name, (String) r[4], lo, hi, x < lo);
        }
        if (macro && cm != null && nk != null) {
            add(a, wording, "C1", "combined", G, List.of("K", "Ca/Mg"), k < 4 && cm > 13.5);
            add(a, wording, "C2", "combined", G, List.of("K", "Na/K"), k < 4 && nk < 2.2);
            add(a, wording, "C3", "combined", G, List.of("Ca", "Ca/Mg"), ca > 170 && cm > 10);
            add(a, wording, "C4", "combined", G, List.of("Ca", "Na/K"), ca > 170 && nk < 2.2);
            add(a, wording, "C5", "combined", G, List.of("Ca", "Ca/Mg"), ca > 170 && cm < 6);
            add(a, wording, "C6", "combined", G, List.of("Ca", "K", "Ca/Mg"), ca > 170 && k < 5 && cm > 13);
            add(a, wording, "C7", "combined", L, List.of("Ca/Mg", "K", "Na/K"), cm > 13 && k < 5 && nk > 5);
        }
        Double cu = v.get("Cu");
        Double fe = v.get("Fe");
        add(a, wording, "U1", "micro", O, List.of("Cu"), cu != null && cu >= 3);
        add(a, wording, "U2", "micro", O, List.of("Fe"), fe != null && fe > 4.2);
        List<String> high = new ArrayList<>();
        Map<String, Double> limits = new LinkedHashMap<>();
        limits.put("Fe", 4.2);
        limits.put("Cu", 3.0);
        limits.put("Cr", 0.15);
        limits.put("Mn", 0.08);
        limits.put("Cd", 0.04);
        limits.put("Pb", 0.06);
        limits.put("Al", 1.0);
        limits.forEach((symbol, limit) -> {
            if (v.get(symbol) != null && v.get(symbol) > limit) {
                high.add(symbol);
            }
        });
        add(a, wording, "U3", "micro", N, high, "laag".equals(t) && !high.isEmpty());
        return a;
    }

    private static int count(boolean[] flags) {
        int n = 0;
        for (boolean flag : flags) {
            n += flag ? 1 : 0;
        }
        return n;
    }

    /** Adds an anchor of the rule base; its description and laboratory name come from the release texts. */
    private static void add(List<Anchor> a, Prompt2Texts wording, String id, String layer, String direction, List<String> markers,
                            boolean condition, Object... values) {
        if (condition) {
            a.add(new Anchor(id, layer, direction, markers, wording.anchorDescription(id, values), wording.anchorSource(id)));
        }
    }

    /** Adds the anchor of a single ratio outside its good range. */
    private static void addRange(List<Anchor> a, Prompt2Texts wording, Prompt2Texts.Line description, String ratio, String direction,
                                 double low, double high, boolean condition) {
        if (condition) {
            a.add(new Anchor("B_" + ratio, "ratio", direction, List.of(ratio),
                    wording.line(description, ratio, Prompt2Py.formatG(low), Prompt2Py.formatG(high)), wording.line(HMA_RANGE, ratio)));
        }
    }

    /**
     * Per layer: the direction carried by at least 2 anchors, the only one with that count, and stronger than all
     * other directions together (doc 14 §3.11.3, §3.11.3C). Combined anchors are support only and count for no layer.
     */
    static Map<String, LayerDirection> layerDirections(List<Anchor> anchors, Prompt2Texts wording) {
        Map<String, LayerDirection> out = new LinkedHashMap<>();
        for (String layer : LAYERS) {
            List<String> ds = anchors.stream().filter(x -> x.layer().equals(layer) && !x.direction().equals(N))
                    .map(x -> x.direction()).toList();
            Lead lead = lead(ds);
            if (lead.decides()) {
                out.put(layer, new LayerDirection(lead.directions().get(0),
                        wording.line(HMA_LAYER_DECIDED, lead.top(), lead.directions().get(0), ds.size() - lead.top())));
            } else if (ds.isEmpty()) {
                out.put(layer, new LayerDirection(NO_DIRECTION, wording.line(HMA_LAYER_NO_ANCHOR)));
            } else if (lead.top() < 2 && lead.counts().size() == 1) {
                out.put(layer, new LayerDirection(NO_DIRECTION, wording.line(HMA_LAYER_ONE_ANCHOR, lead.directions().get(0))));
            } else {
                // Python prints the counts in set order, which differs per run; here in order of first appearance
                List<String> counts = new ArrayList<>();
                lead.counts().forEach((d, n) -> counts.add(Prompt2Py.repr(d) + ": " + n));
                out.put(layer, new LayerDirection(NO_DIRECTION,
                        wording.line(HMA_LAYER_CONFLICT, String.join(", ", counts))));
            }
        }
        return out;
    }

    /** The directions counted, the highest count and the directions that have it. */
    record Lead(Map<String, Integer> counts, int top, List<String> directions) {
        /** At least 2, only one direction with the top count, and more than all others together. */
        boolean decides() {
            int total = counts.values().stream().mapToInt(n -> n).sum();
            return top >= 2 && directions.size() == 1 && total - top < top;
        }
    }

    static Lead lead(List<String> directions) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        directions.forEach(d -> counts.merge(d, 1, (x, y) -> x + y));
        int top = counts.values().stream().mapToInt(n -> n).max().orElse(0);
        List<String> leading = counts.entrySet().stream().filter(e -> e.getValue() == top).map(e -> e.getKey()).toList();
        return new Lead(counts, top, leading);
    }

    /** Bijlage C.7: C = K below the band with P and/or Zn below it; A = none of K, P, Zn below it; B otherwise. */
    static String bufferStatus(Set<String> belowBand) {
        if (belowBand.contains("K") && (belowBand.contains("P") || belowBand.contains("Zn"))) {
            return "C";
        }
        if (!belowBand.contains("K") && !belowBand.contains("P") && !belowBand.contains("Zn")) {
            return "A";
        }
        return "B";
    }
}
