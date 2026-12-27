package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt1RunEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt1RunEntity.Status;
import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt1RunFileEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt2RunEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt1ExperimentResult.CallUsage;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.Prompt1RunRepository;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.Prompt2RunRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Replay of a whole Prompt 2 run through the run service, as Jan's p2_run_all.py makes it: every model call (module
 * turns and core turns) is answered with his recorded answer, and the run must end VALID with his final files. Isabell:
 * modules from p2_modules_run04 (A4c, which is not ported yet, taken from his run), A4e from run05, the core run from
 * p2_run02 on her Prompt 1 run pg_run21, A5 from run06, final p2_final_run02. Ours runs all of it under one run, so the
 * control file names that run where his names his separate runs. Needs Jan's package, the v0.157 sources and a turn
 * configuration with the core-run texts; skipped otherwise. Only names and counts are reported, never client text.
 */
class Prompt2RunServiceReplayTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ISABELL = "ISABELL_TEST_01";

    /**
     * In parallel (A4a–A4d at once, A4a's turns 6 at once: the defaults) and one after the other (Jan's order): each
     * gives Jan's files, and both make the same calls in the same order.
     */
    @Test
    void isabellsWholeRunGivesJansFinalRun02() throws Exception {
        List<String> parallel = replay(true, 6);
        List<String> sequential = replay(false, 1);
        assertEquals(sequential, parallel, "the same calls in the same order");
    }

    /** The whole run, checked against Jan's files; returns the labels of its calls in the order they are listed. */
    private List<String> replay(boolean parallelModules, int turnConcurrency) throws Exception {
        Path sources = Prompt1TestFiles.dir("KNOWLEDGE_MARKDOWN_DIR");
        Prompt1Release prompt1Release = Prompt1TestFiles.release(sources, Map.of());
        Assumptions.assumeTrue(prompt1Release.config().texts().keySet().containsAll(Prompt1P2Basis.TEXTS),
                "PROMPT1_TURNS_CONFIG has no Prompt 2 core-run texts");
        Path core = Prompt2TestFiles.janCase(ISABELL).resolve("p2_run02");
        List<Path> moduleRuns = List.of(4, 5, 6).stream()
                .map(n -> Prompt2TestFiles.janModuleRun(ISABELL, String.format("p2_modules_run%02d", n))).toList();

        Prompt1OpenAiCaller caller = mock(Prompt1OpenAiCaller.class);
        when(caller.askStructured(any(), any(), any(), any(), any(), any(), any(), any(), anyLong())).thenAnswer(call -> {
            String label = call.getArgument(0);
            for (Path dir : moduleRuns) {
                Path answer = dir.resolve("antwoord_" + label + ".txt");
                if (Files.exists(answer)) {
                    return answer(label, Prompt2Text.read(Files.readString(answer)));
                }
            }
            throw new AssertionError("no recorded answer for " + label);
        });
        when(caller.ask(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            String turn = call.getArgument(0);
            String label = call.getArgument(1);
            Path prompts = core.resolve("prompts");
            if (label.contains("repair")) {
                return answer(label, Files.readString(prompts.resolve("antwoord_" + turn + "_repair" + label.substring(label.lastIndexOf(' ') + 1) + ".txt")));
            }
            if (call.getArgument(4) != null) {
                throw new AssertionError("no correction in Jan's run: " + label);
            }
            Path first = prompts.resolve("antwoord_" + turn + "_poging1.txt");
            return answer(label, Files.readString(Files.exists(first) ? first : prompts.resolve("antwoord_" + turn + ".txt")));
        });

        Map<String, Prompt1RunFileEntity> files = new ConcurrentHashMap<>();
        Prompt1RunFiles runFiles = new Prompt1RunFiles(Prompt1TestFiles.repository(files));
        Prompt2TestFiles.janBasisFiles(ISABELL, "pg_run21").forEach((name, text) -> runFiles.write("pg_run21", name, text));
        Prompt1RunEntity basis = Prompt1RunEntity.builder().id("pg_run21").status(Status.VALID).createdAt(LocalDateTime.now())
                .model("replay").reasoningEffort("A1=high,A2=high,rest=medium").releaseName("P1-v0.156").clientId(ISABELL).build();
        Prompt1RunRepository prompt1Runs = mock(Prompt1RunRepository.class);
        when(prompt1Runs.findFirstByClientIdAndStatusInOrderByCreatedAtDesc(any(), any())).thenAnswer(call ->
                ((Collection<?>) call.getArgument(1)).contains(Status.VALID) ? Optional.of(basis) : Optional.empty());
        Map<String, Prompt2RunEntity> stored = new LinkedHashMap<>();
        Prompt2RunRepository runs = mock(Prompt2RunRepository.class);
        when(runs.save(any())).thenAnswer(call -> {
            Prompt2RunEntity run = call.getArgument(0);
            stored.put(run.getId(), run);
            return run;
        });
        when(runs.findById(any())).thenAnswer(call -> Optional.ofNullable(stored.get((String) call.getArgument(0))));
        when(runs.findFirstByClientIdAndStatusInOrderByCreatedAtDesc(any(), any())).thenReturn(Optional.empty());

        Prompt2ReleaseService releases = mock(Prompt2ReleaseService.class);
        when(releases.current()).thenReturn(Prompt2TestFiles.janRelease());
        Prompt1ReleaseService prompt1Releases = mock(Prompt1ReleaseService.class);
        when(prompt1Releases.current()).thenReturn(prompt1Release);
        Prompt1IntakeBuilder intakeBuilder = mock(Prompt1IntakeBuilder.class);
        when(intakeBuilder.build(any(), any(), any()))
                .thenReturn(new Prompt1IntakeBuilder.ClientFiles(Prompt2TestFiles.janIntake(ISABELL, "pg_run21"), "Test"));
        Prompt2ClientInputBuilder inputBuilder = mock(Prompt2ClientInputBuilder.class);
        when(inputBuilder.build(any(), any(), any())).thenReturn(Prompt2TestFiles.janClientInput(ISABELL));
        Prompt2ModuleService modules = new Prompt2ModuleService(caller);
        ReflectionTestUtils.setField(modules, "model", "gpt-6.1-terra");
        ReflectionTestUtils.setField(modules, "effort", "medium");
        ReflectionTestUtils.setField(modules, "maxOutputTokens", 32000L);
        ReflectionTestUtils.setField(modules, "turnConcurrency", turnConcurrency);

        Prompt2RunService service = new Prompt2RunService(releases, prompt1Releases, inputBuilder, intakeBuilder, modules,
                Prompt2TestFiles.turnRunService(caller, sources, runFiles, core), runFiles, prompt1Runs, runs, MAPPER,
                task -> task.run());
        service.parallelModules = parallelModules;
        Prompt2Turns.ModuleRun a4c = Prompt2TestFiles.janModule(moduleRuns.get(0), "A4c");
        service.a4c = input -> a4c;
        Iterator<String> ids = List.of("p2_e2e", "p2_run02").iterator();
        service.ids = () -> ids.next();

        Prompt2RunService.Submit submitted = service.submit(new Prompt2RunService.Client(ISABELL, "client@example.org", null, null, "client"));

        Prompt2RunEntity run = stored.get(submitted.run().getRunId());
        assertNull(run.getError());
        assertEquals(Status.VALID, run.getStatus());
        assertEquals("final", run.getCurrentStep());
        assertEquals(MAPPER.readTree("{\"A4a\": \"locked_valid\", \"A4b\": \"locked_valid\", \"A4c\": \"locked_valid\", "
                + "\"A4d\": \"locked_not_present\", \"A4e\": \"locked_valid\", \"A5\": \"locked_valid\"}"), MAPPER.readTree(run.getModules()));
        Path jan = Prompt2TestFiles.janModuleRun(ISABELL, "p2_final_run02");
        for (String name : List.of("output.json", "input_prompt3.json")) {
            String expected = Prompt2Text.read(Files.readString(jan.resolve(name)));
            String ours = runFiles.require("p2_e2e", Prompt2RunService.FINAL + name);
            assertTrue(expected.equals(ours), name + " differs from offset " + firstDifference(expected, ours));
        }
        ObjectNode control = (ObjectNode) MAPPER.readTree(runFiles.require("p2_e2e", Prompt2RunService.FINAL + "output_controle.json"));
        ObjectNode jans = (ObjectNode) MAPPER.readTree(Files.readString(jan.resolve("output_controle.json")));
        assertEquals(MAPPER.readTree("""
                {"prompt1_basis": {"case_id": "ISABELL_TEST_01", "run": "pg_run21", "sm_version": "v0.156"}, "core_run": "p2_run02",
                 "modules": {"A4a": "p2_e2e", "A4b": "p2_e2e", "A4c": "p2_e2e", "A4d": "p2_e2e"}, "A4e": "p2_e2e", "A5": "p2_e2e"}"""),
                control.get("sources"));
        control.set("sources", jans.get("sources"));
        assertTrue(jans.equals(control), "output_controle.json besides the run names");  // no client text in the report
        assertTrue(MAPPER.readTree(run.getProductionResult()).equals(MAPPER.readTree(Files.readString(jan.resolve("output.json")))),
                "the stored platform result");
        // every module, A4e and A5 file the run stored is Jan's (prompts included), so the run gave each step his input
        int compared = 0;
        for (String name : runFiles.list("p2_e2e")) {
            if (!name.startsWith(Prompt2RunService.MODULES)) {
                continue;
            }
            String file = name.substring(Prompt2RunService.MODULES.length());
            Path his = moduleRuns.stream().map(dir -> dir.resolve(file)).filter(path -> Files.exists(path)).findFirst()
                    .orElseThrow(() -> new AssertionError("not in Jan's runs: " + file));
            String expected = Prompt2Text.read(Files.readString(his));
            for (Path dir : moduleRuns) {  // his separate module runs are our one run
                expected = expected.replace(dir.getFileName().toString(), "p2_e2e");
            }
            String ours = runFiles.require("p2_e2e", name);
            assertTrue(expected.equals(ours), file + " differs from offset " + firstDifference(expected, ours));
            compared++;
        }
        JsonNode calls = MAPPER.readTree(run.getCalls());
        List<String> notes = MAPPER.readValue(run.getNotes(), new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
        });
        assertEquals(List.of(), notes.stream().filter(note -> note.startsWith("LET OP") || note.startsWith("A4c")).toList(),
                "no warnings: every measurement reference has its module output, A4c came from Jan's run");
        assertEquals(List.of(), notes.stream().filter(note -> note.startsWith("retrieval:")).toList(),
                "every reference key the run looked up was found");
        System.out.printf("Prompt 2 run replay (parallel modules %s, turns %d at once): %d model calls, %d files stored, "
                + "%d module files equal to Jan's%n", parallelModules, turnConcurrency, calls.size(), files.size(), compared);
        List<String> labels = new java.util.ArrayList<>();
        calls.forEach(call -> labels.add(call.path("call").asText()));
        return labels;
    }

    private static int firstDifference(String a, String b) {
        int i = 0;
        while (i < a.length() && i < b.length() && a.charAt(i) == b.charAt(i)) {
            i++;
        }
        return i;
    }

    private static Prompt1TurnRunService.Answer answer(String label, String text) {
        return new Prompt1TurnRunService.Answer(text, "resp_" + label.replace(' ', '_'),
                CallUsage.builder().call(label).inputTokens(text.length() / 4).build());
    }
}
