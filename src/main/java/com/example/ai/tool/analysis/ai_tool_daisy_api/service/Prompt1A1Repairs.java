package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The fixed rules of the A1 ingest that Jan added after backend v07 (daisy_preload.py v08a–v09q): columns and rows that
 * follow from a fixed rule are written by the backend instead of being refused, so a slip in them no longer costs a
 * correction turn. No rule here makes a judgement. Called from {@link Prompt1TurnAnswers} in Jan's order:
 * {@link #repairLinkFormat} (v09y) first, {@link #dedupeGrouping} and {@link #fillA1Fixed} after the format repairs,
 * {@link #completeThreadLinks} before Step 2,
 * {@link #dropUnconnectedDominantContext} after it.
 */
final class Prompt1A1Repairs {

    private static final int FLAGS = Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern WORD4 = Pattern.compile("[a-zà-ÿ]{4,}");
    private static final Pattern SPEAKS_OF_COMPLAINT = Pattern.compile("\\b(klacht\\w*|last)\\b", FLAGS);
    private static final Pattern DE_KLACHTEN = Pattern.compile("\\b(?:deze|de) klachten\\b", FLAGS | Pattern.CASE_INSENSITIVE);
    private static final Pattern LINK_ID = Pattern.compile("L\\d+");
    private static final Pattern NON_SPACE = Pattern.compile("\\S+", FLAGS);
    private static final Pattern SPACES = Pattern.compile("\\s+", FLAGS);
    /** Words of a complaint quote that never name the complaint itself (Jan's {@code gen}). */
    private static final Set<String> GENERIC = Set.of("klacht", "klachten", "last", "pijn", "probleem", "problemen", "deze", "mijn");

    private static final Pattern VRAAGSTRUCTUUR = Pattern.compile("vraag\\s*structuur", Pattern.CASE_INSENSITIVE);
    private static final Pattern ID_SEPARATOR = Pattern.compile("[,;]");

    private Prompt1A1Repairs() {
    }

    /**
     * v09y (Jan's {@code repair_link_format}): two fixed link repairs in the A1 answer, no judgement, run before every
     * other A1 repair. (1) A link whose from_meaning_id lists several meanings ("M069,M070") becomes one link per
     * meaning with the same to_meaning_id, relation, observation, excerpt and scope (SM 3.2: the QUESTION_STRUCTURE link
     * carries every meaning of the follow-up answer); the first keeps the link_id, the others get the next free link
     * numbers. Only when every listed meaning exists and belongs to the link's own observation_id; otherwise the link
     * stays as it is and the checks refuse it. (2) A scope that says "vraagstructuur" is read as question_structure.
     * links.tsv is rewritten on its header only when something changed. Returns the notes.
     */
    static List<String> repairLinkFormat(Map<String, String> blocks, String linksHeader) {
        if (!blocks.containsKey("links.tsv") || !blocks.containsKey("meanings.tsv")) {
            return List.of();
        }
        List<String> head = List.of(linksHeader.split("\t", -1));
        Map<String, String> observationOf = new HashMap<>();
        Prompt1Tsv.rows(blocks.get("meanings.tsv")).forEach(m -> observationOf.put(
                Objects.toString(m.get("meaning_id"), "").strip(), Objects.toString(m.get("observation_id"), "").strip()));
        List<Map<String, String>> links = Prompt1Tsv.rows(blocks.get("links.tsv"));
        int next = links.stream().map(l -> Objects.toString(l.get("link_id"), "").strip())
                .filter(id -> LINK_ID.matcher(id).matches())
                .mapToInt(id -> Integer.parseInt(id.substring(1))).max().orElse(0) + 1;
        List<Map<String, String>> out = new ArrayList<>();
        List<String> split = new ArrayList<>();
        List<String> scoped = new ArrayList<>();
        for (Map<String, String> l : links) {
            String scope = Objects.toString(l.get("scope"), "");
            if (VRAAGSTRUCTUUR.matcher(scope).find() && !scope.toLowerCase(Locale.ROOT).contains("question_structure")) {
                l.put("scope", VRAAGSTRUCTUUR.matcher(scope).replaceAll("question_structure"));
                scoped.add(l.get("link_id"));
            }
            List<String> ids = Arrays.stream(ID_SEPARATOR.split(Objects.toString(l.get("from_meaning_id"), "")))
                    .map(x -> x.strip()).filter(x -> !x.isEmpty()).toList();
            String observation = Objects.toString(l.get("observation_id"), "").strip();
            if (ids.size() > 1 && ids.stream().allMatch(x -> observation.equals(observationOf.get(x)))) {
                for (int i = 0; i < ids.size(); i++) {
                    Map<String, String> part = new LinkedHashMap<>(l);
                    part.put("from_meaning_id", ids.get(i));
                    if (i > 0) {
                        part.put("link_id", String.format("L%03d", next++));
                    }
                    out.add(part);
                }
                split.add(l.get("link_id") + " (" + ids.size() + " betekenissen)");
                continue;
            }
            out.add(l);
        }
        if (split.isEmpty() && scoped.isEmpty()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>(List.of(linksHeader));
        out.forEach(r -> lines.add(String.join("\t", head.stream().map(h -> orEmpty(r.get(h))).toList())));
        blocks.put("links.tsv", String.join("\n", lines) + "\n");
        List<String> notes = new ArrayList<>();
        if (!split.isEmpty()) {
            notes.add("link met meerdere from_meaning_id's gesplitst in één link per betekenis (backend): " + String.join(", ", split));
        }
        if (!scoped.isEmpty()) {
            notes.add("scope 'vraagstructuur' gelezen als question_structure (backend): " + String.join(", ", scoped));
        }
        return notes;
    }

    /**
     * v09q: one grouping row per direction × meaning. A duplicate row is dropped; when the duplicate is the member row
     * and the first one is not, the member row takes the first one's place. Returns the notes.
     */
    static List<String> dedupeGrouping(Map<String, String> blocks) {
        List<String> lines = Prompt1TurnAnswers.stripNewlines(blocks.get("grouping.tsv")).lines().toList();
        List<String> head = List.of(lines.get(0).split("\t", -1));
        int decision = head.indexOf("decision");
        Map<List<String>, Integer> seen = new HashMap<>();
        List<String> out = new ArrayList<>(List.of(lines.get(0)));
        List<String> duplicates = new ArrayList<>();
        for (String line : lines.subList(1, lines.size())) {
            Map<String, String> row = zip(head, line);
            String direction = row.get("direction_id");
            String meaning = row.get("meaning_id");
            if (direction == null || meaning == null) {
                throw new IllegalStateException("grouping.tsv: row without direction_id or meaning_id");
            }
            List<String> key = List.of(direction, meaning);
            if (seen.containsKey(key)) {
                duplicates.add(direction + "×" + meaning);
                String[] first = out.get(seen.get(key)).split("\t", -1);
                if ("member".equals(row.get("decision")) && !(decision >= 0 && decision < first.length
                        && "member".equals(first[decision]))) {
                    out.set(seen.get(key), line);
                }
                continue;
            }
            seen.put(key, out.size());
            out.add(line);
        }
        if (duplicates.isEmpty()) {
            return List.of();
        }
        blocks.put("grouping.tsv", String.join("\n", out) + "\n");
        return List.of("grouping.tsv: dubbele regel per richting × betekenis samengevoegd (member blijft): "
                + String.join(", ", duplicates));
    }

    /**
     * v08d: the A1 columns that follow from fixed rules: function_basis (cts_admission.tsv) = the member_ids of the
     * direction; canon_locators (priority.tsv) = the Step 2 keys; basis_type (directions.tsv) = single_contribution for
     * one member, otherwise the one ground of its member rows other than single_contribution (left as written when the
     * member rows carry more than one). Runs after the member_ids are synchronised. Returns the notes.
     */
    static List<String> fillA1Fixed(Map<String, String> blocks) {
        Map<String, Map<String, String>> directions = Prompt1Tsv.byId(blocks.get("directions.tsv"), "direction_id");
        List<Map<String, String>> grouping = Prompt1Tsv.rows(blocks.get("grouping.tsv"));
        List<String> functionBasis = rewrite(blocks, "cts_admission.tsv", "function_basis",
                row -> directions.containsKey(row.get("direction_id"))
                        ? orEmpty(String.join(",", Prompt1Tsv.commaList(directions.get(row.get("direction_id")).get("member_ids"))))
                        : null);
        List<String> locators = rewrite(blocks, "priority.tsv", "canon_locators",
                row -> String.join(",", Prompt1TurnMessages.A1_STEP2_KEYS));
        List<String> basisType = rewrite(blocks, "directions.tsv", "basis_type", row -> {
            List<Map<String, String>> members = grouping.stream()
                    .filter(g -> Objects.equals(g.get("direction_id"), row.get("direction_id"))
                            && "member".equals(g.getOrDefault("decision", "").strip()))
                    .toList();
            if (members.size() == 1) {
                return "single_contribution";
            }
            Set<String> grounds = new HashSet<>();
            members.forEach(g -> grounds.add(g.getOrDefault("ground", "").strip()));
            grounds.removeAll(Set.of("single_contribution", ""));
            return grounds.size() == 1 ? grounds.iterator().next() : null;
        });
        List<String> notes = new ArrayList<>();
        if (!functionBasis.isEmpty()) {
            notes.add("function_basis gelijkgemaakt aan de leden: " + String.join(", ", functionBasis));
        }
        if (!basisType.isEmpty()) {
            notes.add("basis_type afgeleid uit de groepering: " + String.join(", ", basisType));
        }
        if (locators.stream().anyMatch(id -> !id.isEmpty())) {
            notes.add("canon_locators door de backend gezet");
        }
        return notes;
    }

    /**
     * Sets one column of every complete row to the value the rule gives (null = leave it). Returns the first cells of
     * the rows whose old value was filled in and differs (a "—" or empty value is filled without a note).
     */
    private static List<String> rewrite(Map<String, String> blocks, String name, String column,
                                        Function<Map<String, String>, String> valueOf) {
        List<String> lines = new ArrayList<>(Prompt1TurnAnswers.stripNewlines(blocks.get(name)).lines().toList());
        List<String> head = List.of(lines.get(0).split("\t", -1));
        int i = head.indexOf(column);
        if (i < 0) {
            return List.of();
        }
        List<String> changed = new ArrayList<>();
        for (int n = 1; n < lines.size(); n++) {
            String[] cells = lines.get(n).split("\t", -1);
            if (cells.length != head.size()) {
                continue;
            }
            String value = valueOf.apply(zip(head, lines.get(n)));
            if (value != null && !value.equals(cells[i])) {
                if (!cells[i].strip().isEmpty() && !Prompt1Tsv.EMPTY.equals(cells[i].strip())) {
                    changed.add(cells[0]);
                }
                cells[i] = value;
                lines.set(n, String.join("\t", cells));
            }
        }
        blocks.put(name, String.join("\n", lines));
        return changed;
    }

    /**
     * v09q (SM v0.154, 3.2 COMPLAINT THREAD): for each complaint_thread.tsv row, every meaning of a listed answer whose
     * excerpt speaks of the complaint (klacht…, last, or a word of the complaint's own name in the quotes) gets the link
     * to the anchor when the model did not record it: relation qualifies, scope complaint_thread, excerpt "deze klachten"
     * / "de klachten" when its observation or excerpt holds it, otherwise the meaning's excerpt. Returns the notes.
     */
    static List<String> completeThreadLinks(Map<String, String> blocks, String observations, String linksHeader) {
        List<Map<String, String>> thread = threadRows(blocks.get("complaint_thread.tsv"));
        if (thread.isEmpty()) {
            return List.of();
        }
        Map<String, String> texts = new HashMap<>();
        Prompt1Tsv.rows(observations).forEach(o -> texts.put(o.get("observation_id"), Prompt1TurnInventory.fullText(o)));
        List<String> head = List.of(linksHeader.split("\t", -1));
        List<Map<String, String>> links = new ArrayList<>(Prompt1Tsv.rows(blocks.get("links.tsv")));
        int next = links.stream().map(l -> l.get("link_id")).filter(id -> id != null && LINK_ID.matcher(id).matches())
                .mapToInt(id -> Integer.parseInt(id.substring(1))).max().orElse(0) + 1;
        List<Map<String, String>> meanings = Prompt1Tsv.rows(blocks.get("meanings.tsv"));
        List<String> added = new ArrayList<>();
        for (Map<String, String> t : thread) {
            String anchor = t.getOrDefault("anchor_meaning_id", "");
            Set<String> nameWords = nameWords(t.get("name_quote"), t.get("anchor_quote"));
            List<String> answers = Prompt1Tsv.commaList(t.get("observation_ids"));
            for (Map<String, String> m : meanings) {
                String observation = m.get("observation_id");
                if (!answers.contains(observation) || Objects.equals(m.get("meaning_id"), anchor)) {
                    continue;
                }
                String excerpt = m.getOrDefault("source_excerpt", "");
                String lower = excerpt.toLowerCase(Locale.ROOT);
                boolean speaks = SPEAKS_OF_COMPLAINT.matcher(lower).find() || words(lower).stream()
                        .anyMatch(w -> nameWords.stream().anyMatch(n -> w.startsWith(n) || n.startsWith(w)));
                boolean linked = links.stream().anyMatch(l -> Objects.equals(l.get("from_meaning_id"), m.get("meaning_id"))
                        && Objects.equals(l.get("to_meaning_id"), anchor)
                        && Objects.toString(l.get("scope"), "").contains("complaint_thread"));
                if (!speaks || linked) {
                    continue;
                }
                String quote = firstMatch(DE_KLACHTEN, texts.getOrDefault(observation, ""));
                if (quote == null) {
                    quote = firstMatch(DE_KLACHTEN, excerpt);
                }
                Map<String, String> link = new HashMap<>();
                link.put("link_id", String.format("L%03d", next++));
                link.put("from_meaning_id", m.get("meaning_id"));
                link.put("to_meaning_id", anchor);
                link.put("relation_type", "qualifies");
                link.put("observation_id", observation);
                link.put("source_excerpt", quote == null ? excerpt : quote);
                link.put("scope", "complaint_thread");
                links.add(link);
                added.add(link.get("link_id") + " " + m.get("meaning_id") + "→" + anchor);
            }
        }
        if (added.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(List.of(linksHeader));
        for (Map<String, String> l : links) {
            out.add(String.join("\t", head.stream().map(h -> orEmpty(l.get(h))).toList()));
        }
        blocks.put("links.tsv", String.join("\n", out) + "\n");
        return List.of("klachtdraad: ontbrekende link(s) door de backend aangevuld: " + String.join(", ", added));
    }

    /** The first match of the pattern in the text, or null. */
    private static String firstMatch(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group() : null;
    }

    /**
     * The words of the complaint's own name: words of four letters or more of the name quote and the anchor quote that
     * share a beginning (one starts with the other) and are not generic complaint words; from both quotes.
     */
    static Set<String> nameWords(String nameQuote, String anchorQuote) {
        Set<String> name = words(Objects.toString(nameQuote, "").toLowerCase(Locale.ROOT));
        Set<String> anchor = words(Objects.toString(anchorQuote, "").toLowerCase(Locale.ROOT));
        Set<String> out = new HashSet<>();
        for (String w : name) {
            for (String v : anchor) {
                if (!GENERIC.contains(w) && !GENERIC.contains(v) && (w.startsWith(v) || v.startsWith(w))) {
                    out.add(w);
                    out.add(v);
                }
            }
        }
        return out;
    }

    private static Set<String> words(String lowerText) {
        Set<String> out = new HashSet<>();
        Matcher m = WORD4.matcher(lowerText);
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    /** complaint_thread.tsv rows with stripped values, missing cells as "—" (Jan's {@code tsv_rows}). */
    private static List<Map<String, String>> threadRows(String text) {
        List<Map<String, String>> out = new ArrayList<>();
        for (Map<String, String> row : Prompt1Tsv.rows(text)) {
            Map<String, String> stripped = new LinkedHashMap<>();
            row.forEach((k, v) -> stripped.put(k, v.strip()));
            out.add(stripped);
        }
        return out;
    }

    /**
     * v05d, v09g: for each dominant direction (priority.tsv), every meaning in its context_ids (directions.tsv) or
     * context_meaning_ids (priority.tsv) must be connected: joined by a link to a member or to a connected context
     * meaning, or in the observation of one of them (a fixed point over chains, no judgement). Returns "FD_x: Mnnn" for
     * each one that is not.
     */
    static List<String> unconnectedDominantContext(Map<String, String> blocks) {
        Map<String, Map<String, String>> meanings = Prompt1Tsv.byId(blocks.get("meanings.tsv"), "meaning_id");
        Map<String, Map<String, String>> directions = Prompt1Tsv.byId(blocks.get("directions.tsv"), "direction_id");
        List<Map<String, String>> links = Prompt1Tsv.rows(blocks.get("links.tsv"));
        List<String> bad = new ArrayList<>();
        for (Map<String, String> p : Prompt1Tsv.rows(blocks.get("priority.tsv"))) {
            if (!"dominant".equals(p.getOrDefault("priority_status", "").strip()) || !directions.containsKey(p.get("direction_id"))) {
                continue;
            }
            Map<String, String> d = directions.get(p.get("direction_id"));
            Set<String> connected = new HashSet<>(Prompt1Tsv.commaList(d.get("member_ids")));
            LinkedHashSet<String> context = new LinkedHashSet<>(Prompt1Tsv.commaList(d.get("context_ids")));
            context.addAll(Prompt1Tsv.commaList(p.get("context_meaning_ids")));
            boolean grew = true;
            while (grew) {
                grew = false;
                Set<String> observations = new HashSet<>();
                connected.stream().filter(m -> meanings.containsKey(m))
                        .forEach(m -> observations.add(meanings.get(m).get("observation_id")));
                for (String m : context) {
                    if (connected.contains(m)) {
                        continue;
                    }
                    boolean sameObservation = observations.contains(meanings.getOrDefault(m, Map.of()).get("observation_id"));
                    boolean linked = links.stream().anyMatch(l -> {
                        String from = l.get("from_meaning_id");
                        String to = l.get("to_meaning_id");
                        return (m.equals(from) && !m.equals(to) && connected.contains(to))
                                || (m.equals(to) && !m.equals(from) && connected.contains(from));
                    });
                    if (sameObservation || linked) {
                        connected.add(m);
                        grew = true;
                    }
                }
            }
            context.stream().filter(m -> !connected.contains(m)).forEach(m -> bad.add(p.get("direction_id") + ": " + m));
        }
        return bad;
    }

    /**
     * v09q: a context meaning of a dominant direction without its connection ({@link #unconnectedDominantContext}) is
     * removed from context_ids (directions.tsv) and context_meaning_ids (priority.tsv) instead of refused; the meaning
     * itself stays. Both files are rewritten row by row on their header (a short row is padded with "—"). Returns the notes.
     */
    static List<String> dropUnconnectedDominantContext(Map<String, String> blocks) {
        List<String> bad = unconnectedDominantContext(blocks);
        if (bad.isEmpty()) {
            return List.of();
        }
        Map<String, Set<String>> drop = new HashMap<>();
        for (String b : bad) {
            String[] parts = b.split(": ", 2);
            drop.computeIfAbsent(parts[0], k -> new HashSet<>()).add(parts[1]);
        }
        for (String[] target : new String[][]{{"directions.tsv", "context_ids"}, {"priority.tsv", "context_meaning_ids"}}) {
            List<String> lines = Prompt1TurnAnswers.stripNewlines(blocks.get(target[0])).lines().toList();
            List<String> head = List.of(lines.get(0).split("\t", -1));
            List<String> out = new ArrayList<>(List.of(lines.get(0)));
            for (String line : lines.subList(1, lines.size())) {
                Map<String, String> row = zip(head, line);
                String direction = row.get("direction_id");
                if (drop.containsKey(direction) && row.containsKey(target[1])) {
                    List<String> keep = new ArrayList<>();
                    for (String x : row.get(target[1]).split(",")) {
                        String id = x.strip();
                        if (!drop.get(direction).contains(id) && !id.isEmpty() && !Prompt1Tsv.EMPTY.equals(id)) {
                            keep.add(id);
                        }
                    }
                    row.put(target[1], orEmpty(String.join(",", keep)));
                }
                out.add(String.join("\t", head.stream().map(h -> row.getOrDefault(h, Prompt1Tsv.EMPTY)).toList()));
            }
            blocks.put(target[0], String.join("\n", out) + "\n");
        }
        return List.of("context zonder vastgestelde verbinding uit een dominante richting gehaald: " + String.join("; ", bad));
    }

    /**
     * v08a: an excerpt that does not occur in its carrier, but differs from exactly one span of the carrier only by one
     * garbled word, becomes that span. A span qualifies when it has as many words, every word but one is equal
     * (ignoring capitals and surrounding punctuation), and the differing word has at least four letters, shares its
     * first three and is at least 0.6 similar ({@link #similarity}). Unchanged when no single span qualifies.
     */
    static String fixGarbled(String excerpt, List<String> texts) {
        if (excerpt == null || excerpt.isEmpty() || Prompt1Tsv.EMPTY.equals(excerpt)
                || texts.stream().anyMatch(text -> text.contains(excerpt))) {
            return excerpt;
        }
        String trimmed = excerpt.strip();
        List<String> want = trimmed.isEmpty() ? List.of() : List.of(SPACES.split(trimmed));
        Set<String> found = new HashSet<>();
        for (String text : texts) {
            List<int[]> words = new ArrayList<>();
            Matcher m = NON_SPACE.matcher(text);
            while (m.find()) {
                words.add(new int[]{m.start(), m.end()});
            }
            for (int i = 0; i + want.size() <= words.size(); i++) {
                List<String[]> diff = new ArrayList<>();
                for (int k = 0; k < want.size(); k++) {
                    int[] w = words.get(i + k);
                    String a = Prompt1Tsv.strip(text.substring(w[0], w[1]), ".,;:!?\"'()").toLowerCase(Locale.ROOT);
                    String b = want.get(k).toLowerCase(Locale.ROOT);
                    if (!a.equals(b)) {
                        diff.add(new String[]{a, b});
                    }
                }
                if (diff.size() == 1) {
                    String a = diff.get(0)[0];
                    String b = diff.get(0)[1];
                    if (a.length() >= 4 && b.length() >= 3 && a.substring(0, 3).equals(b.substring(0, 3))
                            && similarity(a, b) >= 0.6) {
                        int start = words.get(i)[0];
                        int end = words.get(i + want.size() - 1)[1];
                        found.add(Prompt1Tsv.rstrip(text.substring(start, end), ".,;:!?"));
                    }
                }
            }
        }
        return found.size() == 1 ? found.iterator().next() : excerpt;
    }

    /**
     * Python's {@code difflib.SequenceMatcher(None, a, b).ratio()} for short strings (no junk, no autojunk below 200
     * characters): 2 × matched characters / total length, the matches found by the longest common block, recursively
     * left and right of it, ties to the earliest block in a and then in b.
     */
    static double similarity(String a, String b) {
        int total = a.length() + b.length();
        return total == 0 ? 1.0 : 2.0 * matched(a, 0, a.length(), b, 0, b.length()) / total;
    }

    private static int matched(String a, int alo, int ahi, String b, int blo, int bhi) {
        int besti = alo;
        int bestj = blo;
        int bestsize = 0;
        Map<Integer, Integer> j2len = new HashMap<>();
        for (int i = alo; i < ahi; i++) {
            Map<Integer, Integer> newj2len = new HashMap<>();
            for (int j = blo; j < bhi; j++) {
                if (a.charAt(i) != b.charAt(j)) {
                    continue;
                }
                int k = j2len.getOrDefault(j - 1, 0) + 1;
                newj2len.put(j, k);
                if (k > bestsize) {
                    besti = i - k + 1;
                    bestj = j - k + 1;
                    bestsize = k;
                }
            }
            j2len = newj2len;
        }
        if (bestsize == 0) {
            return 0;
        }
        return bestsize + matched(a, alo, besti, b, blo, bestj)
                + matched(a, besti + bestsize, ahi, b, bestj + bestsize, bhi);
    }

    /** A line as column → value (Python's {@code dict(zip(head, line.split("\t")))}: missing cells are absent). */
    private static Map<String, String> zip(List<String> head, String line) {
        String[] cells = line.split("\t", -1);
        Map<String, String> row = new LinkedHashMap<>();
        for (int i = 0; i < head.size() && i < cells.length; i++) {
            row.put(head.get(i), cells[i]);
        }
        return row;
    }

    private static String orEmpty(String value) {
        return value == null || value.isEmpty() ? Prompt1Tsv.EMPTY : value;
    }
}
