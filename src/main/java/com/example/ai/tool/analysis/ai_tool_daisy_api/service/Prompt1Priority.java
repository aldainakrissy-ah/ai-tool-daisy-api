package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnAnswers.RefusedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SM Step 2 by the backend (Jan's daisy_preload.py v09h–v09o, SM v0.150–v0.154): the model records per admitted
 * direction its grounds G1–G4, scale levels and change-wish fit in priority_grounds.tsv; the backend reads the client's
 * own degree ("Zo ja, in welke mate?") and onset ("Sinds wanneer…?") answers, builds the clusters (3.8), drops a G1
 * carrier inside the own cluster, and writes priority_status and basis in priority.tsv by the fixed comparison
 * (1 number of grounds, 2 scales, 2b severity → impact → duration, 3 change wish). No judgement is made here.
 */
final class Prompt1Priority {

    private static final int FLAGS = Pattern.UNICODE_CHARACTER_CLASS;
    static final List<String> SEV_NAMES = List.of("geen", "licht", "matig", "behoorlijk", "ernstig");
    static final List<String> DUR_NAMES = List.of("geen", "recent", "terugkerend", "meerdere jaren", "lang");
    static final List<String> IMP_NAMES = List.of("geen", "algemeen", "genoemde beperking");
    static final Map<String, Integer> SEV_WORDS = Map.of("geen", 0, "licht", 1, "matig", 2, "behoorlijk", 3, "fors", 3,
            "ernstig", 4, "zeer ernstig", 4);
    private static final List<String> GROUNDS = List.of("G1", "G2", "G3", "G4");
    private static final Pattern DEGREE_Q = Pattern.compile("^\\s*zo ja,? in welke mate", FLAGS | Pattern.CASE_INSENSITIVE);
    private static final Pattern ONSET_Q = Pattern.compile("^\\s*sinds wanneer", FLAGS | Pattern.CASE_INSENSITIVE);
    private static final Pattern UNCERTAIN = Pattern.compile("uncertain|onzeker", Pattern.CASE_INSENSITIVE);

    /** Jan's {@code _NUMW}, in his order (the alternation tries them in this order). */
    private static final LinkedHashMap<String, Integer> NUM_WORDS = new LinkedHashMap<>();

    static {
        String[] words = {"een", "één", "twee", "drie", "vier", "vijf", "zes", "zeven", "acht", "negen", "tien", "elf",
                "twaalf", "vijftien", "twintig", "dertig"};
        int[] values = {1, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 15, 20, 30};
        for (int i = 0; i < words.length; i++) {
            NUM_WORDS.put(words[i], values[i]);
        }
    }

    private static final String NUM = "(\\d+|" + String.join("|", NUM_WORDS.keySet()) + ")";
    private static final Pattern YEAR_SINCE = Pattern.compile("\\b(?:sinds|vanaf|in|rond)(?: \\w+)? ((?:19|20)\\d\\d)\\b", FLAGS);
    private static final Pattern N_YEARS = Pattern.compile(NUM + "(?: \\w+){0,2} jaa?r(?:en)?\\b", FLAGS);
    private static final Pattern YEAR_OR_N = Pattern.compile("\\bjaar of " + NUM + "\\b", FLAGS);
    private static final Pattern LONG = Pattern.compile(
            "(?<!niet )\\blang\\b|\\bgeruime tijd\\b|\\bvele jaren\\b|\\baltijd\\b|\\bkind(ertijd)?\\b|\\bkinds\\b|\\bjeugd\\b", FLAGS);
    private static final Pattern SEVERAL_YEARS = Pattern.compile("\\b(al|meerdere|enkele|aantal)\\b(?: \\w+){0,2} jaren\\b", FLAGS);
    private static final Pattern RECENT = Pattern.compile("\\bweken?\\b|\\bmaand(en)?\\b|\\been tijdje\\b|\\brecent", FLAGS);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Prompt1Priority() {
    }

    // ---- the client's own answers -----------------------------------------------------------------------------

    /**
     * v09n/v09o (SM v0.153/v0.154, G3): the duration level of a "Sinds wanneer…" answer from fixed words and numbers;
     * the highest level found counts; "sinds/vanaf/in/rond &lt;year&gt;" counts the elapsed years up to the current
     * year. Null when no fixed word is found (the model's level stays).
     */
    static Integer onsetDuration(String answer, int currentYear) {
        String text = Objects.toString(answer, "").toLowerCase(Locale.ROOT).replaceAll("(?U)[^\\w\\- ]", " ");
        String a = " " + text.replaceAll("(?U)\\s+", " ") + " ";
        List<Long> years = new ArrayList<>();
        Matcher y = YEAR_SINCE.matcher(a);
        while (y.find()) {
            int year = Integer.parseInt(y.group(1));
            if (year > 1900 && year <= currentYear) {
                years.add((long) (currentYear - year));
            }
        }
        List<Long> nums = new ArrayList<>();
        for (Pattern p : List.of(N_YEARS, YEAR_OR_N)) {
            Matcher m = p.matcher(a);
            while (m.find()) {
                nums.add(number(m.group(1)));
            }
        }
        years.stream().filter(n -> n >= 1).forEach(n -> nums.add(n));
        if (years.contains(0L)) {
            nums.add(0L);
        }
        List<Integer> found = new ArrayList<>();
        if (nums.stream().anyMatch(n -> n >= 10) || LONG.matcher(a).find()) {
            found.add(DUR_NAMES.indexOf("lang"));
        }
        if (nums.stream().anyMatch(n -> n >= 1 && n <= 9) || SEVERAL_YEARS.matcher(a).find()) {
            found.add(DUR_NAMES.indexOf("meerdere jaren"));
        }
        if (RECENT.matcher(a).find() || nums.contains(0L)) {
            found.add(DUR_NAMES.indexOf("recent"));
        }
        return found.isEmpty() ? null : Collections.max(found);
    }

    private static long number(String n) {
        if (NUM_WORDS.containsKey(n)) {
            return NUM_WORDS.get(n);
        }
        return n.length() > 18 ? Long.MAX_VALUE : Long.parseLong(n);
    }

    /** The fixed degree words of the intake ("Zo ja, in welke mate?") → level 0–4; null for any other answer. */
    static Integer degreeSeverity(String answer) {
        String a = Objects.toString(answer, "").toLowerCase(Locale.ROOT).replaceAll("(?U)[^\\w ]", " ").strip();
        return SEV_WORDS.get(a.replaceAll("(?U)\\s+", " "));
    }

    /** A scale word → its level ("", "—" and "-" are 0); an unknown word throws with the word as message. */
    static int level(String value, List<String> names, Map<String, Integer> words) {
        String v = Objects.toString(value, "").strip().toLowerCase(Locale.ROOT);
        if (v.isEmpty() || v.equals(Prompt1Tsv.EMPTY) || v.equals("-")) {
            return 0;
        }
        if (words != null && words.containsKey(v)) {
            return words.get(v);
        }
        int i = names.indexOf(v);
        if (i < 0) {
            throw new IllegalArgumentException(v);
        }
        return i;
    }

    // ---- clusters and comparison -------------------------------------------------------------------------------

    /**
     * SM 3.8 (technical projection): two admitted directions are joined when a link that is not uncertain joins a
     * member of one to a member of the other. Clusters in order of their first direction, directions in admitted order.
     */
    static List<List<String>> clusters(List<String> admitted, Map<String, List<String>> members, List<Map<String, String>> links) {
        Map<String, String> owner = owners(admitted, members);
        Map<String, String> parent = new HashMap<>();
        admitted.forEach(d -> parent.put(d, d));
        for (Map<String, String> l : links) {
            if (UNCERTAIN.matcher(Objects.toString(l.get("scope"), "") + " " + Objects.toString(l.get("relation_type"), "")).find()) {
                continue;
            }
            String a = owner.get(l.get("from_meaning_id"));
            String b = owner.get(l.get("to_meaning_id"));
            if (a != null && b != null && !a.equals(b)) {
                parent.put(find(parent, a), find(parent, b));
            }
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        admitted.forEach(d -> out.computeIfAbsent(find(parent, d), k -> new ArrayList<>()).add(d));
        return new ArrayList<>(out.values());
    }

    private static String find(Map<String, String> parent, String x) {
        while (!parent.get(x).equals(x)) {
            parent.put(x, parent.get(parent.get(x)));
            x = parent.get(x);
        }
        return x;
    }

    /** meaning → its direction (a meaning listed under two directions belongs to the later one, as in Jan's dict). */
    private static Map<String, String> owners(List<String> admitted, Map<String, List<String>> members) {
        Map<String, String> owner = new HashMap<>();
        admitted.forEach(d -> members.getOrDefault(d, List.of()).forEach(m -> owner.put(m, d)));
        return owner;
    }

    /** One direction's grounds (carrier IDs per G1–G4), levels and change-wish carriers. */
    static final class Grounds {
        final Map<String, List<String>> carriers = new LinkedHashMap<>();
        int severity;
        int duration;
        int impact;
        List<String> wish = List.of();

        boolean has(String ground) {
            return !carriers.getOrDefault(ground, List.of()).isEmpty();
        }
    }

    /**
     * The outcome of the comparison: status per direction and, per cluster, its grounds ("G3, G4" / "geen grond") and how
     * it was decided ("stap 1: ernst …, duur …, impact …"); Jan's {@code summ} pairs.
     */
    record Comparison(Map<String, String> status, List<String> grounds, List<String> how) {

        /** The basis text per cluster: "grounds: how". */
        List<String> basis() {
            List<String> out = new ArrayList<>();
            for (int i = 0; i < grounds.size(); i++) {
                out.add(grounds.get(i) + ": " + how.get(i));
            }
            return out;
        }
    }

    /**
     * SM Step 2, the fixed order: 1 number of grounds; 2 scales (weaker = lower or equal on severity, duration and
     * impact and not equal); 2b (v09n) severity, then impact, then duration; 3 the change wish between equal clusters.
     * dominant = the strongest cluster and every cluster equal to it.
     */
    static Comparison compare(Map<String, Grounds> rows, List<List<String>> clusters) {
        int n = clusters.size();
        List<List<String>> grounds = new ArrayList<>();
        int[] sev = new int[n];
        int[] imp = new int[n];
        int[] dur = new int[n];
        boolean[] wish = new boolean[n];
        for (int i = 0; i < n; i++) {
            List<String> ds = clusters.get(i);
            List<String> g = GROUNDS.stream().filter(k -> ds.stream().anyMatch(d -> rows.get(d).has(k))).toList();
            grounds.add(g);
            sev[i] = ds.stream().filter(d -> rows.get(d).has("G4")).mapToInt(d -> rows.get(d).severity).max().orElse(0);
            imp[i] = ds.stream().filter(d -> rows.get(d).has("G4")).mapToInt(d -> rows.get(d).impact).max().orElse(0);
            dur[i] = ds.stream().filter(d -> rows.get(d).has("G3")).mapToInt(d -> rows.get(d).duration).max().orElse(0);
            wish[i] = !g.isEmpty() && ds.stream().anyMatch(d -> !rows.get(d).wish.isEmpty());
        }
        String[] step = new String[n];
        int top = grounds.stream().mapToInt(g -> g.size()).max().orElse(0);
        List<Integer> cand = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (top == 0 || grounds.get(i).size() == top) {
                cand.add(i);
            } else {
                step[i] = "stap 1";
            }
        }
        String decided = cand.size() < n ? "stap 1" : null;
        if (cand.size() > 1) {  // 2: a cluster weaker than another candidate on the scales drops out
            List<Integer> before = cand;
            List<Integer> keep = before.stream().filter(i -> before.stream().noneMatch(j -> !j.equals(i)
                    && sev[i] <= sev[j] && dur[i] <= dur[j] && imp[i] <= imp[j]
                    && !(sev[i] == sev[j] && dur[i] == dur[j] && imp[i] == imp[j]))).toList();
            before.stream().filter(i -> !keep.contains(i)).forEach(i -> step[i] = "stap 2");
            if (keep.size() < before.size()) {
                decided = "stap 2";
            }
            cand = keep;
        }
        if (cand.size() > 1) {  // 2b (v09n): severity, then impact, then duration
            Comparator<Integer> lex = Comparator.<Integer>comparingInt(i -> sev[i]).thenComparingInt(i -> imp[i])
                    .thenComparingInt(i -> dur[i]);
            int best = cand.stream().max(lex).orElseThrow();
            List<Integer> before = cand;
            List<Integer> keep = before.stream().filter(i -> lex.compare(i, best) == 0).toList();
            before.stream().filter(i -> !keep.contains(i)).forEach(i -> step[i] = "stap 2b (ernst, impact, duur)");
            if (keep.size() < before.size()) {
                decided = "stap 2b (ernst, impact, duur)";
            }
            cand = keep;
        }
        boolean wishUsed = false;
        if (cand.size() > 1) {  // 3: the change wish between clusters still equal
            List<Integer> before = cand;
            List<Integer> w = before.stream().filter(i -> wish[i]).toList();
            if (!w.isEmpty() && w.size() < before.size()) {
                before.stream().filter(i -> !w.contains(i)).forEach(i -> step[i] = "stap 3");
                cand = w;
                decided = "stap 3";
                wishUsed = true;
            }
        }
        Map<String, String> status = new LinkedHashMap<>();
        List<String> ownGrounds = new ArrayList<>();
        List<String> hows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            boolean dominant = cand.contains(i);
            clusters.get(i).forEach(d -> status.put(d, dominant ? "dominant" : "non_dominant"));
            String levels = "ernst " + SEV_NAMES.get(sev[i]) + ", duur " + DUR_NAMES.get(dur[i]) + ", impact " + IMP_NAMES.get(imp[i]);
            String own = grounds.get(i).isEmpty() ? "geen grond" : String.join(", ", grounds.get(i));
            String how;
            if (dominant) {
                how = decided != null ? decided : n == 1 ? "enige cluster" : "geen onderscheid na stap 3";
                own += wishUsed ? ", veranderwens" : "";
            } else {
                how = step[i];
            }
            String cluster = clusters.get(i).size() > 1 ? " (cluster " + String.join("+", clusters.get(i)) + ")" : "";
            ownGrounds.add(own);
            hows.add(how + ": " + levels + cluster);
        }
        return new Comparison(status, ownGrounds, hows);
    }

    /**
     * One direction's grounds as the model recorded them in priority_grounds.tsv, without the backend's completions
     * (Jan's {@code grow} in dominant_core and the 7.2E rows): a level outside the scales makes all three levels 0.
     */
    static Grounds recorded(Map<String, String> g) {
        Grounds r = new Grounds();
        Map<String, String> row = g == null ? Map.of() : g;
        GROUNDS.forEach(k -> r.carriers.put(k, list(row.get(k))));
        try {
            int severity = level(row.get("severity"), SEV_NAMES, SEV_WORDS);
            int duration = level(row.get("duration"), DUR_NAMES, null);
            int impact = level(row.get("impact"), IMP_NAMES, null);
            r.severity = severity;
            r.duration = duration;
            r.impact = impact;
        } catch (IllegalArgumentException e) {
            r.severity = 0;
            r.duration = 0;
            r.impact = 0;
        }
        r.wish = list(row.get("wish"));
        return r;
    }

    // ---- the A1 ingest step ------------------------------------------------------------------------------------

    /**
     * v09h (SM v0.150 Step 2, Jan's {@code backend_priority}): reads priority_grounds.tsv, completes it from the
     * client's own degree and onset answers, drops a G1 carrier inside the own cluster, compares the clusters and
     * rewrites priority.tsv with one row per admitted direction (priority_status and basis by the backend, the other
     * columns as the model wrote them). Refuses a missing row, an unknown carrier or a word outside the scales.
     *
     * @param priorityHeader the doc 18 header of priority.tsv
     * @param currentYear    the year "sinds &lt;year&gt;" is counted to (Jan: the year of the run)
     * @return the notes
     */
    static List<String> backendPriority(Map<String, String> blocks, String observations, String priorityHeader, int currentYear) {
        List<String> admitted = Prompt1Tsv.rows(blocks.get("cts_admission.tsv")).stream()
                .filter(r -> "admitted".equals(r.getOrDefault("decision", "").strip()))
                .map(r -> r.get("direction_id")).toList();
        if (admitted.isEmpty()) {
            return List.of();
        }
        Map<String, Map<String, String>> directions = Prompt1Tsv.byId(blocks.get("directions.tsv"), "direction_id");
        Map<String, Map<String, String>> meanings = Prompt1Tsv.byId(blocks.get("meanings.tsv"), "meaning_id");
        List<Map<String, String>> links = Prompt1Tsv.rows(blocks.get("links.tsv"));
        Map<String, Map<String, String>> linkById = Prompt1Tsv.byId(blocks.get("links.tsv"), "link_id");
        List<Map<String, String>> groundRows = Prompt1Tsv.rows(blocks.get("priority_grounds.tsv"));
        if (!groundRows.isEmpty() && !groundRows.get(0).containsKey("direction_id")) {
            throw new IllegalStateException("no direction_id column");
        }
        Map<String, Map<String, String>> recorded = Prompt1Tsv.byId(blocks.get("priority_grounds.tsv"), "direction_id");
        Map<String, String> degree = new HashMap<>();
        Map<String, String> onset = new HashMap<>();
        for (Map<String, String> o : Prompt1Tsv.rows(observations)) {
            JsonNode v = question(o.get("source_value"));
            if (v == null) {
                continue;
            }
            String q = text(v.get("question"), "");
            if (DEGREE_Q.matcher(q).find()) {
                degree.put(o.get("observation_id"), text(v.get("answer"), ""));
            }
            if (ONSET_Q.matcher(q).find()) {
                onset.put(o.get("observation_id"), text(v.get("answer"), ""));
            }
        }
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Map<String, Grounds> rows = new LinkedHashMap<>();
        for (String d : admitted) {
            Map<String, String> g = recorded.get(d);
            if (g == null) {
                problems.add(d + ": no row in priority_grounds.tsv");
                continue;
            }
            Grounds r = new Grounds();
            for (String k : GROUNDS) {
                List<String> ids = list(g.get(k));
                List<String> unknown = ids.stream().filter(x -> !meanings.containsKey(x) && !linkById.containsKey(x)).toList();
                if (!unknown.isEmpty()) {
                    problems.add(d + " " + k + ": unknown carrier(s) " + String.join(", ", unknown));
                }
                r.carriers.put(k, new ArrayList<>(ids));
            }
            try {
                r.severity = level(g.get("severity"), SEV_NAMES, SEV_WORDS);
                r.duration = level(g.get("duration"), DUR_NAMES, null);
                r.impact = level(g.get("impact"), IMP_NAMES, null);
            } catch (IllegalArgumentException e) {
                problems.add(d + ": level '" + e.getMessage() + "' is not on the scale (severity: " + String.join(" / ", SEV_NAMES)
                        + "; duration: " + String.join(" / ", DUR_NAMES) + "; impact: " + String.join(" / ", IMP_NAMES) + ")");
                continue;
            }
            r.wish = list(g.get("wish"));
            Map<String, String> direction = directions.getOrDefault(d, Map.of());
            List<String> own = new ArrayList<>(list(direction.get("member_ids")));
            own.addAll(list(direction.get("context_ids")));
            // the degree answer joined by QUESTION_STRUCTURE is the client's own stated severity (G4)
            List<String> degreeCarriers = new ArrayList<>();
            int stated = -1;
            for (String m : own) {
                if (meanings.containsKey(m) && degree.containsKey(meanings.get(m).get("observation_id"))) {
                    Integer s = degreeSeverity(degree.get(meanings.get(m).get("observation_id")));
                    if (s != null) {
                        degreeCarriers.add(m);
                        stated = Math.max(stated, s);
                    }
                }
            }
            if (!degreeCarriers.isEmpty()) {
                if (stated != r.severity) {
                    notes.add(d + ": ernst " + SEV_NAMES.get(stated) + " uit het mate-antwoord (model: " + SEV_NAMES.get(r.severity) + ")");
                }
                r.severity = stated;
                if (!r.has("G4")) {
                    r.carriers.put("G4", degreeCarriers);
                    notes.add(d + ": G4 uit het mate-antwoord (" + String.join(", ", degreeCarriers) + ")");
                }
            }
            // v09n: the "Sinds wanneer…" answer joined by QUESTION_STRUCTURE carries G3; its level from fixed words
            List<String> onsetCarriers = own.stream().filter(m -> meanings.containsKey(m)
                    && onset.containsKey(meanings.get(m).get("observation_id"))).toList();
            List<Integer> levels = onsetCarriers.stream()
                    .map(m -> onsetDuration(onset.get(meanings.get(m).get("observation_id")), currentYear))
                    .filter(x -> x != null).toList();
            if (!onsetCarriers.isEmpty() && (!levels.isEmpty() || r.duration != 0)) {
                if (!r.has("G3")) {
                    r.carriers.put("G3", onsetCarriers);
                    notes.add(d + ": G3 uit het duurantwoord (" + String.join(", ", onsetCarriers) + ")");
                }
                if (!levels.isEmpty()) {
                    int max = Collections.max(levels);
                    if (max != r.duration) {
                        notes.add(d + ": duur " + DUR_NAMES.get(max) + " uit het duurantwoord (model: " + DUR_NAMES.get(r.duration) + ")");
                    }
                    r.duration = max;
                }
            }
            if (r.has("G3") && r.duration == 0) {  // v09i: a ground counts only with its level
                notes.add(d + ": G3 vervallen (duur geen)");
                r.carriers.put("G3", List.of());
            }
            if (r.has("G4") && r.severity == 0 && r.impact == 0) {
                notes.add(d + ": G4 vervallen (ernst en impact geen)");
                r.carriers.put("G4", List.of());
            }
            if (r.severity != 0 && !r.has("G4")) {
                notes.add(d + ": ernst zonder G4-drager telt niet");
            }
            rows.put(d, r);
        }
        if (!problems.isEmpty()) {
            throw new RefusedException("priority_grounds.tsv (SM Step 2): " + String.join("; ", problems) + ". One row per "
                    + "admitted direction (cts_admission.tsv decision = admitted); G1–G4 hold the meaning or link IDs that "
                    + "carry each ground (— when absent); severity, duration and impact use only the scale words.");
        }
        Map<String, List<String>> members = new HashMap<>();
        admitted.forEach(d -> members.put(d, list(directions.getOrDefault(d, Map.of()).get("member_ids"))));
        List<List<String>> clusters = clusters(admitted, members, links);
        dropOwnClusterG1(rows, clusters, admitted, members, meanings, linkById, notes);
        Comparison comparison = compare(rows, clusters);
        Map<String, String> basis = new HashMap<>();
        List<String> texts = comparison.basis();
        for (int i = 0; i < clusters.size(); i++) {
            String text = texts.get(i);
            clusters.get(i).forEach(d -> basis.put(d, text));
        }
        List<String> head = List.of(priorityHeader.split("\t", -1));
        Map<String, Map<String, String>> old = Prompt1Tsv.byId(blocks.get("priority.tsv"), "direction_id");
        List<String> out = new ArrayList<>(List.of(priorityHeader));
        for (String d : admitted) {
            Map<String, String> r = new HashMap<>(old.getOrDefault(d, Map.of()));
            r.put("direction_id", d);
            r.put("priority_status", comparison.status().get(d));
            r.put("basis", basis.get(d));
            out.add(String.join("\t", head.stream().map(h -> {
                String v = r.get(h);
                return (v == null || v.isEmpty() ? Prompt1Tsv.EMPTY : v).replace("\t", " ");
            }).toList()));
        }
        blocks.put("priority.tsv", String.join("\n", out));
        List<String> dominant = admitted.stream().filter(d -> "dominant".equals(comparison.status().get(d))).toList();
        notes.add("prioriteit door de backend vergeleken: " + clusters.size() + " cluster(s), dominant " + String.join(", ", dominant));
        return notes;
    }

    /**
     * v09o (SM v0.154): G1 counts only with a carrier that reaches an admitted direction outside the own cluster: a
     * link with an end in another cluster's direction, or a meaning whose observation (or carrier observation) is one
     * of another cluster's members.
     */
    private static void dropOwnClusterG1(Map<String, Grounds> rows, List<List<String>> clusters, List<String> admitted,
                                         Map<String, List<String>> members, Map<String, Map<String, String>> meanings,
                                         Map<String, Map<String, String>> linkById, List<String> notes) {
        Map<String, String> owner = owners(admitted, members);
        for (List<String> ds : clusters) {
            Set<String> outside = new HashSet<>();
            admitted.stream().filter(d -> !ds.contains(d))
                    .forEach(d -> members.get(d).forEach(m -> outside.addAll(observationsOf(m, meanings))));
            for (String d : ds) {
                if (!rows.containsKey(d) || !rows.get(d).has("G1")) {
                    continue;
                }
                List<String> keep = new ArrayList<>();
                for (String c : rows.get(d).carriers.get("G1")) {
                    boolean ok;
                    if (linkById.containsKey(c)) {
                        Map<String, String> l = linkById.get(c);
                        ok = List.of(Objects.toString(l.get("from_meaning_id"), ""), Objects.toString(l.get("to_meaning_id"), ""))
                                .stream().anyMatch(e -> owner.containsKey(e) && !ds.contains(owner.get(e)));
                    } else {
                        ok = observationsOf(c, meanings).stream().anyMatch(o -> outside.contains(o));
                    }
                    if (ok) {
                        keep.add(c);
                    } else {
                        notes.add(d + ": G1 " + c + " vervallen (binnen de eigen cluster)");
                    }
                }
                rows.get(d).carriers.put("G1", keep);
            }
        }
    }

    private static Set<String> observationsOf(String meaning, Map<String, Map<String, String>> meanings) {
        Set<String> out = new HashSet<>();
        if (meanings.containsKey(meaning)) {
            out.add(meanings.get(meaning).get("observation_id"));
            out.addAll(Prompt1Tsv.commaList(meanings.get(meaning).get("carrier_observation_ids")));
        }
        return out;
    }

    /** IDs of a list cell split on commas, without blanks, "—" and "-" (Jan's {@code L} in backend_priority). */
    private static List<String> list(String cell) {
        return Prompt1Tsv.commaList(cell).stream().filter(x -> !x.equals("-")).toList();
    }

    /** The source value as a JSON object, or null (an empty value reads as {}). */
    private static JsonNode question(String value) {
        try {
            JsonNode node = MAPPER.readTree(value == null || value.isEmpty() ? "{}" : value);
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Python's {@code str(value)} for a JSON value; the fallback when it is absent. */
    private static String text(JsonNode node, String absent) {
        if (node == null) {
            return absent;
        }
        if (node.isNull()) {
            return "None";
        }
        if (node.isBoolean()) {
            return node.booleanValue() ? "True" : "False";
        }
        return node.isTextual() ? node.textValue() : node.toString();
    }
}
