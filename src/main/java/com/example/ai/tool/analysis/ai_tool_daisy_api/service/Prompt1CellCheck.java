package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnAnswers.FileWrite;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnAnswers.Ingested;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnAnswers.RefusedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turn A2v, the Step 4 cell check (Jan's daisy_preload.py v09i–v09u, SM v0.151–v0.157, Step 4 point 6). After A2 the
 * backend selects the cells whose status decides a membership ({@link #decisiveCells}); the model judges them again with
 * a literal quote; the backend verifies each quote ({@link #quoteFound}) and writes the final status into
 * ie_ftf_cells.tsv, after which the IE candidates are derived again. Without a decisive cell there is no model call
 * ({@link #backendAnswer}).
 */
final class Prompt1CellCheck {

    static final String FILE = "ie_cell_check.tsv";
    /** One element row of R5:ELEM with its role and canonical phrase (Jan's {@code ELEM_FULL}). */
    private static final Pattern ELEM_FULL = Pattern.compile(
            "^-\\s*(\\d+\\.\\d+-A(\\d+)-([EQC])\\d+)\\s*\\|\\s*(\\w+)\\s*\\|\\s*(required|not required)\\s*\\|\\s*\"?(.*?)\"?\\s*(?:\\|[^|\\n]*)?$",
            Pattern.MULTILINE | Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern NON_WORD = Pattern.compile("[\\W_]+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern ELLIPSIS = Pattern.compile("…|\\.\\.\\.");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private Prompt1CellCheck() {
    }

    /** One cell of Step 4: IE × FTF × element row. */
    record Cell(String ie, String ftf, String element) {
        String label() {
            return ie + " × " + ftf + " × " + element;
        }
    }

    /** One IE's R5:ELEM block: alternative → its required row IDs, and row ID → {role, canonical phrase}. */
    record Elements(Map<String, List<String>> required, Map<String, String[]> rows) {
    }

    /** Jan's {@code r5_required}: the required rows per alternative and the role and phrase of every row of one IE. */
    static Elements r5Required(String text, String ie) {
        Map<String, List<String>> required = new LinkedHashMap<>();
        Map<String, String[]> rows = new LinkedHashMap<>();
        Matcher m = ELEM_FULL.matcher(Objects.toString(text, ""));
        while (m.find()) {
            String id = m.group(1);
            if (!id.startsWith(ie + "-")) {
                continue;
            }
            rows.put(id, new String[]{m.group(4), m.group(6).strip()});
            if ("required".equals(m.group(5))) {
                required.computeIfAbsent(m.group(2), alt -> new ArrayList<>()).add(id);
            }
        }
        return new Elements(required, rows);
    }

    /**
     * v09i/v09j/v09n/v09u (Step 4 point 6): the cells whose status decides a membership. Per passing IE × FTF pair and
     * per alternative named in its element_ids: every required cell of an alternative whose required cells are all S,
     * and the one open cell of an alternative whose other required cells are all S. v09j: an open cell of an IE that is
     * already a candidate is left out unless its FTF is dominant. v09n (lenient rule): a cell A2 judged S is not sent;
     * v09u (strict rule): except the cells of a full membership of a dominant FTF through an alternative without a
     * connection (no C row). In IE order, then core-filter order.
     *
     * @param required IE → alternative → required row IDs (IEs with a passing core-filter row)
     * @param dominant the dominant FTFs
     */
    static List<Cell> decisiveCells(List<String> ies, String coreFilter, String cells, Map<String, Map<String, List<String>>> required,
                                    Set<String> dominant) {
        return decisiveCells(ies, coreFilter, cells, required, null, dominant);
    }

    /** @param only the FTFs to look at (a Prompt 2 core run: those new content changed, v08); null = every FTF */
    static List<Cell> decisiveCells(List<String> ies, String coreFilter, String cells, Map<String, Map<String, List<String>>> required,
                                    Set<String> only, Set<String> dominant) {
        Map<Cell, String> status = new HashMap<>();
        for (Map<String, String> c : Prompt1Tsv.rows(cells)) {
            status.put(new Cell(c.get("ie_ref"), c.get("ftf_id"), c.get("element_id")), c.getOrDefault("status", "").strip());
        }
        record Pick(Cell cell, boolean member, boolean noConnection) {
        }
        List<Pick> out = new ArrayList<>();
        for (Map<String, String> k : Prompt1Tsv.rows(coreFilter)) {
            String ie = k.get("ie_ref");
            String ftf = k.get("ftf_id");
            if (!"yes".equals(k.getOrDefault("passes", "").strip()) || !required.containsKey(ie) || (only != null && !only.contains(ftf))) {
                continue;
            }
            List<String> alternatives = new ArrayList<>();
            for (String element : Prompt1Tsv.commaList(k.get("element_ids"))) {
                String[] p = element.split("-", -1);
                if (element.startsWith(ie + "-") && p.length == 3 && p[1].length() > 1 && p[1].substring(1).chars().allMatch(Character::isDigit)
                        && !alternatives.contains(p[1].substring(1))) {
                    alternatives.add(p[1].substring(1));
                }
            }
            alternatives.sort(Comparator.comparingInt(alt -> Integer.parseInt(alt)));
            for (String alt : alternatives) {
                List<String> rows = required.get(ie).getOrDefault(alt, List.of());
                if (rows.isEmpty() || rows.stream().anyMatch(r -> !status.containsKey(new Cell(ie, ftf, r)))) {
                    continue;  // a missing cell is reported by derive_ie_candidates
                }
                List<String> open = rows.stream().filter(r -> !"S".equals(status.get(new Cell(ie, ftf, r)))).toList();
                List<String> pick = open.isEmpty() ? rows : open.size() == 1 ? open : List.of();
                boolean noConnection = rows.stream().noneMatch(r -> r.contains("-C"));
                for (String r : pick) {
                    Pick p = new Pick(new Cell(ie, ftf, r), open.isEmpty(), noConnection);
                    if (!out.contains(p)) {
                        out.add(p);
                    }
                }
            }
        }
        Set<String> candidates = new HashSet<>();
        out.stream().filter(p -> p.member()).forEach(p -> candidates.add(p.cell().ie()));
        LinkedHashSet<Cell> kept = new LinkedHashSet<>();
        for (Pick p : out) {
            boolean v09j = p.member() || !candidates.contains(p.cell().ie()) || dominant.contains(p.cell().ftf());
            boolean lenient = !"S".equals(status.get(p.cell()))
                    || (p.member() && p.noConnection() && dominant.contains(p.cell().ftf()));
            if (v09j && lenient) {
                kept.add(p.cell());
            }
        }
        List<Cell> sorted = new ArrayList<>(kept);
        sorted.sort(Comparator.comparingInt(c -> ies.contains(c.ie()) ? ies.indexOf(c.ie()) : 99));
        return sorted;
    }

    /**
     * The cells of the A2v turn (Jan's {@code cell_check_targets}): those of an ie_cell_check.tsv already written in this
     * run (a repeated ingest keeps its set), otherwise the decisive cells of the closed Step 4 files.
     *
     * @param elemTexts IE → the text of its R5:ELEM key
     */
    static List<Cell> targets(List<String> ies, Map<String, String> files, Map<String, String> elemTexts) {
        return targets(ies, files, elemTexts, null);
    }

    /** @param only the FTFs whose cells may be decisive (a Prompt 2 core run: the delta FTFs); null = every FTF */
    static List<Cell> targets(List<String> ies, Map<String, String> files, Map<String, String> elemTexts, Set<String> only) {
        String written = files.get(FILE);
        if (written != null) {
            List<Cell> previous = stripped(written).stream()
                    .map(r -> new Cell(r.get("ie_ref"), r.get("ftf_id"), r.get("element_id"))).toList();
            if (!previous.isEmpty()) {
                return previous;
            }
        }
        String core = files.get("ie_core_filter.tsv");
        Map<String, Map<String, List<String>>> required = new HashMap<>();
        Prompt1Tsv.rows(core).stream().filter(r -> "yes".equals(r.getOrDefault("passes", "").strip()))
                .map(r -> r.get("ie_ref")).distinct()
                .forEach(ie -> required.put(ie, r5Required(elemTexts.get(ie), ie).required()));
        return decisiveCells(ies, core, files.get("ie_ftf_cells.tsv"), required, only,
                new HashSet<>(Prompt1TurnRules.dominantFtfs(files.get("priority.tsv"))));
    }

    /** The meanings and links a cell of this FTF may cite: its members and context, the links that touch them and the
     * meanings at their other end (6.1 A). */
    record Scope(Set<String> meanings, Set<String> links) {
    }

    static Scope ftfScope(Map<String, Map<String, String>> directions, List<Map<String, String>> links, String ftf) {
        Map<String, String> d = directions.getOrDefault(Prompt1Tsv.directionOf(ftf), Map.of());
        Set<String> own = new HashSet<>(Prompt1Tsv.commaList(d.get("member_ids")));
        own.addAll(Prompt1Tsv.commaList(d.get("context_ids")));
        Set<String> linkIds = new HashSet<>();
        Set<String> meanings = new HashSet<>(own);
        for (Map<String, String> l : links) {
            if (own.contains(l.get("from_meaning_id")) || own.contains(l.get("to_meaning_id"))) {
                linkIds.add(l.get("link_id"));
            }
        }
        for (Map<String, String> l : links) {
            if (linkIds.contains(l.get("link_id"))) {
                meanings.add(l.get("from_meaning_id"));
                meanings.add(l.get("to_meaning_id"));
            }
        }
        return new Scope(meanings, linkIds);
    }

    /** Lower case without non-word characters and underscores (Jan's {@code _loose}). */
    static String loose(String s) {
        return NON_WORD.matcher(Objects.toString(s, "").toLowerCase(Locale.ROOT)).replaceAll("");
    }

    /**
     * True when every part of the quote (split at … or ...; parts of three characters or more after {@link #loose}) is
     * in one of the texts, ignoring capitals, spaces and punctuation.
     */
    static boolean quoteFound(String quote, List<String> texts) {
        List<String> parts = Arrays.stream(ELLIPSIS.split(Objects.toString(quote, ""), -1)).map(p -> loose(p))
                .filter(p -> p.length() >= 3).toList();
        List<String> loose = texts.stream().map(t -> loose(t)).toList();
        return !parts.isEmpty() && parts.stream().allMatch(p -> loose.stream().anyMatch(t -> t.contains(p)));
    }

    /** The answer of a question observation ("" when it is no JSON object; Jan's {@code obs_answer_of}). */
    static String answerOf(Map<String, String> observation) {
        try {
            JsonNode node = MAPPER.readTree(observation.getOrDefault("source_value", ""));
            if (node == null || !node.isObject()) {
                return "";
            }
            JsonNode answer = node.get("answer");
            return answer == null ? "" : answer.isNull() ? "None" : answer.isTextual() ? answer.textValue() : answer.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** v09j: an observation of a short answer (e.g. "ja"), whose content is in its question. */
    static boolean shortAnswer(Map<String, String> observation) {
        return "question_response".equals(observation.get("record_type")) && loose(answerOf(observation)).length() <= 20;
    }

    /** v09i: the A2v answer when there is no decisive cell (no model call): the header of ie_cell_check.tsv only. */
    static String backendAnswer(Prompt1TurnConfig config) {
        return "```" + FILE + "\n" + config.headers().get(FILE) + "\n```";
    }

    /**
     * Jan's {@code ingest_a2v}: checks the answer against the listed cells (one row each, status S, NE or C), verifies
     * each S or C quote against the cited meanings and links of the FTF's scope and the cited meanings' observations (an
     * unverifiable quote makes the cell NE), writes the final status into ie_ftf_cells.tsv and ie_cell_check.tsv with
     * the backend's result per cell. The caller derives the IE candidates again.
     */
    static Ingested ingest(Prompt1TurnConfig config, String answer, Map<String, String> files, List<Cell> expected) {
        Prompt1TurnAnswers.refuseIncomplete("A2v", answer);
        Map<String, String> blocks = Prompt1TurnAnswers.blocks(answer);
        if (!blocks.containsKey(FILE)) {
            throw new RefusedException("answer lacks block(s): " + FILE);
        }
        String header = config.headers().get(FILE);
        List<String> head = List.of(header.split("\t", -1));
        List<String> lines = Prompt1TurnAnswers.stripNewlines(blocks.get(FILE)).lines().filter(l -> !l.isBlank()).toList();
        if (lines.isEmpty() || !Arrays.stream(lines.get(0).split("\t", -1)).map(x -> x.strip()).limit(9).toList()
                .equals(head.subList(0, 9))) {
            throw new RefusedException(FILE + ": header differs from doc 18:\n  got      " + (lines.isEmpty() ? "" : lines.get(0))
                    + "\n  expected " + header);
        }
        Map<Cell, Map<String, String>> got = new HashMap<>();
        List<String> extra = new ArrayList<>();
        for (String line : lines.subList(1, lines.size())) {
            List<String> c = new ArrayList<>(Arrays.stream(line.split("\t", -1)).map(x -> x.strip()).toList());
            if (c.size() == head.size() - 1) {
                c.add(Prompt1Tsv.EMPTY);
            }
            if (c.size() != head.size()) {
                throw new RefusedException(FILE + ": " + c.size() + " columns instead of " + head.size() + ": "
                        + line.substring(0, Math.min(80, line.length())));
            }
            Map<String, String> r = new LinkedHashMap<>();
            for (int i = 0; i < head.size(); i++) {
                r.put(head.get(i), c.get(i));
            }
            Cell k = new Cell(r.get("ie_ref"), r.get("ftf_id"), r.get("element_id"));
            if (!expected.contains(k)) {
                extra.add(k.ie() + "×" + k.ftf() + "×" + k.element());
                continue;
            }
            if (!List.of("S", "NE", "C").contains(r.get("status"))) {
                throw new RefusedException(FILE + ": " + k.label() + ": status '" + r.get("status") + "' (use S, NE or C)");
            }
            got.put(k, r);
        }
        List<String> lost = expected.stream().filter(k -> !got.containsKey(k)).map(k -> k.label()).toList();
        if (!lost.isEmpty()) {
            throw new RefusedException(FILE + ": no row for the cell(s) " + String.join("; ", lost)
                    + ". Write exactly one row per listed cell.");
        }
        Map<String, Map<String, String>> directions = Prompt1Tsv.byId(files.get("directions.tsv"), "direction_id");
        List<Map<String, String>> links = Prompt1Tsv.rows(files.get("links.tsv"));
        Map<String, Map<String, String>> linkById = Prompt1Tsv.byId(files.get("links.tsv"), "link_id");
        Map<String, Map<String, String>> meanings = Prompt1Tsv.byId(files.get("meanings.tsv"), "meaning_id");
        Map<String, String> observationText = new HashMap<>();
        Prompt1Tsv.rows(files.get("observations.tsv"))
                .forEach(o -> observationText.put(o.get("observation_id"), Prompt1TurnInventory.fullText(o)));
        List<String> cellLines = Prompt1TurnAnswers.stripNewlines(files.get("ie_ftf_cells.tsv")).lines().toList();
        List<String> cellHead = List.of(cellLines.get(0).split("\t", -1));
        LinkedHashMap<Cell, Map<String, String>> before = new LinkedHashMap<>();
        for (String line : cellLines.subList(1, cellLines.size())) {
            String[] cells = line.split("\t", -1);
            Map<String, String> c = new LinkedHashMap<>();
            for (int i = 0; i < cellHead.size() && i < cells.length; i++) {
                c.put(cellHead.get(i), cells[i]);
            }
            before.put(new Cell(c.get("ie_ref"), c.get("ftf_id"), c.get("element_id")), c);
        }
        List<String> outRows = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        List<String> down = new ArrayList<>();
        for (Cell k : expected) {
            Map<String, String> r = new LinkedHashMap<>(got.get(k));
            Map<String, String> cell = before.get(k);
            String old = cell != null ? Objects.toString(cell.get("status"), "").strip() : Prompt1Tsv.EMPTY;
            String status = r.get("status");
            String why = "";
            if (status.equals("S") || status.equals("C")) {
                Scope scope = ftfScope(directions, links, k.ftf());
                List<String> cited = Prompt1Tsv.commaList(r.get("meaning_ids")).stream()
                        .filter(x -> scope.meanings().contains(x) && meanings.containsKey(x)).toList();
                List<String> citedLinks = Prompt1Tsv.commaList(r.get("link_ids")).stream()
                        .filter(x -> scope.links().contains(x) && linkById.containsKey(x)).toList();
                List<String> texts = new ArrayList<>();
                cited.forEach(x -> texts.add(meanings.get(x).getOrDefault("source_excerpt", "")));
                citedLinks.forEach(x -> texts.add(linkById.get(x).getOrDefault("source_excerpt", "")));
                for (String x : cited) {
                    List<String> observations = new ArrayList<>(List.of(Objects.toString(meanings.get(x).get("observation_id"), "")));
                    observations.addAll(Prompt1Tsv.commaList(meanings.get(x).get("carrier_observation_ids")));
                    observations.forEach(o -> texts.add(observationText.getOrDefault(o, "")));
                }
                String quote = r.get("quote");
                if (quote.isEmpty() || quote.equals(Prompt1Tsv.EMPTY)) {
                    why = "geen citaat";
                } else if (cited.isEmpty()) {
                    why = "geen betekenis van deze FTF genoemd";
                } else if (!quoteFound(quote, texts)) {
                    why = "citaat niet in de genoemde fragmenten";
                }
                if (!why.isEmpty()) {
                    status = "NE";
                    down.add(k.label() + " (" + why + ")");
                }
            }
            r.put("status", status);
            if (status.equals("NE") && isEmpty(r.get("missing"))) {
                r.put("missing", why.isEmpty() ? Prompt1Tsv.EMPTY : "geen controleerbare cliënttegenhanger (" + why + ")");
            }
            r.put("result", (status.equals(old) ? "bevestigd" : "gewijzigd " + old + "→" + status)
                    + (why.isEmpty() ? "" : " (citaat: " + why + ")"));
            if (!status.equals(old)) {
                changed.add(k.label() + " " + old + "→" + status);
            }
            if (cell != null) {
                cell.put("status", status);
                if (status.equals("NE")) {
                    cell.put("meaning_ids", Prompt1Tsv.EMPTY);
                    cell.put("link_ids", Prompt1Tsv.EMPTY);
                    cell.put("basis", Prompt1Tsv.EMPTY);
                    cell.put("missing", !isEmpty(r.get("missing")) ? r.get("missing") : cell.getOrDefault("missing", Prompt1Tsv.EMPTY));
                    cell.put("counterclaims", Prompt1Tsv.EMPTY);
                } else {
                    cell.put("meaning_ids", orEmpty(r.get("meaning_ids")));
                    cell.put("link_ids", orEmpty(r.get("link_ids")));
                    cell.put("missing", Prompt1Tsv.EMPTY);
                    cell.put("basis", !isEmpty(r.get("basis")) ? r.get("basis") : cell.getOrDefault("basis", Prompt1Tsv.EMPTY));
                    cell.put("counterclaims", status.equals("S") ? Prompt1Tsv.EMPTY
                            : !Prompt1Tsv.commaList(cell.get("counterclaims")).isEmpty() ? cell.get("counterclaims") : r.get("meaning_ids"));
                }
            }
            outRows.add(String.join("\t", head.stream().map(h -> orEmpty(r.get(h)).replace("\t", " ")).toList()));
        }
        StringBuilder newCells = new StringBuilder(cellLines.get(0));
        before.values().forEach(c -> newCells.append('\n').append(String.join("\t", cellHead.stream().map(h -> orEmpty(c.get(h))).toList())));
        List<String> check = new ArrayList<>(List.of(header));
        check.addAll(outRows);
        List<FileWrite> writes = List.of(new FileWrite("ie_ftf_cells.tsv", newCells + "\n", false),
                new FileWrite(FILE, String.join("\n", check) + "\n", false));
        List<String> notes = new ArrayList<>();
        notes.add("celtoets: " + expected.size() + " beslissende cel(len) getoetst, " + changed.size() + " gewijzigd"
                + (changed.isEmpty() ? "" : ": " + String.join("; ", changed)));
        if (!down.isEmpty()) {
            notes.add("citaat niet gevonden, NE: " + String.join("; ", down));
        }
        if (!extra.isEmpty()) {
            notes.add("regels buiten de lijst genegeerd: " + String.join(", ", extra));
        }
        return new Ingested(writes, config.turns().get("A2v").closeSteps(), notes);
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty() || Prompt1Tsv.EMPTY.equals(value);
    }

    private static String orEmpty(String value) {
        return value == null || value.isEmpty() ? Prompt1Tsv.EMPTY : value;
    }

    /** Rows with stripped values, missing cells as "—" (Jan's {@code tsv_rows}). */
    private static List<Map<String, String>> stripped(String text) {
        List<Map<String, String>> out = new ArrayList<>();
        for (Map<String, String> row : Prompt1Tsv.rows(text)) {
            Map<String, String> r = new LinkedHashMap<>();
            row.forEach((k, v) -> r.put(k, v.strip()));
            out.add(r);
        }
        return out;
    }
}
