package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnAnswers.RefusedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The Prompt 1 basis of a Prompt 2 core run (Jan's {@code daisy_preload.py} v09y with {@code DAISY_P2_BASIS}, incremental
 * mode, decision 18-11-2026): the Prompt 1 route runs again with the A4e observations as one extra client source, and
 * everything the basis run judged stays closed. Only what the new observations add is judged; a closed judgement
 * changes only when the model cites new content (a meaning or link ID the basis run does not have). A turn with nothing
 * new to judge gets no model call. Measurement observations (all their source references A4b, A4c or A4d) get Step 1
 * meanings that are only stored: they take no part in Steps 2–4 (v08f).
 *
 * <p>Jan's texts for these turns are turn texts of the release's turn configuration ({@code p2…}), never code. Jan's
 * full mode ({@code DAISY_P2_MODE=full}) is not ported: Prompt 2 runs incrementally.
 *
 * @param run     the basis run's ID (for notes)
 * @param files   the basis run's working files, name → text
 * @param smPart  part P2_core of the Prompt 2 system message (appended to the SM of turn A1)
 * @param duiding the module interpretation per measurement source reference ({@code A4_duiding.json}), or null
 */
public record Prompt1P2Basis(String run, Map<String, String> files, String smPart, JsonNode duiding) {

    /** The turn texts a core run needs besides those of an ordinary Prompt 1 run. */
    static final List<String> TEXTS = List.of("p2SmAnchors", "p2DuidingNone", "p2Measurements", "p2A1", "p2Duiding", "p2A2",
            "p2A2Old", "p2A2Tail", "p2C", "p2Screen", "p2ScreenClosed");
    static final String SCREEN_HEAD = "heta_ref\treassess\tbasis";
    private static final Pattern MEASURED_REF = Pattern.compile("^BRON_A4[bcd]_", Pattern.CASE_INSENSITIVE);
    private static final Pattern REF_SPLIT = Pattern.compile("[,;\\s]+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern NOT_DIGIT = Pattern.compile("\\D");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** v08f: id-list columns that may cite a meaning or a link (Jan's STRIP_COLS, in his order). */
    private static final Map<String, List<String>> STRIP_COLS = new LinkedHashMap<>();

    static {
        STRIP_COLS.put("grouping.tsv", List.of("link_ids"));
        STRIP_COLS.put("directions.tsv", List.of("member_ids", "context_ids", "identity_link_ids"));
        STRIP_COLS.put("priority.tsv", List.of("basis_meaning_ids", "context_meaning_ids"));
    }

    /** A release whose turn configuration lacks a core-run text cannot run Prompt 2's core run. */
    static void requireTexts(Prompt1TurnConfig config) {
        List<String> missing = TEXTS.stream().filter(name -> config.texts() == null || !config.texts().containsKey(name)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("The Prompt 1 release " + config.release() + " has no Prompt 2 core-run text "
                    + missing + "; upload a Prompt 1 release whose turn configuration has them");
        }
    }

    // ---------- the basis files ----------

    String text(String name) {
        String text = files.get(name);
        if (text == null) {
            throw new IllegalStateException("The Prompt 1 basis run " + run + " has no " + name);
        }
        return text;
    }

    boolean has(String name) {
        return files.containsKey(name);
    }

    List<Map<String, String>> rows(String name) {
        return Prompt1Tsv.rows(text(name));
    }

    Set<String> ids(String name, String column) {
        Set<String> out = new HashSet<>();
        rows(name).forEach(r -> out.add(r.get(column)));
        return out;
    }

    /** {@code text.strip("\n").splitlines()} of a basis file. */
    private List<String> lines(String name) {
        return Prompt2Py.splitLines(Prompt1Tsv.strip(text(name), "\n"));
    }

    /** The data rows of a basis file without blank lines ({@code base_lines}). */
    private List<String> dataLines(String name) {
        List<String> lines = lines(name);
        return lines.subList(Math.min(1, lines.size()), lines.size()).stream().filter(l -> !l.isBlank()).toList();
    }

    // ---------- the start: the client sources and the SM ----------

    /**
     * Jan's {@code check_p2_basis}: the personal data and intake of this run must be exactly those of the basis run (same
     * observation IDs and values); only then may its Step 1 meanings be taken over. Returns the number taken over.
     */
    int check(String observations) {
        if (!has("meanings.tsv")) {
            throw new IllegalStateException("Prompt 1-basisrun " + run + " ontbreekt of heeft geen meanings.tsv");
        }
        Map<String, Map<String, String>> base = new LinkedHashMap<>();
        rows("observations.tsv").forEach(o -> base.put(o.get("observation_id"), o));
        Set<String> sources = new HashSet<>();
        base.values().forEach(o -> sources.add(o.get("source_id")));
        List<Map<String, String>> now = Prompt1Tsv.rows(observations).stream().filter(o -> sources.contains(o.get("source_id"))).toList();
        List<String> diff = now.stream().filter(o -> !o.equals(base.get(o.get("observation_id"))))
                .map(o -> o.get("observation_id")).toList();
        if (!diff.isEmpty() || now.size() != base.size()) {
            throw new IllegalStateException("De persoonsgegevens of intake wijken af van de Prompt 1-basisrun ("
                    + (diff.isEmpty() ? now.size() + " in plaats van " + base.size() + " observaties"
                    : String.join(", ", diff.subList(0, Math.min(10, diff.size()))))
                    + "); de betekenissen kunnen niet worden overgenomen.");
        }
        return base.size();
    }

    /**
     * Jan's {@code p2_sm_part} (v08j): the Prompt 2 part appended to the SM of turn A1; it stops when the Prompt 1 SM no
     * longer has the passages the part refers to.
     */
    String smAddition(Prompt1TurnConfig config, String systemMessage) {
        List<String> gone = Arrays.stream(config.text("p2SmAnchors").split("\n", -1))
                .filter(anchor -> !systemMessage.contains(anchor)).toList();
        if (!gone.isEmpty()) {
            throw new IllegalStateException("De Prompt 1-SM bevat niet meer de passages waar deel P2_core van de Prompt 2-SM "
                    + "naar verwijst: " + String.join("; ", gone) + ". Pas deel P2_core (en P2_SM_ANCHORS) aan.");
        }
        return "\n\n" + Prompt2Text.pyStrip(smPart) + "\n";
    }

    // ---------- measurements ----------

    /**
     * v08: the IDs of the observations whose source references ("bronnen" in the A4e observation) are all measurement
     * modules (A4b HMA, A4c HRV, A4d LAB); a source_value that is not a JSON object is never a measurement.
     */
    static Set<String> measuredObservations(String observations) {
        Set<String> out = new HashSet<>();
        for (Map<String, String> o : Prompt1Tsv.rows(observations)) {
            if (measured(o)) {
                out.add(o.get("observation_id"));
            }
        }
        return out;
    }

    /** v08f: whether one observations.tsv row is a measurement observation (Jan's {@code _measured}). */
    static boolean measured(Map<String, String> observation) {
        JsonNode value;
        try {
            value = MAPPER.readTree(observation.getOrDefault("source_value", ""));
        } catch (Exception e) {
            return false;
        }
        if (value == null || !value.isObject()) {
            return false;
        }
        String bronnen = value.has("bronnen") ? Prompt2Py.str(value.get("bronnen")) : "";
        List<String> refs = Arrays.stream(REF_SPLIT.split(Prompt2Text.pyStrip(bronnen))).filter(r -> !r.isEmpty()).toList();
        return !refs.isEmpty() && refs.stream().allMatch(r -> MEASURED_REF.matcher(r).find());
    }

    /** v08g: the module interpretation per measurement source reference, as the A1 message shows it. */
    List<String> duidingLines(Prompt1TurnConfig config) {
        if (duiding == null || !duiding.isObject()) {
            return List.of(config.text("p2DuidingNone"));
        }
        List<String> out = new ArrayList<>();
        duiding.properties().forEach(e -> {
            JsonNode v = e.getValue();
            String label = Prompt2Text.pyStrip(v.path("module").asText("") + " " + v.path("unit").asText(""));
            out.add("--- " + e.getKey() + " (" + label + ") ---\n" + v.path("interpretation").asText(""));
        });
        return out;
    }

    /** v08f: the IDs of the meanings (meanings.tsv of the answer) of measurement observations. */
    static Set<String> measurementMeanings(Map<String, String> blocks, String observations) {
        Set<String> measured = measuredObservations(observations);
        Set<String> out = new HashSet<>();
        if (!measured.isEmpty()) {
            Prompt1Tsv.rows(blocks.getOrDefault("meanings.tsv", "")).stream()
                    .filter(r -> measured.contains(r.get("observation_id"))).forEach(r -> out.add(r.get("meaning_id")));
        }
        return out;
    }

    /**
     * v08f (decision 19-11-2026): a measurement meaning is only stored. The backend removes what the model may still
     * have written for it: its grouping rows, links from or to it, and its ID (and those links' IDs) in the ID lists of
     * directions and priority; a direction left without members goes with its admission and priority rows.
     */
    static List<String> stripMeasurements(Map<String, String> headers, Map<String, String> blocks, String observations) {
        Set<String> meas = measurementMeanings(blocks, observations);
        List<String> notes = new ArrayList<>();
        if (meas.isEmpty()) {
            return notes;
        }
        String[] links = blockRows(headers, blocks, "links.tsv");
        List<String> keep = new ArrayList<>();
        TreeSet<String> goneLinks = new TreeSet<>();
        for (String l : body(blocks, "links.tsv")) {
            String[] c = l.split("\t", -1);
            if (c.length > 2 && (meas.contains(c[1].strip()) || meas.contains(c[2].strip()))) {
                goneLinks.add(c[0].strip());
            } else {
                keep.add(l);
            }
        }
        blocks.put("links.tsv", joinLines(links[0], keep));
        if (!goneLinks.isEmpty()) {
            notes.add("link(s) van/naar meetbetekenissen weggelaten (alleen opgeslagen): " + String.join(", ", goneLinks));
        }
        Set<String> gone = new HashSet<>(meas);
        gone.addAll(goneLinks);
        String groupingHead = blockRows(headers, blocks, "grouping.tsv")[0];
        List<String> h = List.of(groupingHead.split("\t", -1));
        List<String> grouping = body(blocks, "grouping.tsv");
        List<String> kept = grouping.stream().filter(l -> !meas.contains(Prompt1Tsv.zip(h, l).getOrDefault("meaning_id", "").strip())).toList();
        if (kept.size() != grouping.size()) {
            notes.add((grouping.size() - kept.size()) + " groeperingsrij(en) van meetbetekenissen weggelaten");
        }
        blocks.put("grouping.tsv", joinLines(groupingHead, kept));
        List<String> dropped = new ArrayList<>();
        for (Map.Entry<String, List<String>> strip : STRIP_COLS.entrySet()) {
            String name = strip.getKey();
            if (!blocks.containsKey(name)) {
                continue;
            }
            String head = blockRows(headers, blocks, name)[0];
            List<String> hh = List.of(head.split("\t", -1));
            List<String> out = new ArrayList<>();
            for (String l : body(blocks, name)) {
                String[] c = l.split("\t", -1);
                if (c.length != hh.size()) {
                    out.add(l);
                    continue;
                }
                for (String col : strip.getValue()) {
                    if (!hh.contains(col)) {
                        continue;
                    }
                    int i = hh.indexOf(col);
                    List<String> was = Prompt1Tsv.commaList(c[i]);
                    List<String> now = was.stream().filter(x -> !gone.contains(x)).toList();
                    if (!now.equals(was)) {
                        c[i] = now.isEmpty() ? Prompt1Tsv.EMPTY : String.join(",", now);
                        notes.add(name + " " + c[0] + ": " + String.join(", ", was.stream().filter(x -> gone.contains(x)).toList())
                                + " uit " + col + " gehaald");
                        if (name.equals("directions.tsv") && col.equals("member_ids") && now.isEmpty()) {
                            dropped.add(c[0].strip());
                        }
                    }
                }
                if (!dropped.contains(c[0].strip())) {
                    out.add(String.join("\t", c));
                }
            }
            blocks.put(name, joinLines(head, out));
        }
        if (!dropped.isEmpty()) {
            for (String name : List.of("cts_admission.tsv", "priority.tsv", "grouping.tsv")) {
                if (blocks.containsKey(name)) {
                    String head = blockRows(headers, blocks, name)[0];
                    blocks.put(name, joinLines(head, body(blocks, name).stream()
                            .filter(l -> !dropped.contains(l.split("\t", -1)[0].strip())).toList()));
                }
            }
            notes.add("richting(en) met alleen meetbetekenissen weggelaten: " + String.join(", ", dropped));
        }
        return notes;
    }

    /** v08f: the backstop of the measurement rule at the A1 ingest: a measurement meaning has no grouping, direction or link. */
    static List<String> measurementProblems(Map<String, String> blocks, String observations) {
        Set<String> meas = measurementMeanings(blocks, observations);
        List<String> bad = new ArrayList<>();
        if (meas.isEmpty()) {
            return bad;
        }
        for (Map<String, String> g : Prompt1Tsv.rows(blocks.get("grouping.tsv"))) {
            if (meas.contains(g.get("meaning_id"))) {
                bad.add("grouping.tsv: " + g.get("direction_id") + " has measurement meaning " + g.get("meaning_id"));
            }
        }
        for (Map<String, String> d : Prompt1Tsv.rows(blocks.get("directions.tsv"))) {
            List<String> ids = new ArrayList<>(Prompt1Tsv.commaList(d.get("member_ids")));
            ids.addAll(Prompt1Tsv.commaList(d.get("context_ids")));
            ids.stream().filter(m -> meas.contains(m))
                    .forEach(m -> bad.add("directions.tsv: " + d.get("direction_id") + " has measurement meaning " + m));
        }
        for (Map<String, String> l : Prompt1Tsv.rows(blocks.get("links.tsv"))) {
            if (meas.contains(l.get("from_meaning_id")) || meas.contains(l.get("to_meaning_id"))) {
                bad.add("links.tsv: " + l.get("link_id") + " involves measurement meaning");
            }
        }
        if (!bad.isEmpty()) {
            bad.add("Prompt 2 measurement rule (v08f): a measurement meaning is only stored for Prompt 3; it takes no part "
                    + "in grouping, directions, links, priority or Step 4.");
        }
        return bad;
    }

    // ---------- turn A1 ----------

    /**
     * The instruction and the closed parts of A1 in a core run (Jan's {@code make} A1 with {@code P2_BASIS}, incremental).
     *
     * @return the instruction (before the fixed-columns text) and the parts that follow the observations block
     */
    A1 a1(Prompt1TurnConfig config, String observations) {
        List<Map<String, String>> meanings = rows("meanings.tsv");
        TreeSet<String> sources = new TreeSet<>();
        rows("observations.tsv").forEach(o -> sources.add(o.get("source_id")));
        int nm = next(meanings, "meaning_id");
        int nl = next(rows("links.tsv"), "link_id");
        int nd = next(rows("directions.tsv"), "direction_id");
        List<String> dominant = rows("priority.tsv").stream().filter(r -> "dominant".equals(r.get("priority_status").strip()))
                .map(r -> r.get("direction_id")).toList();
        List<String> measured = new ArrayList<>(new TreeSet<>(measuredObservations(observations)));
        String instruction = config.text("p2A1", Map.of("srcs", String.join(", ", sources), "nm", String.format("%03d", nm),
                "nl", String.format("%03d", nl), "nd", String.format("%03d", nd),
                "dom", dominant.isEmpty() ? Prompt1Tsv.EMPTY : String.join(", ", dominant)))
                + (measured.isEmpty() ? "" : config.text("p2Measurements", Map.of("meas", String.join(", ", measured))));
        List<String> parts = new ArrayList<>();
        if (!measured.isEmpty()) {
            parts.addAll(List.of("", config.text("p2Duiding")));
            parts.addAll(duidingLines(config));
        }
        parts.addAll(List.of("", "=== CLOSED STEP 1 MEANINGS AND LINKS (Prompt 1 run, taken over unchanged) ===",
                "=== meanings.tsv (closed) ===\n" + text("meanings.tsv").strip(),
                "=== links.tsv (closed) ===\n" + text("links.tsv").strip()));
        parts.addAll(List.of("", "=== CLOSED STEPS 2–3 (Prompt 1 run, taken over unchanged) ==="));
        for (String name : List.of("directions.tsv", "cts_admission.tsv", "priority.tsv")) {
            parts.add("=== " + name + " (closed) ===\n" + text(name).strip());
        }
        return new A1(instruction, parts);
    }

    /** The A1 instruction of a core run and the closed parts after the observations block. */
    record A1(String instruction, List<String> parts) {
    }

    /** v08b: the observations of the basis sources are closed, so only those of the new source(s) are sent. */
    Predicate<Map<String, String>> newSource() {
        Set<String> closed = new HashSet<>();
        rows("observations.tsv").forEach(o -> closed.add(o.get("source_id")));
        return o -> !closed.contains(o.get("source_id"));
    }

    /** {@code max(int(digits of id) or 0) + 1} over a column. */
    private static int next(List<Map<String, String>> rows, String column) {
        int max = 0;
        for (Map<String, String> r : rows) {
            String digits = NOT_DIGIT.matcher(r.getOrDefault(column, "")).replaceAll("");
            max = Math.max(max, digits.isEmpty() ? 0 : Integer.parseInt(digits));
        }
        return max + 1;
    }

    /**
     * v07b: the closed meanings and links of the basis run in front of the new rows of the A1 answer; a row the model
     * wrote for a basis ID is replaced by the basis row.
     */
    List<String> mergeBasis(Map<String, String> blocks) {
        List<String> notes = new ArrayList<>();
        for (String name : List.of("meanings.tsv", "links.tsv")) {
            List<String> base = lines(name);
            List<String> lines = Prompt2Py.splitLines(Prompt1Tsv.strip(blocks.get(name), "\n"));
            if (lines.isEmpty()) {
                continue;
            }
            Set<String> baseIds = new HashSet<>();
            base.subList(Math.min(1, base.size()), base.size()).forEach(l -> baseIds.add(l.split("\t", -1)[0]));
            List<String> fresh = lines.subList(1, lines.size()).stream()
                    .filter(l -> !l.isBlank() && !baseIds.contains(l.split("\t", -1)[0])).toList();
            int dropped = lines.size() - 1 - fresh.size();
            List<String> out = new ArrayList<>(List.of(lines.get(0)));
            out.addAll(base.subList(Math.min(1, base.size()), base.size()));
            out.addAll(fresh);
            blocks.put(name, String.join("\n", out));
            notes.add(name + ": " + (base.size() - 1) + " regels uit de Prompt 1-basis overgenomen, " + fresh.size() + " nieuw"
                    + (dropped != 0 ? " (" + dropped + " regels voor basis-id's genegeerd)" : ""));
        }
        return notes;
    }

    /**
     * v08: A1 of the core run. The model wrote grouping rows for the new meanings only, and directions, admission and
     * priority rows only for new directions and for closed directions that new content joins; the backend puts the
     * closed rows of the basis run back. A closed direction keeps all its members and context.
     *
     * @throws RefusedException naming every row that would change a closed judgement or is missing
     */
    List<String> mergeIncremental(Map<String, String> headers, Map<String, String> blocks) {
        List<String> notes = new ArrayList<>();
        List<String> bad = new ArrayList<>();
        Set<String> bm = ids("meanings.tsv", "meaning_id");
        Map<String, Map<String, String>> baseDirs = new LinkedHashMap<>();
        rows("directions.tsv").forEach(r -> baseDirs.put(r.get("direction_id"), r));

        List<String> gNew = new ArrayList<>();
        int gDrop = 0;
        for (String l : modelRows(blocks, "grouping.tsv")) {
            String[] c = l.split("\t", -1);
            if (c.length < 3) {
                gNew.add(l);
                continue;
            }
            if (bm.contains(c[1]) && c[2].strip().equals("member")) {
                bad.add("grouping.tsv: " + c[0] + " " + c[1] + " member: " + c[1] + " is a closed Prompt 1 meaning and keeps its grouping");
            } else if (bm.contains(c[1]) && baseDirs.containsKey(c[0])) {
                gDrop++;
            } else {
                gNew.add(l);
            }
        }
        List<String> grouping = new ArrayList<>(dataLines("grouping.tsv"));
        grouping.addAll(gNew);
        blocks.put("grouping.tsv", joinLines(headers.get("grouping.tsv"), grouping));

        List<String> head = List.of(headers.get("directions.tsv").split("\t", -1));
        Map<String, String> model = new LinkedHashMap<>();
        for (String l : modelRows(blocks, "directions.tsv")) {
            model.put(Prompt1Tsv.zip(head, l).getOrDefault("direction_id", ""), l);
        }
        List<String> changed = new ArrayList<>();
        List<String> ignored = new ArrayList<>();
        List<String> fresh = new ArrayList<>();
        for (Map.Entry<String, String> e : model.entrySet()) {
            String d = e.getKey();
            Map<String, String> r = Prompt1Tsv.zip(head, e.getValue());
            if (baseDirs.containsKey(d)) {
                Map<String, String> b = baseDirs.get(d);
                Set<String> bmem = new HashSet<>(Prompt1Tsv.commaList(b.get("member_ids")));
                Set<String> bctx = new HashSet<>(Prompt1Tsv.commaList(b.get("context_ids")));
                Set<String> mem = new HashSet<>(Prompt1Tsv.commaList(r.get("member_ids")));
                Set<String> ctx = new HashSet<>(Prompt1Tsv.commaList(r.get("context_ids")));
                Set<String> added = new TreeSet<>(minus(mem, bmem));
                added.addAll(minus(ctx, bctx));
                if (!(mem.containsAll(bmem) && ctx.containsAll(bctx))) {
                    TreeSet<String> lost = new TreeSet<>(minus(bmem, mem));
                    lost.addAll(minus(bctx, ctx));
                    bad.add("directions.tsv: " + d + " drops closed member(s)/context " + String.join(", ", lost)
                            + " (a closed direction keeps all its members and context; you may only add new meanings)");
                } else if (mem.equals(bmem) && ctx.equals(bctx)) {
                    ignored.add(d);
                } else if (minus(added, bm).isEmpty()) {
                    bad.add("directions.tsv: " + d + " adds only closed meanings " + String.join(", ", added)
                            + " (the closed grouping of Prompt 1 stays; only new meanings may join a closed direction)");
                } else {
                    changed.add(d);
                }
            } else {
                fresh.add(d);
            }
        }
        List<String> sortedNew = new ArrayList<>(new TreeSet<>(fresh));
        List<String> directions = new ArrayList<>();
        for (String d : baseDirs.keySet()) {
            directions.add(changed.contains(d) ? model.get(d)
                    : String.join("\t", head.stream().map(h -> baseDirs.get(d).getOrDefault(h, "")).toList()));
        }
        sortedNew.forEach(d -> directions.add(model.get(d)));
        blocks.put("directions.tsv", joinLines(headers.get("directions.tsv"), directions));
        Set<String> touched = new HashSet<>(changed);
        touched.addAll(fresh);

        Map<String, String> baseCts = byKey(dataLines("cts_admission.tsv"));
        Map<String, String> mCts = byKey(modelRows(blocks, "cts_admission.tsv"));
        List<String> lost = new TreeSet<>(touched).stream().filter(d -> !mCts.containsKey(d)).toList();
        if (!lost.isEmpty()) {
            bad.add("cts_admission.tsv: no row for " + String.join(", ", lost) + " (every new direction and every closed direction "
                    + "that new content joins needs its admission row)");
        }
        List<String> cts = new ArrayList<>();
        for (String d : baseDirs.keySet()) {
            if (baseCts.containsKey(d)) {
                cts.add(touched.contains(d) && mCts.containsKey(d) ? mCts.get(d) : baseCts.get(d));
            }
        }
        sortedNew.stream().filter(d -> mCts.containsKey(d)).forEach(d -> cts.add(mCts.get(d)));
        blocks.put("cts_admission.tsv", joinLines(headers.get("cts_admission.tsv"), cts));
        List<String> adm = new ArrayList<>();
        for (String l : Prompt2Py.splitLines(blocks.get("cts_admission.tsv")).stream().skip(1).toList()) {
            String[] c = l.split("\t", -1);
            if (c.length > 1 && c[1].strip().equals("admitted")) {
                adm.add(c[0]);
            }
        }

        List<String> phead = List.of(headers.get("priority.tsv").split("\t", -1));
        Map<String, String> baseP = byKey(dataLines("priority.tsv"));
        Map<String, String> mP = byKey(modelRows(blocks, "priority.tsv"));
        java.util.function.Function<String, String> status = l -> Prompt1Tsv.zip(phead, l).getOrDefault("priority_status", "").strip();
        List<String> baseDom = baseP.entrySet().stream().filter(e -> status.apply(e.getValue()).equals("dominant"))
                .map(e -> e.getKey()).toList();
        boolean moved = touched.stream().anyMatch(d -> mP.containsKey(d) && !baseDom.contains(d)
                && status.apply(mP.get(d)).equals("dominant"));
        List<String> pout = new ArrayList<>();
        for (String d : adm) {
            if (touched.contains(d)) {
                if (!mP.containsKey(d)) {
                    if (baseDom.contains(d) && baseP.containsKey(d) && !moved) {  // v08j: closed dominant, row forgotten
                        pout.add(baseP.get(d));
                        notes.add("priority.tsv: gesloten dominante richting " + d + " zonder rij; gesloten rij overgenomen");
                        continue;
                    }
                    bad.add("priority.tsv: no row for admitted direction " + d);
                    continue;
                }
                pout.add(mP.get(d));
            } else if (baseDom.contains(d) && moved) {
                if (!mP.containsKey(d) || status.apply(mP.get(d)).equals("dominant")) {
                    bad.add("priority.tsv: a new or changed direction is dominant, so the closed dominant " + d + " needs a row with "
                            + "priority_status non_dominant (exactly one dominant)");
                    continue;
                }
                pout.add(mP.get(d));
            } else if (baseP.containsKey(d)) {
                pout.add(baseP.get(d));
            } else {
                bad.add("priority.tsv: no row for admitted direction " + d);
            }
        }
        // v09w (SM v0.150): with a basis that has priority_grounds.tsv the backend recomputes Step 2 over all admitted
        // directions after this merge: the closed grounds plus the model rows of the touched directions
        boolean grounds = has("priority_grounds.tsv");
        if (grounds) {
            Map<String, String> baseG = byKey(dataLines("priority_grounds.tsv"));
            Map<String, String> mG = blocks.containsKey("priority_grounds.tsv") ? byKey(modelRows(blocks, "priority_grounds.tsv")) : Map.of();
            List<String> gout = new ArrayList<>();
            for (String d : adm) {
                if (touched.contains(d) && mG.containsKey(d)) {
                    gout.add(mG.get(d));
                } else if (touched.contains(d) && !baseG.containsKey(d)) {
                    bad.add("priority_grounds.tsv: no row for admitted direction " + d + " (every new direction and every closed "
                            + "direction that new content joins needs its grounds row)");
                } else if (baseG.containsKey(d)) {
                    gout.add(baseG.get(d));
                    if (touched.contains(d)) {
                        notes.add("priority_grounds.tsv: geen rij voor " + d + "; gesloten rij overgenomen");
                    }
                } else {
                    bad.add("priority_grounds.tsv: no row for admitted direction " + d);
                }
            }
            blocks.put("priority_grounds.tsv", joinLines(headers.get("priority_grounds.tsv"), gout));
        }
        List<String> dominantNow = pout.stream().filter(l -> status.apply(l).equals("dominant")).map(l -> key(l)).toList();
        if (!grounds && dominantNow.size() != 1) {
            bad.add("priority.tsv: exactly one direction must be dominant (now "
                    + (dominantNow.isEmpty() ? "none" : String.join(", ", dominantNow)) + ")");
        }
        blocks.put("priority.tsv", joinLines(headers.get("priority.tsv"), pout));
        if (!bad.isEmpty()) {
            List<String> numbered = new ArrayList<>();
            for (int i = 0; i < bad.size(); i++) {
                numbered.add((i + 1) + ". " + bad.get(i));
            }
            throw new RefusedException("Prompt 2 builds on the closed Prompt 1 judgements; these rows change a closed judgement "
                    + "or are missing:\n" + String.join("\n", numbered));
        }
        notes.add("Prompt 1-oordelen overgenomen: " + (baseDirs.size() - changed.size()) + " richtingen ongewijzigd"
                + (changed.isEmpty() ? "" : ", aangevuld door nieuwe inhoud: " + String.join(", ", changed))
                + (fresh.isEmpty() ? "" : ", nieuw: " + String.join(", ", sortedNew))
                + (ignored.isEmpty() ? "" : "; regels zonder wijziging genegeerd: " + String.join(", ", ignored))
                + (gDrop == 0 ? "" : "; " + gDrop + " groeperingsregels van gesloten betekenissen genegeerd"));
        return notes;
    }

    // ---------- what is new against the basis ----------

    /** v08: the meaning and link IDs of this run that the basis run does not have (the content that may change a judgement). */
    Set<String> newIds(Map<String, String> run) {
        Set<String> out = new HashSet<>();
        Set<String> bm = ids("meanings.tsv", "meaning_id");
        Set<String> bl = ids("links.tsv", "link_id");
        Prompt1Tsv.rows(run.get("meanings.tsv")).stream().map(r -> r.get("meaning_id")).filter(id -> !bm.contains(id)).forEach(id -> out.add(id));
        Prompt1Tsv.rows(run.get("links.tsv")).stream().map(r -> r.get("link_id")).filter(id -> !bl.contains(id)).forEach(id -> out.add(id));
        return out;
    }

    /**
     * v08: the directions of this run that differ from the basis run: new, other members or context, other admission, or
     * a member or context meaning at either end of a new link.
     */
    Set<String> delta(Map<String, String> run) {
        Map<String, Map<String, String>> baseD = new HashMap<>();
        rows("directions.tsv").forEach(r -> baseD.put(r.get("direction_id"), r));
        Map<String, String> baseA = new HashMap<>();
        rows("cts_admission.tsv").forEach(r -> baseA.put(r.get("direction_id"), r.get("decision").strip()));
        Map<String, String> adm = new HashMap<>();
        Prompt1Tsv.rows(run.get("cts_admission.tsv")).forEach(r -> adm.put(r.get("direction_id"), r.get("decision").strip()));
        Set<String> bl = ids("links.tsv", "link_id");
        Set<String> ends = new HashSet<>();
        Prompt1Tsv.rows(run.get("links.tsv")).stream().filter(l -> !bl.contains(l.get("link_id")))
                .forEach(l -> ends.addAll(List.of(l.get("from_meaning_id"), l.get("to_meaning_id"))));
        Set<String> out = new HashSet<>();
        for (Map<String, String> d : Prompt1Tsv.rows(run.get("directions.tsv"))) {
            String i = d.get("direction_id");
            Map<String, String> b = baseD.get(i);
            Set<String> mine = new HashSet<>(Prompt1Tsv.commaList(d.get("member_ids")));
            mine.addAll(Prompt1Tsv.commaList(d.get("context_ids")));
            boolean touchesNewLink = mine.stream().anyMatch(m -> ends.contains(m));
            if (b == null || !new HashSet<>(Prompt1Tsv.commaList(b.get("member_ids"))).equals(new HashSet<>(Prompt1Tsv.commaList(d.get("member_ids"))))
                    || !new HashSet<>(Prompt1Tsv.commaList(b.get("context_ids"))).equals(new HashSet<>(Prompt1Tsv.commaList(d.get("context_ids"))))
                    || !Objects.equals(baseA.get(i), adm.get(i)) || touchesNewLink) {
                out.add(i);
            }
        }
        return out;
    }

    /** v08: the admitted FTFs whose Step 4 must be judged (again): the admitted directions of {@link #delta}, in CTS order. */
    List<String> deltaFtfs(Map<String, String> run) {
        Set<String> delta = new HashSet<>();
        delta(run).forEach(d -> delta.add("FTF_" + d.split("_", 2)[1]));
        return Prompt1TurnRules.admittedFtfs(run.get("cts_admission.tsv")).stream().filter(f -> delta.contains(f)).toList();
    }

    // ---------- turn A2 ----------

    /**
     * v08: the instruction and closed rows of A2 in a core run: only the delta FTFs, their meanings and links, and their
     * closed Prompt 1 Step 4 rows (Jan's {@code a2_incremental}).
     */
    List<String> a2(Prompt1TurnConfig config, Map<String, String> run) {
        List<String> delta = deltaFtfs(run);
        Set<String> dirs = new HashSet<>();
        delta.forEach(f -> dirs.add("FD_" + f.split("_", 2)[1]));
        List<Map<String, String>> d = Prompt1Tsv.rows(run.get("directions.tsv")).stream().filter(r -> dirs.contains(r.get("direction_id"))).toList();
        Set<String> mids = new HashSet<>();
        d.forEach(r -> {
            mids.addAll(Prompt1Tsv.commaList(r.get("member_ids")));
            mids.addAll(Prompt1Tsv.commaList(r.get("context_ids")));
        });
        List<Map<String, String>> lk = Prompt1Tsv.rows(run.get("links.tsv")).stream()
                .filter(l -> mids.contains(l.get("from_meaning_id")) || mids.contains(l.get("to_meaning_id"))).toList();
        Set<String> lids = new HashSet<>();
        lk.forEach(l -> {
            lids.add(l.get("link_id"));
            mids.add(l.get("from_meaning_id"));
            mids.add(l.get("to_meaning_id"));
        });
        Set<String> coreFtfs = ids("ie_core_filter.tsv", "ftf_id");
        List<String> old = delta.stream().filter(f -> coreFtfs.contains(f)).toList();
        List<String> nm = new ArrayList<>(new TreeSet<>(newIds(run)));
        String text = config.text("p2A2", Map.of("delta", String.join(", ", delta)))
                + (old.isEmpty() ? "" : config.text("p2A2Old", Map.of("old", String.join(", ", old), "nm", String.join(", ", nm))))
                + config.text("p2A2Tail");
        List<String> parts = new ArrayList<>(List.of(text, "", "=== CLOSED STEPS 1–3 (rows for the FTFs of this turn) ===",
                Prompt1TurnMessages.filteredBlock("meanings.tsv", run.get("meanings.tsv"), r -> mids.contains(r.get("meaning_id"))),
                Prompt1TurnMessages.filteredBlock("links.tsv", run.get("links.tsv"), r -> lids.contains(r.get("link_id"))),
                Prompt1TurnMessages.filteredBlock("directions.tsv", run.get("directions.tsv"), r -> dirs.contains(r.get("direction_id"))),
                Prompt1TurnMessages.filteredBlock("cts_admission.tsv", run.get("cts_admission.tsv"), r -> dirs.contains(r.get("direction_id"))),
                Prompt1TurnMessages.filesBlock("priority.tsv", run.get("priority.tsv"))));
        if (!old.isEmpty()) {
            for (String name : List.of("ie_core_filter.tsv", "ie_ftf_cells.tsv")) {
                boolean core = name.equals("ie_core_filter.tsv");
                List<String> rows = new ArrayList<>(List.of(config.headers().get(name)));
                for (String l : lines(name).stream().skip(1).toList()) {
                    String[] c = l.split("\t", -1);
                    if (old.contains(c[core ? 1 : 2]) && (!core || c[2].strip().equals("yes"))) {
                        rows.add(l);
                    }
                }
                parts.add("=== " + name + " (closed Prompt 1 rows of " + String.join(", ", old) + ") ===\n" + String.join("\n", rows));
            }
        }
        return parts;
    }

    /**
     * v08: A2 of a core run. FTFs outside the delta keep their closed basis rows (passing core filter and cells). For the
     * delta FTFs, per IE × FTF pair and per cell, the closed row stays unless the model's row cites new content; a pair or
     * cell the basis run did not have comes from the model. Cells are renumbered.
     */
    List<String> mergeA2(Prompt1TurnConfig config, Map<String, String> blocks, List<String> admitted, Set<String> delta,
                         Set<String> newIds) {
        List<String> ch = config.headerColumns("ie_core_filter.tsv");
        List<String> eh = config.headerColumns("ie_ftf_cells.tsv");
        Predicate<Map<String, String>> yes = r -> r.getOrDefault("passes", "").strip().equals("yes");
        Predicate<Map<String, String>> cites = r -> {
            Set<String> ids = new HashSet<>(Prompt1Tsv.commaList(r.get("meaning_ids")));
            ids.addAll(Prompt1Tsv.commaList(r.get("link_ids")));
            return ids.stream().anyMatch(id -> newIds.contains(id));
        };
        Map<List<String>, Map<String, String>> bcore = new HashMap<>();
        rows("ie_core_filter.tsv").stream().filter(yes).forEach(r -> bcore.put(List.of(r.get("ie_ref"), r.get("ftf_id")), r));
        Map<List<String>, Map<String, String>> mcore = new HashMap<>();
        modelRows(blocks, "ie_core_filter.tsv").stream().map(l -> Prompt1Tsv.zip(ch, l)).filter(yes)
                .forEach(r -> mcore.put(Arrays.asList(r.get("ie_ref"), r.get("ftf_id")), r));
        Map<List<String>, LinkedHashMap<String, Map<String, String>>> bcell = new HashMap<>();
        rows("ie_ftf_cells.tsv").forEach(r -> bcell.computeIfAbsent(List.of(r.get("ie_ref"), r.get("ftf_id")),
                k -> new LinkedHashMap<>()).put(r.get("element_id"), r));
        Map<List<String>, LinkedHashMap<String, Map<String, String>>> mcell = new HashMap<>();
        modelRows(blocks, "ie_ftf_cells.tsv").stream().map(l -> Prompt1Tsv.zip(eh, l)).forEach(r -> mcell.computeIfAbsent(
                Arrays.asList(r.get("ie_ref"), r.get("ftf_id")), k -> new LinkedHashMap<>()).put(r.get("element_id"), r));
        List<Map<String, String>> coreOut = new ArrayList<>();
        List<Map<String, String>> cellOut = new ArrayList<>();
        List<String> kept = new ArrayList<>();
        List<String> taken = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        for (String ie : config.ies()) {
            for (String f : admitted) {
                List<String> pair = Arrays.asList(ie, f);
                Map<String, String> b = bcore.get(pair);
                Map<String, String> m = mcore.get(pair);
                Map<String, Map<String, String>> bc = bcell.getOrDefault(pair, new LinkedHashMap<>());
                Map<String, Map<String, String>> mc = mcell.getOrDefault(pair, new LinkedHashMap<>());
                if (!delta.contains(f)) {
                    if (b != null) {
                        coreOut.add(b);
                        cellOut.addAll(bc.values());
                    }
                    continue;
                }
                boolean newHere = (m != null && cites.test(m)) || mc.values().stream().anyMatch(cites);
                if (!newHere) {
                    if (b != null) {
                        coreOut.add(b);
                        cellOut.addAll(bc.values());
                        if (m == null || !mc.equals(bc)) {
                            kept.add(ie + "×" + f);
                        }
                    } else if (m != null) {
                        dropped.add(ie + "×" + f);
                    }
                    continue;
                }
                if (m == null && b == null) {
                    dropped.add(ie + "×" + f + " (cellen zonder kernfilterregel)");
                    continue;
                }
                coreOut.add(m != null ? m : b);
                LinkedHashSet<String> elements = new LinkedHashSet<>(bc.keySet());
                elements.addAll(mc.keySet());
                for (String e : elements) {
                    if (mc.containsKey(e) && (!bc.containsKey(e) || cites.test(mc.get(e)))) {
                        cellOut.add(mc.get(e));
                        if (bc.containsKey(e)) {
                            taken.add(e + "×" + f);
                        }
                    } else if (bc.containsKey(e)) {
                        cellOut.add(bc.get(e));
                    }
                }
            }
        }
        List<String> cells = new ArrayList<>();
        for (int i = 0; i < cellOut.size(); i++) {
            Map<String, String> r = new LinkedHashMap<>(cellOut.get(i));
            r.put("seq", String.valueOf(i + 1));
            cells.add(String.join("\t", eh.stream().map(h -> r.getOrDefault(h, Prompt1Tsv.EMPTY)).toList()));
        }
        blocks.put("ie_core_filter.tsv", joinLines(config.headers().get("ie_core_filter.tsv"),
                coreOut.stream().map(r -> String.join("\t", ch.stream().map(h -> r.getOrDefault(h, Prompt1Tsv.EMPTY)).toList())).toList()));
        blocks.put("ie_ftf_cells.tsv", joinLines(config.headers().get("ie_ftf_cells.tsv"), cells));
        List<String> again = admitted.stream().filter(f -> delta.contains(f)).toList();
        List<String> notes = new ArrayList<>(List.of("Step 4 van " + (admitted.size() - again.size())
                + " FTF's overgenomen uit Prompt 1; opnieuw beoordeeld: " + (again.isEmpty() ? Prompt1Tsv.EMPTY : String.join(", ", again))));
        if (!kept.isEmpty()) {
            notes.add("Prompt 1-oordeel behouden (antwoord noemt geen nieuwe inhoud): " + String.join(", ", kept));
        }
        if (!dropped.isEmpty()) {
            notes.add("nieuw kernfilter zonder nieuwe inhoud niet overgenomen: " + String.join(", ", dropped));
        }
        if (!taken.isEmpty()) {
            notes.add("cel gewijzigd door nieuwe inhoud: " + String.join(", ", taken));
        }
        return notes;
    }

    // ---------- turns without a model call ----------

    /** v08: True when the named working files of this run hold exactly the rows of the basis run. */
    boolean sameAsBasis(Map<String, String> run, List<String> names) {
        java.util.function.Function<String, List<String>> norm = t -> Prompt2Py.splitLines(Prompt1Tsv.strip(t, "\n")).stream()
                .filter(l -> !l.isBlank()).map(l -> Prompt2Text.pyRstrip(l)).toList();
        return names.stream().allMatch(n -> has(n) && run.containsKey(n) && norm.apply(run.get(n)).equals(norm.apply(text(n))));
    }

    private static String fence(String name, String text) {
        return "```" + name + "\n" + Prompt1Tsv.strip(text, "\n") + "\n```";
    }

    /**
     * v08 (Jan's {@code p2_takeover}): the answer of a turn that needs no model call in a core run, or null.
     * A2: no admitted FTF differs from the basis run → empty files (the merge restores the closed rows).
     * A3: the Step 5 inputs equal the basis run → the basis a1_selection.tsv and a1_object.tsv.
     * C_&lt;heta&gt;: the selection, the candidates and the evidence basis equal the basis run → the basis rows of that HETA.
     */
    String takeover(Prompt1TurnConfig config, String turn, Map<String, String> run) {
        if (turn.equals("A2")) {
            if (!deltaFtfs(run).isEmpty()) {
                return null;
            }
            return String.join("\n\n", config.turns().get("A2").files().stream().map(n -> fence(n, config.headers().get(n))).toList());
        }
        if (turn.equals("A3")) {
            List<String> domB = rows("priority.tsv").stream().filter(r -> r.get("priority_status").strip().equals("dominant"))
                    .map(r -> "FTF_" + r.get("direction_id").split("_", -1)[1]).toList();
            Map<String, List<String>> pfB = new LinkedHashMap<>();
            if (rows("a1_ie_candidates.tsv").stream().noneMatch(r -> r.get("primary_eligible").strip().equals("yes"))) {
                for (Map<String, String> r : rows("ie_core_filter.tsv")) {
                    if (domB.contains(r.get("ftf_id")) && r.get("passes").strip().equals("yes")) {
                        pfB.computeIfAbsent(r.get("ie_ref"), k -> new ArrayList<>()).add(r.get("ftf_id"));
                    }
                }
            }
            if (!(sameAsBasis(run, List.of("a1_ie_candidates.tsv"))
                    && Prompt1TurnRules.dominantFtfs(run.get("priority.tsv")).equals(domB)
                    && shape(Prompt1Tsv.rows(run.get("ie_membership.tsv"))).equals(shape(rows("ie_membership.tsv")))
                    && Prompt1TurnRules.partialFit(run.get("a1_ie_candidates.tsv"), run.get("priority.tsv"),
                    run.get("ie_core_filter.tsv")).equals(pfB))) {
                return null;
            }
            if (!has("a1_object.tsv")) {  // v09l: a basis run before SM v0.152 has no a1_object.tsv
                return null;
            }
            return fence("a1_selection.tsv", text("a1_selection.tsv")) + "\n\n" + fence("a1_object.tsv", text("a1_object.tsv"));
        }
        if (turn.startsWith("C_")) {
            if (!sameAsBasis(run, List.of("a1_selection.tsv", "a3_candidates.tsv", "a3_evidence_basis.tsv"))) {
                return null;
            }
            return cAnswer(turn.substring(2));
        }
        return null;
    }

    /** The Step 5 inputs that decide the selection: the membership by IE, FTF, alternative and dominance (not its wording). */
    private static List<String> shape(List<Map<String, String>> rows) {
        return rows.stream().map(r -> String.join("\u0000", r.get("ie_ref"), r.get("ftf_id"), r.get("alt_id"), r.get("dominant")))
                .sorted().toList();
    }

    /** v08: a C answer made of the basis rows of one HETA, or null when the basis run did not judge it. */
    String cAnswer(String heta) {
        List<String> parts = new ArrayList<>();
        for (String name : List.of("heta_canon.tsv", "heta_cells.tsv", "a3_decisions.tsv")) {
            List<String> rows = lines(name).stream().skip(1).filter(l -> l.split("\t", -1)[0].equals(heta)).toList();
            if (!name.equals("heta_cells.tsv") && rows.isEmpty()) {
                return null;
            }
            parts.add("```" + name + "\n" + String.join("\n", rows) + "\n```");
        }
        return String.join("\n\n", parts);
    }

    /** v08: True when A1.primary of this run equals that of the basis run. */
    boolean primarySame(Map<String, String> run) {
        try {
            return primaries(Prompt1Tsv.rows(run.get("a1_selection.tsv"))).equals(primaries(rows("a1_selection.tsv")));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static List<String> primaries(List<Map<String, String>> rows) {
        return rows.stream().filter(r -> r.get("step").startsWith("7.2D") && r.get("finding").strip().equals("primary"))
                .map(r -> r.get("ie_ref")).toList();
    }

    /** v08: the closed Prompt 1 rows of one HETA (file → rows), or empty when the basis run did not judge it. */
    Map<String, List<Map<String, String>>> cBasis(String heta) {
        Map<String, List<Map<String, String>>> out = new LinkedHashMap<>();
        for (String name : List.of("heta_canon.tsv", "heta_cells.tsv", "a3_decisions.tsv")) {
            out.put(name, rows(name).stream().filter(r -> heta.equals(r.get("heta_ref"))).toList());
        }
        return out.get("a3_decisions.tsv").isEmpty() ? Map.of() : out;
    }

    // ---------- turn C ----------

    /** v08: the closed Prompt 1 judgement of a HETA in its C message, when A1.primary is the basis run's. */
    List<String> cClosed(Prompt1TurnConfig config, String heta, Map<String, String> run) {
        Map<String, List<Map<String, String>>> b = primarySame(run) ? cBasis(heta) : Map.of();
        if (b.isEmpty()) {
            return List.of();
        }
        List<String> nm = new ArrayList<>(new TreeSet<>(newIds(run)));
        List<String> lines = new ArrayList<>(List.of("", config.text("p2C", Map.of("nm", nm.isEmpty() ? Prompt1Tsv.EMPTY : String.join(", ", nm)))));
        for (String name : List.of("heta_canon.tsv", "heta_cells.tsv", "a3_decisions.tsv")) {
            lines.add(name + " (closed):");
            List<String> head = config.headerColumns(name);
            b.get(name).forEach(r -> lines.add(String.join("\t", head.stream().map(h -> r.get(h)).toList())));
        }
        return lines;
    }

    /**
     * v08c: the evidence-basis rows that are new against the basis run, when a screening turn can replace the C turns: the
     * same A1.primary and candidates as the basis run, and a closed judgement for every candidate. Otherwise empty.
     */
    List<Map<String, String>> screenNew(Map<String, String> run) {
        if (!primarySame(run) || !sameAsBasis(run, List.of("a3_candidates.tsv"))) {
            return List.of();
        }
        if (Prompt1Tsv.rows(run.get("a3_candidates.tsv")).stream().anyMatch(c -> cBasis(c.get("heta_ref")).isEmpty())) {
            return List.of();
        }
        Set<List<String>> base = new HashSet<>();
        rows("a3_evidence_basis.tsv").forEach(r -> base.add(Arrays.asList(r.get("meaning_id"), r.get("role"), r.get("direction_id"))));
        return Prompt1Tsv.rows(run.get("a3_evidence_basis.tsv")).stream()
                .filter(r -> !base.contains(Arrays.asList(r.get("meaning_id"), r.get("role"), r.get("direction_id")))).toList();
    }

    /** v08c: the screening turn: per candidate HETA, could the new evidence change one of its closed Step 9–10 cells? */
    String screen(Prompt1TurnConfig config, String runLabel, Map<String, String> run, List<Map<String, String>> newRows) {
        List<Map<String, String>> candidates = Prompt1Tsv.rows(run.get("a3_candidates.tsv"));
        Map<String, Map<String, String>> meanings = Prompt1Tsv.byId(run.get("meanings.tsv"), "meaning_id");
        Map<String, Map<String, String>> observations = Prompt1Tsv.byId(run.get("observations.tsv"), "observation_id");
        List<String> lines = new ArrayList<>(List.of(config.text("p2Screen", Map.of("head", SCREEN_HEAD, "run", runLabel,
                "primary", candidates.isEmpty() ? "[]" : candidates.get(0).get("primary_ie_ref")))));
        for (Map<String, String> b : newRows) {
            Map<String, String> m = meanings.getOrDefault(b.get("meaning_id"), Map.of());
            String ftf = b.get("ftf_id");
            lines.add("- " + String.join(" | ", b.get("meaning_id"), b.get("role"), b.get("direction_id"),
                    ftf == null || ftf.isEmpty() ? Prompt1Tsv.EMPTY : ftf));
            for (String col : List.of("recognized_meaning", "source_excerpt", "qualifications")) {
                String own = b.get(col);
                String val = own != null && !own.isEmpty() ? own : m.getOrDefault(col, Prompt1Tsv.EMPTY);
                if (!col.equals("qualifications") || !(val.isEmpty() || val.equals(Prompt1Tsv.EMPTY))) {
                    lines.add("  " + col + ": " + val);
                }
            }
            Map<String, String> o = observations.get(m.getOrDefault("observation_id", ""));
            if (o != null) {
                lines.add("  observation " + o.get("observation_id") + ": " + o.get("source_value"));
            }
        }
        lines.addAll(List.of("", config.text("p2ScreenClosed")));
        for (Map<String, String> c : candidates) {
            String h = c.get("heta_ref");
            Map<String, List<Map<String, String>>> b = cBasis(h);
            Map<String, String> d = b.get("a3_decisions.tsv").get(0);
            lines.addAll(List.of("", "HETA " + h + " (" + d.get("heta_name") + "): " + d.get("classification")));
            b.get("heta_canon.tsv").forEach(x -> lines.add("  canon " + String.join(" | ", x.get("canonical_id"), x.get("kind"),
                    x.get("excerpt"), x.get("applicable"))));
            b.get("heta_cells.tsv").forEach(x -> lines.add("  cell " + String.join(" | ", x.get("canonical_id"), x.get("state"),
                    x.get("meaning_ids"), x.get("gap"))));
        }
        return String.join("\n", lines) + "\n";
    }

    /** The HETAs the screening sends to a full C turn, and the note; an unusable answer sends every HETA. */
    record Screened(Set<String> reassess, String note) {
    }

    static Screened screenResult(String answer, List<String> hetas) {
        Map<String, String> blocks = Prompt1TurnAnswers.blocks(answer == null ? "" : answer);
        Map<String, String> got = new HashMap<>();
        for (String l : Prompt2Py.splitLines(Prompt1Tsv.strip(blocks.getOrDefault("c_screen.tsv", ""), "\n"))) {
            if (l.isBlank() || l.strip().equals(SCREEN_HEAD)) {
                continue;
            }
            String[] c = l.split("\t", -1);
            if (c.length >= 2) {
                got.put(c[0].strip(), c[1].strip().toLowerCase(Locale.ROOT));
            }
        }
        if (!new TreeSet<>(got.keySet()).equals(new TreeSet<>(hetas)) || got.size() != hetas.size()
                || got.values().stream().anyMatch(v -> !v.equals("yes") && !v.equals("no"))) {
            return new Screened(new LinkedHashSet<>(hetas), "schifting niet bruikbaar; alle HETA's krijgen een volledige beurt");
        }
        Set<String> yes = new LinkedHashSet<>();
        hetas.stream().filter(h -> got.get(h).equals("yes")).forEach(h -> yes.add(h));
        List<String> rest = hetas.stream().filter(h -> !yes.contains(h)).toList();
        return new Screened(yes, "schifting: opnieuw beoordelen " + (yes.isEmpty() ? Prompt1Tsv.EMPTY : String.join(", ", yes))
                + "; Prompt 1-oordeel behouden: " + (rest.isEmpty() ? Prompt1Tsv.EMPTY : String.join(", ", rest)));
    }

    /**
     * v08: C of a core run for a HETA the basis run judged, with the same A1.primary: the canonical rows are the basis
     * rows; every cell stays the basis cell unless the model's cell cites new content; when no cell changed, the
     * decision row is the basis row too.
     */
    List<String> mergeC(Prompt1TurnConfig config, String heta, Map<String, String> blocks, Map<String, String> run) {
        Map<String, List<Map<String, String>>> b = cBasis(heta);
        if (b.isEmpty() || !primarySame(run)) {
            return List.of();
        }
        Set<String> nm = newIds(run);
        java.util.function.BiFunction<String, List<Map<String, String>>, String> asLines = (name, rs) -> String.join("\n",
                rs.stream().map(r -> String.join("\t", config.headerColumns(name).stream()
                        .map(h -> r.getOrDefault(h, Prompt1Tsv.EMPTY)).toList())).toList());
        blocks.put("heta_canon.tsv", asLines.apply("heta_canon.tsv", b.get("heta_canon.tsv")));
        Map<List<String>, Map<String, String>> mcell = new HashMap<>();
        String cellsHead = config.headers().get("heta_cells.tsv");
        List<String> cellCols = config.headerColumns("heta_cells.tsv");
        for (String l : Prompt2Py.splitLines(blocks.get("heta_cells.tsv"))) {
            if (!l.isBlank() && !l.equals(cellsHead)) {
                Map<String, String> r = Prompt1Tsv.zip(cellCols, l);
                mcell.put(Arrays.asList(r.get("canonical_id"), r.get("route")), r);
            }
        }
        Map<List<String>, Map<String, String>> bcell = new LinkedHashMap<>();  // a dict: one cell per canonical_id × route
        b.get("heta_cells.tsv").forEach(cell -> bcell.put(List.of(cell.get("canonical_id"), cell.get("route")), cell));
        List<Map<String, String>> out = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        for (Map.Entry<List<String>, Map<String, String>> e : bcell.entrySet()) {
            Map<String, String> cell = e.getValue();
            Map<String, String> m = mcell.get(e.getKey());
            Set<String> cited = new HashSet<>();
            if (m != null) {
                cited.addAll(Prompt1Tsv.commaList(m.get("meaning_ids")));
                cited.addAll(Prompt1Tsv.commaList(m.get("link_ids")));
            }
            if (m != null && cited.stream().anyMatch(id -> nm.contains(id))) {
                out.add(m);
                changed.add(cell.get("canonical_id"));
            } else {
                out.add(cell);
            }
        }
        blocks.put("heta_cells.tsv", asLines.apply("heta_cells.tsv", out));
        if (changed.isEmpty()) {
            blocks.put("a3_decisions.tsv", asLines.apply("a3_decisions.tsv", b.get("a3_decisions.tsv")));
            return List.of(heta + ": Prompt 1-oordeel overgenomen (geen cel noemt nieuwe inhoud)");
        }
        return List.of(heta + ": Prompt 1-cellen behouden, gewijzigd door nieuwe inhoud: " + String.join(", ", changed));
    }

    // ---------- small helpers ----------

    /** The data rows of an answer block without blank lines ({@code rows_of}). */
    private static List<String> modelRows(Map<String, String> blocks, String name) {
        List<String> lines = Prompt2Py.splitLines(Prompt1Tsv.strip(blocks.get(name), "\n"));
        return lines.stream().skip(1).filter(l -> !l.isBlank()).toList();
    }

    /** {@code rows(name)} of strip_measurements: the header (or doc 18's) and the non-blank data lines. */
    private static String[] blockRows(Map<String, String> headers, Map<String, String> blocks, String name) {
        List<String> lines = Prompt2Py.splitLines(Prompt1Tsv.strip(blocks.getOrDefault(name, ""), "\n"));
        return new String[]{lines.isEmpty() ? headers.get(name) : lines.get(0)};
    }

    private static List<String> body(Map<String, String> blocks, String name) {
        return modelRows(blocks, name);
    }

    private static String joinLines(String head, List<String> rows) {
        List<String> out = new ArrayList<>(List.of(head));
        out.addAll(rows);
        return String.join("\n", out);
    }

    private static String key(String line) {
        return line.split("\t", -1)[0];
    }

    private static Map<String, String> byKey(List<String> lines) {
        Map<String, String> out = new LinkedHashMap<>();
        lines.forEach(l -> out.put(key(l), l));
        return out;
    }

    private static Set<String> minus(Set<String> a, Set<String> b) {
        Set<String> out = new HashSet<>(a);
        out.removeAll(b);
        return out;
    }
}
