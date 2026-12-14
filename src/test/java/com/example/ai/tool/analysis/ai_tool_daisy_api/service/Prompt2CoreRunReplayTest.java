package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt1RunFileEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt1ExperimentResult;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt1ExperimentResult.CallUsage;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1ExperimentService.IntakeFile;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Replay of Jan's Prompt 2 core runs (p2_run_core.py v0.5 on daisy_preload.py v09y, incremental): the Prompt 1 runner
 * on top of his Prompt 1 basis run, with the client's personal data, intake and his A4e observations, and a model that
 * answers each turn with his recorded answer. The run must give his working files, prompts, SM cuts and final JSON.
 * Needs Jan's package (PROMPT2_PACKAGE_DIR), the v0.157 sources (KNOWLEDGE_MARKDOWN_DIR) and a turn configuration with
 * the core-run texts (PROMPT1_TURNS_CONFIG); skipped otherwise. Only names and counts are reported, never client text.
 */
class Prompt2CoreRunReplayTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void theCoreRunOfKlaasGivesJansRun13() throws Exception {
        replay("KLAAS_TEST_01", "pg_run45", 39, "p2_run13", false);
    }

    @Test
    void theCoreRunOfIsabellWithItsA1RepairGivesJansRun02() throws Exception {
        replay("ISABELL_TEST_01", "pg_run21", 5, "p2_run02", true);
    }

    /**
     * @param currentDoc18 whether Jan's run used the doc 18 of the v0.157 sources: Klaas's p2_run13 (26 Nov) predates its
     *                     v0.157 cell-check wording, so its doc 18 blocks are not compared (Isabell's p2_run02 checks them)
     */
    private void replay(String caseId, String basisRun, int a4eRun, String coreRun, boolean currentDoc18)
            throws Exception {
        Path cases = Prompt2TestFiles.janCase(caseId);
        Path jan = cases.resolve(coreRun);
        Path sources = Prompt1TestFiles.dir("KNOWLEDGE_MARKDOWN_DIR");
        Prompt1Release release = Prompt1TestFiles.release(sources, Map.of());
        org.junit.jupiter.api.Assumptions.assumeTrue(release.config().texts().keySet().containsAll(Prompt1P2Basis.TEXTS),
                "PROMPT1_TURNS_CONFIG has no Prompt 2 core-run texts");

        Map<String, Prompt1RunFileEntity> stored = new ConcurrentHashMap<>();
        Prompt1RunFiles runFiles = new Prompt1RunFiles(Prompt1TestFiles.repository(stored));
        Prompt1TurnRunService service = Prompt2TestFiles.turnRunService(null, sources, runFiles, jan);

        Map<String, String> basisFiles = Prompt2TestFiles.janBasisFiles(caseId, basisRun);
        Prompt2Core.Input core = Prompt2Core.input(basisRun, basisFiles, Prompt2TestFiles.janRelease(),
                Prompt2TestFiles.janModule(Prompt2TestFiles.janModuleRun(caseId, String.format("p2_modules_run%02d", a4eRun)), "A4e"),
                Prompt2TestFiles.janLock(caseId, a4eRun));
        assertEquals(List.of(), core.notes(), "every measurement reference has its module output");
        Prompt1P2Basis basis = core.basis();
        List<IntakeFile> intake = new ArrayList<>(Prompt2TestFiles.janIntake(caseId, basisRun));
        intake.add(core.a4eSource());

        List<String> labels = new CopyOnWriteArrayList<>();
        Prompt1TurnRunService.Model model = (turn, label, instructions, input, previous) -> {
            labels.add(label);
            try {
                String answer;
                if (label.contains("repair")) {
                    String n = label.substring(label.lastIndexOf(' ') + 1);
                    answer = Files.readString(jan.resolve("prompts/antwoord_" + turn + "_repair" + n + ".txt"));
                } else if (previous == null) {
                    assertEquals(Files.readString(jan.resolve("prompts/" + turn + ".sm.txt")), instructions, "SM cut " + turn);
                    Path first = jan.resolve("prompts/antwoord_" + turn + "_poging1.txt");
                    answer = Files.readString(Files.exists(first) ? first : jan.resolve("prompts/antwoord_" + turn + ".txt"));
                } else {
                    fail("no correction in Jan's run: " + label);
                    return null;
                }
                return new Prompt1TurnRunService.Answer(answer, "resp_" + label.replace(' ', '_'),
                        CallUsage.builder().call(label).inputTokens(input.length() / 4).build());
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        };

        Prompt1ExperimentResult result = service.run(coreRun, intake, release, model, service.plan(null), phase -> { }, basis);

        List<String> differences = new ArrayList<>();
        List<String> compared = new ArrayList<>();
        try (Stream<Path> list = Files.list(jan.resolve("prompts"))) {
            for (Path file : list.sorted().toList()) {
                String name = file.getFileName().toString();
                if (!name.endsWith(".txt") || name.endsWith(".sm.txt") || name.equals("model.txt")) {
                    continue;
                }
                String ours = runFiles.has(coreRun, "prompts/" + name) ? runFiles.require(coreRun, "prompts/" + name) : null;
                boolean keys = !name.startsWith("antwoord_");
                difference("prompts/" + name, keys ? withoutKeyTexts(Files.readString(file), currentDoc18) : Files.readString(file),
                        ours == null ? null : keys ? withoutKeyTexts(ours, currentDoc18) : ours).ifPresent(d -> differences.add(d));
                compared.add("prompts/" + name);
            }
        }
        assertNull(result.getError(), result.getError() + "; " + differences);
        try (Stream<Path> list = Files.list(jan)) {
            for (Path file : list.filter(path -> path.toString().endsWith(".tsv")).sorted().toList()) {
                String name = file.getFileName().toString();
                if (List.of("retrieval_log.tsv", "usage.tsv").contains(name)) {
                    continue;
                }
                difference(name, Files.readString(file), runFiles.has(coreRun, name) ? runFiles.require(coreRun, name) : null)
                        .ifPresent(d -> differences.add(d));
                compared.add(name);
            }
        }
        assertEquals(List.of(), differences);
        assertEquals(MAPPER.readTree(Files.readString(jan.resolve("output_controle.json"))), result.getResult(), "output_controle.json");
        assertEquals(MAPPER.readTree(Files.readString(jan.resolve("output.json"))), result.getProductionResult(), "output.json");
        java.util.function.Function<String, List<String>> reads = log -> Prompt1Tsv.rows(log).stream()
                .map(row -> row.get("step") + " " + (row.get("query").contains(Prompt1SourcePackageService.R4_LOOKUP_PREFIX.substring("R4:".length()))
                        ? "R4 lookup" : row.get("query"))).toList();
        assertEquals(reads.apply(Files.readString(jan.resolve("retrieval_log.tsv"))), reads.apply(runFiles.require(coreRun, "retrieval_log.tsv")),
                "retrieval_log.tsv: the same reads in the same order");
        try (Stream<Path> list = Files.list(jan.resolve("prompts"))) {
            assertEquals(list.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".sm.txt")
                    || name.matches(".+_repair\\d+\\.txt") && !name.startsWith("antwoord_")).count(), labels.size(),
                    "one model call per prompt of Jan's run");
        }
        // what Prompt 1 concluded stays: every basis meaning, link, grouping decision and canonical HETA row is in the core run
        for (String name : List.of("meanings.tsv", "links.tsv", "grouping.tsv", "heta_canon.tsv")) {
            Set<String> now = new HashSet<>(Prompt2Py.splitLines(runFiles.require(coreRun, name)));
            assertTrue(now.containsAll(Prompt2Py.splitLines(basis.text(name))), name + ": every basis row unchanged");
        }
        System.out.printf("Core run %s: %d model calls %s, %d files identical to Jan's%n", coreRun, labels.size(), labels, compared.size());
    }



    /** Equal texts, or the first differing line by number only (no client text in the report). */
    private static Optional<String> difference(String name, String expected, String actual) {
        if (actual == null) {
            return Optional.of(name + ": missing");
        }
        if (expected.equals(actual)) {
            return Optional.empty();
        }
        String[] e = expected.split("\n", -1);
        String[] a = actual.split("\n", -1);
        for (int i = 0; i < Math.min(e.length, a.length); i++) {
            if (!e[i].equals(a[i])) {
                int c = 0;
                while (c < Math.min(e[i].length(), a[i].length()) && e[i].charAt(c) == a[i].charAt(c)) {
                    c++;
                }
                return Optional.of(name + ": line " + (i + 1) + " differs at column " + (c + 1) + " (lengths " + e[i].length() + "/" + a[i].length() + ")");
            }
        }
        return Optional.of(name + ": " + e.length + " lines expected, " + a.length + " found");
    }

    private static final java.util.regex.Pattern KEY_BLOCK = java.util.regex.Pattern.compile(
            "^(=== (STEP \\d+ KEYS|STEP 4: R4 LOOKUP|STEP 4: IE .*|IE .*|R4 ENTRIES OF THE CANDIDATE IEs) ===|STEP 9 KEYS.*)$");
    private static final String DOC18_BLOCK = "=== WORKING-FILE FORMAT";
    private static final java.util.regex.Pattern KEY_END = java.util.regex.Pattern.compile("^(=== |CLOSED PROMPT 1 JUDGEMENT|SIGNALS \\()");

    /**
     * A prompt without the source passages of its keys: Jan's index stores document text differently from our
     * knowledge tables (heading paths, joined lines; see Prompt1TurnMessagesReplayTest), so a key block keeps its
     * header and its KEY: lines (which keys, in which order) and drops the passage text. The R4 lookup keeps only its
     * header (Jan's index flattens that table). Without {@code doc18}, the doc 18 block keeps only its header too.
     */
    static String withoutKeyTexts(String prompt, boolean doc18) {
        StringBuilder out = new StringBuilder();
        boolean inKeys = false;
        boolean r4 = false;
        for (String line : prompt.split("\n", -1)) {
            if (KEY_BLOCK.matcher(line).matches() || (!doc18 && line.startsWith(DOC18_BLOCK))) {
                inKeys = true;
                r4 = line.contains("R4 LOOKUP") || line.startsWith(DOC18_BLOCK);
                out.append(line).append('\n');
                continue;
            }
            if (inKeys && KEY_END.matcher(line).find()) {
                inKeys = false;
            }
            if (!inKeys) {
                out.append(line).append('\n');
            } else if (!r4 && line.startsWith("KEY: ")) {
                out.append(line, 0, line.contains(" | ") ? line.indexOf(" | ") : line.length()).append('\n');  // Jan's index joins passage text to it
            }
        }
        return out.toString();
    }
}
