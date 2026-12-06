package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1Priority.Comparison;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1Priority.Grounds;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnAnswers.RefusedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.*;

/**
 * SM Step 5 by the backend (Jan's daisy_preload.py v09l–v09t, SM v0.152–v0.156). The model writes the 7.1/7.2 rows of
 * a1_selection.tsv and, per FTF that two or more candidate IEs represent, whether each IE takes the changing part of
 * that FTF as its object or only as occasion (a1_object.tsv). The backend recomputes 7.2A (object coverage of the core
 * FTFs) and 7.2E (their Step 2 grounds), corrects the primary when one candidate wins ({@link #backendPrimary}), and
 * writes every 7.3 row (secondary / redundant, {@link #backendSecondary}).
 */
final class Prompt1Selection {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Prompt1Selection() {
    }

    /**
     * FTF → the candidate IEs that represent it (in IE order), for every FTF that two or more candidates represent; FTFs
     * in the order they first appear in ie_membership.tsv.
     */
    static Map<String, List<String>> sharedPairs(String membership, List<String> candidates, List<String> ies) {
        Map<String, List<String>> by = new LinkedHashMap<>();
        for (Map<String, String> r : Prompt1Tsv.rows(membership)) {
            if (candidates.contains(r.get("ie_ref"))) {
                List<String> v = by.computeIfAbsent(r.get("ftf_id"), f -> new ArrayList<>());
                if (!v.contains(r.get("ie_ref"))) {
                    v.add(r.get("ie_ref"));
                }
            }
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        by.forEach((f, v) -> {
            if (v.size() > 1) {
                List<String> sorted = new ArrayList<>(v);
                sorted.sort(Comparator.comparingInt(ie -> order(ies, ie)));
                out.put(f, sorted);
            }
        });
        return out;
    }

    /** One a1_object.tsv judgement: object or occasion, and its basis. */
    record Role(String role, String basis) {
    }

    /**
     * SM v0.152 7.3 (fixed rule): per non-primary candidate its finding and basis. A candidate with an FTF that no other
     * candidate represents is secondary; a candidate that is occasion for each of its FTFs while another candidate is
     * object there is redundant; every other candidate is secondary.
     *
     * @param reps  IE → the FTFs it represents
     * @param roles (FTF, IE) → its role
     */
    static Map<String, String[]> decideSecondary(String primary, List<String> candidates, Map<String, List<String>> reps,
                                                 Map<List<String>, Role> roles) {
        Map<String, String[]> out = new LinkedHashMap<>();
        for (String ie : candidates) {
            if (ie.equals(primary)) {
                continue;
            }
            List<String> mine = reps.getOrDefault(ie, List.of());
            java.util.function.Function<String, List<String>> others = f -> candidates.stream()
                    .filter(o -> !o.equals(ie) && reps.getOrDefault(o, List.of()).contains(f)).toList();
            List<String> own = mine.stream().filter(f -> others.apply(f).isEmpty()).toList();
            if (!own.isEmpty()) {
                out.put(ie, new String[]{"secondary", "eigen verbinding: " + String.join(", ", own) + " (geen andere kandidaat)"});
                continue;
            }
            boolean redundant = !mine.isEmpty() && mine.stream().allMatch(f -> "occasion".equals(role(roles, f, ie))
                    && others.apply(f).stream().anyMatch(o -> "object".equals(role(roles, f, o))));
            if (redundant) {
                List<String> parts = new ArrayList<>();
                for (String f : mine) {
                    parts.add(f + ": object bij " + String.join(", ", others.apply(f).stream()
                            .filter(o -> "object".equals(role(roles, f, o))).toList()) + "; bij " + ie + " alleen aanleiding");
                }
                out.put(ie, new String[]{"redundant", String.join("; ", parts)});
            } else {
                List<String> objects = mine.stream().filter(f -> "object".equals(role(roles, f, ie))).toList();
                out.put(ie, new String[]{"secondary", objects.isEmpty()
                        ? "geen andere kandidaat neemt het veranderende deel als object"
                        : String.join("; ", objects.stream().map(f -> f + ": object (" + roles.get(List.of(f, ie)).basis() + ")").toList())});
            }
        }
        return out;
    }

    private static String role(Map<List<String>, Role> roles, String ftf, String ie) {
        Role r = roles.get(List.of(ftf, ie));
        return r == null ? "" : r.role();
    }

    /**
     * v09m: per shared FTF its closed CTS tension_basis (meanings and links) with their literal excerpts; for a short
     * answer also the question it confirms. One line per FTF.
     */
    static List<String> changingParts(Map<String, List<String>> pairs, Map<String, String> files) {
        if (pairs.isEmpty()) {
            return List.of();
        }
        Map<String, Map<String, String>> admission = Prompt1Tsv.byId(files.get("cts_admission.tsv"), "direction_id");
        Map<String, Map<String, String>> meanings = Prompt1Tsv.byId(files.get("meanings.tsv"), "meaning_id");
        Map<String, Map<String, String>> links = Prompt1Tsv.byId(files.get("links.tsv"), "link_id");
        Map<String, Map<String, String>> observations = Prompt1Tsv.byId(files.get("observations.tsv"), "observation_id");
        List<String> out = new ArrayList<>();
        for (String f : pairs.keySet()) {
            Map<String, String> a = admission.get(Prompt1Tsv.directionOf(f));
            List<String> items = new ArrayList<>();
            for (String x : Prompt1Tsv.commaList(a == null ? null : a.get("tension_basis"))) {
                if (meanings.containsKey(x)) {
                    Map<String, String> o = observations.getOrDefault(meanings.get(x).get("observation_id"), Map.of());
                    String question = "";
                    if (Prompt1CellCheck.shortAnswer(o)) {
                        question = " (vraag: " + questionOf(o) + ")";
                    }
                    items.add(x + " \"" + meanings.get(x).get("source_excerpt") + "\"" + question);
                } else if (links.containsKey(x)) {
                    items.add(x + " \"" + links.get(x).get("source_excerpt") + "\"");
                }
            }
            String type = a == null ? Prompt1Tsv.EMPTY : a.getOrDefault("tension_type", Prompt1Tsv.EMPTY);
            out.add(f + " (" + type + "): " + (items.isEmpty() ? Prompt1Tsv.EMPTY : String.join("; ", items)));
        }
        return out;
    }

    private static String questionOf(Map<String, String> observation) {
        try {
            JsonNode q = MAPPER.readTree(observation.get("source_value")).get("question");
            return q == null ? "" : q.isNull() ? "None" : q.isTextual() ? q.textValue() : q.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** All dominant FTFs represented by a primary-eligible candidate, and the core FTF(s) among them. */
    record Core(List<String> all, List<String> core) {
    }

    /** IE → its represented dominant FTFs, for the primary-eligible candidates of a1_ie_candidates.tsv. */
    static Map<String, List<String>> eligible(String candidates) {
        Map<String, List<String>> dom = new LinkedHashMap<>();
        for (Map<String, String> r : Prompt1Tsv.rows(candidates)) {
            if ("yes".equals(r.getOrDefault("primary_eligible", "").strip())) {
                dom.put(r.get("ie_ref"), list(r.get("represented_dominant_ftf_ids")));
            }
        }
        return dom;
    }

    /**
     * v09t (SM v0.156 7.2A): the core = the dominant FTF(s) with the strongest own grounds by the Step 2 order (the
     * comparison with one FTF per cluster, on the grounds the model recorded).
     */
    static Core dominantCore(Map<String, List<String>> dom, String priorityGrounds) {
        TreeSet<String> sorted = new TreeSet<>();
        dom.values().forEach(sorted::addAll);
        List<String> all = new ArrayList<>(sorted);
        if (all.size() <= 1) {
            return new Core(all, all);
        }
        Map<String, Map<String, String>> grounds = Prompt1Tsv.byId(priorityGrounds, "direction_id");
        Map<String, Grounds> rows = new HashMap<>();
        all.forEach(f -> rows.put(f, Prompt1Priority.recorded(grounds.get(Prompt1Tsv.directionOf(f)))));
        Comparison c = Prompt1Priority.compare(rows, all.stream().map(f -> List.of(f)).toList());
        return new Core(all, all.stream().filter(f -> "dominant".equals(c.status().get(f))).toList());
    }

    /**
     * v09r/v09t (SM v0.155–v0.156 7.2A/E, fixed rule), only when candidates are primary-eligible (not for a partial fit,
     * 7.1). 7.2A: only the core FTF(s) count; a core FTF counts for a candidate only where that candidate is object in
     * a1_object.tsv, where it is the only candidate representing it, or where no candidate is object (a missing row
     * counts as object). A strict subset of another candidate's coverage drops out. 7.2E: when the remaining candidates
     * cover different FTFs, their FTFs are compared by the Step 2 order. One winner: the backend writes 7.2A/7.2E and
     * corrects 7.2D if needed. Several: the model's 7.2B choice stands when it is one of them, otherwise refused.
     * Rewrites a1_selection.tsv in the blocks. Returns the notes.
     */
    static List<String> backendPrimary(Map<String, String> blocks, Map<String, String> files, List<String> ies) {
        Map<String, List<String>> dom = eligible(files.get("a1_ie_candidates.tsv"));
        if (dom.isEmpty()) {
            return List.of();
        }
        List<String> elig = new ArrayList<>(dom.keySet());
        elig.sort(Comparator.comparingInt(ie -> order(ies, ie)));
        Core core = dominantCore(dom, files.get("priority_grounds.tsv"));
        if (elig.stream().anyMatch(ie -> dom.get(ie).stream().anyMatch(f -> core.core().contains(f)))) {
            elig.forEach(ie -> dom.put(ie, dom.get(ie).stream().filter(f -> core.core().contains(f)).toList()));
        }
        Map<List<String>, String> roles = new HashMap<>();
        for (Map<String, String> r : stripped(blocks.get("a1_object.tsv"))) {
            roles.put(List.of(r.getOrDefault("ftf_id", ""), r.getOrDefault("ie_ref", "")), r.getOrDefault("role", "").toLowerCase(Locale.ROOT));
        }
        Map<String, List<String>> cov = new LinkedHashMap<>();
        for (String ie : elig) {
            List<String> c = new ArrayList<>();
            for (String f : dom.get(ie)) {
                List<String> reps = elig.stream().filter(o -> dom.get(o).contains(f)).toList();
                List<String> objects = reps.stream().filter(o -> !"occasion".equals(roles.getOrDefault(List.of(f, o), "object"))).toList();
                if (reps.size() == 1 || objects.contains(ie) || objects.isEmpty()) {
                    c.add(f);
                }
            }
            cov.put(ie, c);
        }
        List<String> top = elig.stream().filter(ie -> !cov.get(ie).isEmpty() && elig.stream()
                .noneMatch(o -> strictSubset(cov.get(ie), cov.get(o)))).toList();
        if (top.isEmpty()) {
            top = elig;
        }
        List<String> rows = new ArrayList<>();
        for (String ie : elig) {
            List<String> occasion = dom.get(ie).stream().filter(f -> !cov.get(ie).contains(f)).toList();
            String text = "object-dekking kern-FTF: " + (cov.get(ie).isEmpty() ? "geen" : String.join(", ", cov.get(ie)))
                    + (occasion.isEmpty() ? "" : "; alleen aanleiding bij " + String.join(", ", occasion))
                    + (core.core().equals(core.all()) ? "" : " (kern: " + String.join(", ", core.core()) + ")");
            rows.add("7.2A\t" + ie + "\t" + (top.contains(ie) ? "object_coverage" : "strict_subset") + "\t" + text);
        }
        List<String> eRows = new ArrayList<>();
        Set<Set<String>> coverages = new HashSet<>();
        top.forEach(ie -> coverages.add(new HashSet<>(cov.get(ie))));
        if (top.size() > 1 && coverages.size() > 1) {  // 7.2E: different dominant FTFs
            Map<String, Map<String, String>> grounds = Prompt1Tsv.byId(files.get("priority_grounds.tsv"), "direction_id");
            Map<String, Grounds> recorded = new HashMap<>();
            List<List<String>> clusters = new ArrayList<>();
            for (int k = 0; k < top.size(); k++) {
                List<String> cluster = new ArrayList<>();
                for (String f : cov.get(top.get(k))) {
                    String d = Prompt1Tsv.directionOf(f);
                    String key = k + ":" + d;
                    recorded.put(key, Prompt1Priority.recorded(grounds.get(d)));
                    cluster.add(key);
                }
                clusters.add(cluster);
            }
            Comparison c = Prompt1Priority.compare(recorded, clusters);
            List<String> win = new ArrayList<>();
            for (int k = 0; k < top.size(); k++) {
                if ("dominant".equals(c.status().get(clusters.get(k).get(0)))) {
                    win.add(top.get(k));
                }
            }
            for (int k = 0; k < top.size(); k++) {
                String ie = top.get(k);
                String finding = win.contains(ie) && win.size() < top.size() ? "stronger_grounds" : win.contains(ie) ? "equal" : "weaker_grounds";
                eRows.add("7.2E\t" + ie + "\t" + finding + "\t" + String.join(", ", cov.get(ie)) + ": " + c.grounds().get(k)
                        + "; " + c.how().get(k).replace("\t", " "));
            }
            top = win;
        }
        List<String> selection = Prompt1TurnAnswers.stripNewlines(blocks.get("a1_selection.tsv")).lines().toList();
        List<String> body = new ArrayList<>(selection.subList(1, selection.size()).stream().filter(l -> !l.isBlank()).toList());
        List<String> primaries = new ArrayList<>();
        for (String l : body) {
            String[] c = l.split("\t", -1);
            if (l.startsWith("7.2D") && c.length > 2 && "primary".equals(c[2].strip())) {
                primaries.add(c[1].strip());
            }
        }
        if (primaries.size() != 1) {
            return List.of();  // the check after it reports a missing or double primary
        }
        String p = primaries.get(0);
        List<String> notes = new ArrayList<>();
        if (top.size() == 1 && !p.equals(top.get(0))) {
            String w = top.get(0);
            String basis = "7.2A/E door de backend (SM v0.156): " + w + " heeft de sterkste object-dekking van de kern-FTF('s) ("
                    + String.join(", ", cov.get(w)) + "); de keuze van het model (" + p + ") is gecorrigeerd.";
            body = new ArrayList<>(body.stream().filter(l -> !startsWithAny(l, "7.2A", "7.2B", "7.2C", "7.2D", "7.2E")).toList());
            body.addAll(rows);
            body.addAll(eRows);
            body.add("7.2D\t" + w + "\tprimary\t" + basis);
            notes.add("7.2A/E door de backend: primair " + w + " in plaats van " + p);
        } else if (!top.contains(p)) {
            List<String> coverage = elig.stream().map(ie -> ie + ": " + (cov.get(ie).isEmpty() ? "none" : String.join(", ", cov.get(ie)))).toList();
            throw new RefusedException("a1_selection.tsv (SM v0.156, 7.2A/E): the primary must be one of " + String.join(", ", top)
                    + " (object coverage: " + String.join("; ", coverage) + "). Choose among them by 7.2B and write the 7.2D row again.");
        } else {
            List<String> keep = body.stream().filter(l -> !startsWithAny(l, "7.2A", "7.2E")).toList();
            int i = 0;
            while (i < keep.size() && !startsWithAny(keep.get(i), "7.2B", "7.2C", "7.2D")) {
                i++;
            }
            body = new ArrayList<>(keep.subList(0, i));
            body.addAll(rows);
            body.addAll(eRows);
            body.addAll(keep.subList(i, keep.size()));
            List<String> equal = top.stream().filter(x -> !x.equals(p)).toList();
            notes.add("7.2A/E door de backend: " + p + " blijft primair"
                    + (top.size() > 1 ? " (gelijk met " + String.join(", ", equal) + "; 7.2B van het model)" : ""));
        }
        List<String> out = new ArrayList<>(List.of(selection.get(0)));
        out.addAll(body);
        blocks.put("a1_selection.tsv", String.join("\n", out));
        return notes;
    }

    /**
     * v09l (SM v0.152): reads a1_object.tsv (object / occasion per shared FTF × candidate IE; one row each, else refused)
     * and writes the 7.3 rows of a1_selection.tsv by {@link #decideSecondary}; the 7.1/7.2 rows stay. a1_object.tsv is
     * rewritten in the order of the shared pairs. Returns the notes.
     */
    static List<String> backendSecondary(Map<String, String> blocks, Map<String, String> files, List<String> ies,
                                         Map<String, String> headers) {
        List<String> primaries = stripped(blocks.get("a1_selection.tsv")).stream()
                .filter(r -> r.getOrDefault("step", "").startsWith("7.2D") && "primary".equals(r.getOrDefault("finding", "")))
                .map(r -> r.get("ie_ref")).toList();
        if (primaries.size() != 1) {
            return List.of();
        }
        String primary = primaries.get(0);
        List<String> candidates = new ArrayList<>(Prompt1Tsv.rows(files.get("a1_ie_candidates.tsv")).stream()
                .map(r -> r.get("ie_ref")).toList());
        if (!candidates.contains(primary)) {
            candidates.add(primary);  // a partial-fit primary
        }
        String membership = files.get("ie_membership.tsv");
        Map<String, List<String>> reps = new LinkedHashMap<>();
        for (Map<String, String> r : Prompt1Tsv.rows(membership)) {
            if (candidates.contains(r.get("ie_ref"))) {
                List<String> v = reps.computeIfAbsent(r.get("ie_ref"), ie -> new ArrayList<>());
                if (!v.contains(r.get("ftf_id"))) {
                    v.add(r.get("ftf_id"));
                }
            }
        }
        Map<String, List<String>> pairs = sharedPairs(membership, candidates, ies);
        Set<List<String>> need = new HashSet<>();
        pairs.forEach((f, v) -> v.forEach(ie -> need.add(List.of(f, ie))));
        Map<List<String>, Role> roles = new HashMap<>();
        List<String> bad = new ArrayList<>();
        List<String> extra = new ArrayList<>();
        for (Map<String, String> r : stripped(blocks.get("a1_object.tsv"))) {
            List<String> k = List.of(r.getOrDefault("ftf_id", ""), r.getOrDefault("ie_ref", ""));
            if (!need.contains(k)) {
                extra.add(String.join(" × ", k));
                continue;
            }
            String role = r.getOrDefault("role", "").toLowerCase(Locale.ROOT);
            if (!role.equals("object") && !role.equals("occasion")) {
                bad.add(String.join(" × ", k) + ": role '" + r.get("role") + "' (use object or occasion)");
                continue;
            }
            roles.put(k, new Role(role, r.getOrDefault("basis", Prompt1Tsv.EMPTY)));
        }
        List<String> lost = need.stream().filter(k -> !roles.containsKey(k)).map(k -> String.join(" × ", k)).sorted().toList();
        if (!bad.isEmpty() || !lost.isEmpty()) {
            List<String> problems = new ArrayList<>(bad);
            if (!lost.isEmpty()) {
                problems.add("no row for " + String.join(", ", lost));
            }
            throw new RefusedException("a1_object.tsv (SM 7.3): " + String.join("; ", problems)
                    + ". Write one row per shared FTF × candidate IE: role = object or occasion.");
        }
        Map<String, String[]> decided = decideSecondary(primary, candidates, reps, roles);
        List<String> ordered = new ArrayList<>(decided.keySet());
        ordered.sort(Comparator.comparingInt(ie -> order(ies, ie)));
        List<String> out = new ArrayList<>(List.of(headers.get("a1_selection.tsv")));
        List<String> lines = Prompt1TurnAnswers.stripNewlines(blocks.get("a1_selection.tsv")).lines().toList();
        lines.subList(1, lines.size()).stream().filter(l -> !l.isBlank() && !l.startsWith("7.3")).forEach(out::add);
        ordered.forEach(ie -> out.add("7.3\t" + ie + "\t" + decided.get(ie)[0] + "\t" + decided.get(ie)[1]));
        blocks.put("a1_selection.tsv", String.join("\n", out));
        List<String> objectRows = new ArrayList<>(List.of(headers.get("a1_object.tsv")));
        pairs.forEach((f, v) -> v.forEach(ie -> objectRows.add(f + "\t" + ie + "\t" + roles.get(List.of(f, ie)).role() + "\t"
                + roles.get(List.of(f, ie)).basis())));
        blocks.put("a1_object.tsv", String.join("\n", objectRows));
        List<String> notes = new ArrayList<>();
        notes.add("7.3 door de backend: " + (ordered.isEmpty() ? "geen andere kandidaten"
                : String.join(", ", ordered.stream().map(ie -> ie + " " + decided.get(ie)[0]).toList())));
        if (!extra.isEmpty()) {
            notes.add("a1_object.tsv: regels buiten de gedeelde paren genegeerd: " + String.join(", ", extra));
        }
        return notes;
    }

    private static boolean strictSubset(List<String> a, List<String> b) {
        Set<String> x = new HashSet<>(a);
        Set<String> y = new HashSet<>(b);
        return y.containsAll(x) && y.size() > x.size();
    }

    private static boolean startsWithAny(String line, String... prefixes) {
        return Arrays.stream(prefixes).anyMatch(p -> line.startsWith(p));
    }

    private static int order(List<String> ies, String ie) {
        int i = ies.indexOf(ie);
        return i < 0 ? 99 : i;
    }

    private static List<String> list(String cell) {
        return Prompt1Tsv.commaList(cell).stream().filter(x -> !x.equals("-")).toList();
    }

    /** Rows with stripped values, missing cells as "—" (Jan's {@code tsv_rows}). */
    private static List<Map<String, String>> stripped(String text) {
        List<Map<String, String>> out = new ArrayList<>();
        List<String> lines = Prompt1TurnAnswers.stripNewlines(Objects.toString(text, "")).lines().filter(l -> !l.isBlank()).toList();
        if (lines.isEmpty()) {
            return out;
        }
        String[] head = lines.get(0).split("\t", -1);
        for (String line : lines.subList(1, lines.size())) {
            String[] cells = line.split("\t", -1);
            Map<String, String> r = new LinkedHashMap<>();
            for (int i = 0; i < head.length; i++) {
                r.put(head[i], i < cells.length ? cells[i].strip() : Prompt1Tsv.EMPTY);
            }
            out.add(r);
        }
        return out;
    }
}
