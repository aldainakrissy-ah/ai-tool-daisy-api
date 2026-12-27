package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt1RunEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt1RunEntity.Status;
import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt2RunEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt1ExperimentResult;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt2RunDto;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.Prompt1RunRepository;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.Prompt2RunRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The start checks and the stop rules of a Prompt 2 run, on made-up data and mocks (no model calls). */
class Prompt2RunServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String CLIENT = "49";
    private static final Prompt2RunService.Client A_CLIENT = new Prompt2RunService.Client(CLIENT, "c@example.org", null, null, "client");
    /** Basis files whose two observations match the made-up intake below. */
    private static final String OBSERVATIONS = "observation_id\tsource_id\tvalue\nO1\tS1\ta\nO2\tS1\tb\n";

    private final Prompt2ReleaseService releases = mock(Prompt2ReleaseService.class);
    private final Prompt1ReleaseService prompt1Releases = mock(Prompt1ReleaseService.class);
    private final Prompt2ClientInputBuilder inputBuilder = mock(Prompt2ClientInputBuilder.class);
    private final Prompt1IntakeBuilder intakeBuilder = mock(Prompt1IntakeBuilder.class);
    private final Prompt2ModuleService modules = mock(Prompt2ModuleService.class);
    private final Prompt1TurnRunService turnRunService = mock(Prompt1TurnRunService.class);
    private final Prompt1RunFiles runFiles = mock(Prompt1RunFiles.class);
    private final Prompt1RunRepository prompt1Runs = mock(Prompt1RunRepository.class);
    private final Prompt2RunRepository runs = mock(Prompt2RunRepository.class);
    private final Map<String, Prompt2RunEntity> stored = new LinkedHashMap<>();
    private Prompt2RunService service;
    private final Prompt1RunEntity basis = Prompt1RunEntity.builder().id("p1").status(Status.VALID)
            .createdAt(LocalDateTime.of(2026, 12, 1, 10, 0)).model("m").reasoningEffort("medium").releaseName("P1-v0.157").build();

    @BeforeEach
    void setUp() {
        service = new Prompt2RunService(releases, prompt1Releases, inputBuilder, intakeBuilder, modules, turnRunService, runFiles,
                prompt1Runs, runs, MAPPER, task -> task.run());
        when(runs.save(any())).thenAnswer(call -> {
            Prompt2RunEntity run = call.getArgument(0);
            stored.put(run.getId(), run);
            return run;
        });
        when(runs.findById(any())).thenAnswer(call -> Optional.ofNullable(stored.get((String) call.getArgument(0))));
        when(runs.findFirstByClientIdAndStatusInOrderByCreatedAtDesc(any(), any())).thenReturn(Optional.empty());
        Prompt1TurnConfig config = mock(Prompt1TurnConfig.class);
        Map<String, String> texts = new LinkedHashMap<>();
        Prompt1P2Basis.TEXTS.forEach(name -> texts.put(name, "x"));
        when(config.texts()).thenReturn(texts);
        when(config.release()).thenReturn("v0.157");
        Prompt1Release release = mock(Prompt1Release.class);
        when(release.config()).thenReturn(config);
        when(release.name()).thenReturn("P1-v0.157");
        when(prompt1Releases.current()).thenReturn(release);
        when(releases.current()).thenReturn(Prompt2TestFiles.release());
        when(prompt1Runs.findFirstByClientIdAndStatusInOrderByCreatedAtDesc(any(), any())).thenAnswer(call ->
                ((Collection<?>) call.getArgument(1)).contains(Status.VALID) ? Optional.of(basis) : Optional.empty());
        when(runFiles.workingFiles("p1")).thenReturn(Map.of("meanings.tsv", "meaning_id\n", "observations.tsv", OBSERVATIONS));
        when(turnRunService.plan(any(), any())).thenReturn(new Prompt1TurnRunService.Plan(null, "m", "medium", Map.of(), Map.of()));
        when(modules.turns(any())).thenReturn(new Prompt2Turns((label, sm, input, previous, schema) -> {
            throw new AssertionError("no model call expected");
        }, Prompt2TestTexts.TEXTS));
    }

    private Prompt1ClientDataException refused() {
        return assertThrows(Prompt1ClientDataException.class, () -> service.submit(A_CLIENT));
    }

    @Test
    void theClientsRunningPrompt2RunIsReturnedWithoutAnyOtherCheck() {
        Prompt2RunEntity active = Prompt2RunEntity.builder().id("r0").status(Status.RUNNING).build();
        when(runs.findFirstByClientIdAndStatusInOrderByCreatedAtDesc(any(), any())).thenReturn(Optional.of(active));

        Prompt2RunService.Submit submit = service.submit(A_CLIENT);

        assertTrue(submit.existing());
        assertEquals("r0", submit.run().getRunId());
        verifyNoInteractions(releases, prompt1Releases, intakeBuilder, inputBuilder);
    }

    @Test
    void aPrompt1ReleaseWithoutTheCoreRunTextsIsNotReady() {
        when(prompt1Releases.current().config().texts()).thenReturn(Map.of());
        Prompt2NotReadyException e = assertThrows(Prompt2NotReadyException.class, () -> service.submit(A_CLIENT));
        assertTrue(e.getMessage().startsWith("The Prompt 1 release v0.157 has no Prompt 2 core-run text"), e.getMessage());
        verifyNoInteractions(intakeBuilder, inputBuilder);
    }

    @Test
    void aClientWithoutAValidPrompt1RunIsRefused() {
        org.mockito.Mockito.doReturn(Optional.empty()).when(prompt1Runs).findFirstByClientIdAndStatusInOrderByCreatedAtDesc(any(), any());
        Prompt1ClientDataException e = refused();
        assertEquals(HttpStatus.CONFLICT, e.getStatus());
        assertEquals("The client has no valid Prompt 1 result; run Prompt 1 first.", e.getMessage());
    }

    @Test
    void aRunningPrompt1RunOfTheClientIsWaitedFor() {
        org.mockito.Mockito.doReturn(Optional.of(basis)).when(prompt1Runs).findFirstByClientIdAndStatusInOrderByCreatedAtDesc(any(), any());
        assertEquals("A Prompt 1 run of this client is still running; start Prompt 2 when it has finished.", refused().getMessage());
    }

    @Test
    void aPrompt1RunWhoseFilesAreCleanedUpIsRefused() {
        when(runFiles.workingFiles("p1")).thenReturn(Map.of());
        assertEquals("The working files of the client's Prompt 1 run of 2026-12-01 are no longer stored (they are kept 30 days); "
                + "run Prompt 1 again.", refused().getMessage());
        verifyNoInteractions(intakeBuilder, inputBuilder);
    }

    /** The intake as the made-up inventory reads it: one personal-data file whose two fields become O1 and O2. */
    private void intake(String observations) {
        Prompt1ExperimentService.IntakeFile file = new Prompt1ExperimentService.IntakeFile("personal_data.json", new byte[0]);
        when(intakeBuilder.build(any(), any(), any())).thenReturn(new Prompt1IntakeBuilder.ClientFiles(List.of(file), "Test"));
        Prompt1TurnInventory.Inventory inventory = mock(Prompt1TurnInventory.Inventory.class);
        when(inventory.observations()).thenReturn(observations);
        inventoryOf = inventory;
    }

    private Prompt1TurnInventory.Inventory inventoryOf;

    @Test
    void aChangedIntakeIsRefusedBeforeAnyModuleRuns() {
        when(runFiles.workingFiles("p1")).thenReturn(Map.of("meanings.tsv", "meaning_id\n",
                "observations.tsv", OBSERVATIONS.replace("\tb\n", "\tchanged\n")));
        try (var inventory = org.mockito.Mockito.mockStatic(Prompt1TurnInventory.class)) {
            intake(OBSERVATIONS);
            inventory.when(() -> Prompt1TurnInventory.build(any())).thenReturn(inventoryOf);
            assertEquals("The client's personal data or intake changed after the Prompt 1 run of 2026-12-01; run Prompt 1 again first.",
                    refused().getMessage());
        }
        verifyNoInteractions(inputBuilder, modules);
    }

    @Test
    void aFullQueueFailsTheRunAndSaysSo() {
        service = new Prompt2RunService(releases, prompt1Releases, inputBuilder, intakeBuilder, modules, turnRunService, runFiles,
                prompt1Runs, runs, MAPPER, task -> {
            throw new RejectedExecutionException();
        });
        when(inputBuilder.build(any(), any(), any())).thenReturn(Prompt2ClientInput.of("Test", List.of()));
        try (var inventory = org.mockito.Mockito.mockStatic(Prompt1TurnInventory.class)) {
            intake(OBSERVATIONS);
            inventory.when(() -> Prompt1TurnInventory.build(any())).thenReturn(inventoryOf);
            assertThrows(Prompt1RunService.QueueFullException.class, () -> service.submit(A_CLIENT));
        }
        Prompt2RunEntity run = stored.values().iterator().next();
        assertEquals(Status.FAILED, run.getStatus());
        assertEquals("The run queue is full; try again later.", run.getError());
        assertEquals("p1", run.getBasisRunId());
    }

    private Prompt2RunService.Work work(Prompt2ClientInput input) {
        return new Prompt2RunService.Work(input, List.of(), mock(Prompt2Release.class), prompt1Releases.current(), basis,
                Map.of("meanings.tsv", "meaning_id\n"));
    }

    private Prompt2RunEntity queued() {
        Prompt2RunEntity run = Prompt2RunEntity.builder().id("r1").coreRunId("c1").status(Status.QUEUED).clientId(CLIENT)
                .basisRunId("p1").coreModel("m").coreReasoningEffort("medium").build();
        stored.put("r1", run);
        return run;
    }

    private static Prompt2Turns.ModuleRun outcome(String module, String lock) {
        ObjectNode out = Prompt2Turns.notPresent(module);
        if (!lock.equals("locked_not_present")) {
            out.put("status", "present").put("module_lock_status", lock);
        }
        return new Prompt2Turns.ModuleRun(out, lock, Map.of(module + ".json", "{}"));
    }

    @Test
    void aModuleThatIsNotLockedStopsTheRunBeforeA4eAndTheCoreRun() throws Exception {
        Prompt2RunEntity run = queued();
        when(modules.a4a(any(), any(), any())).thenReturn(outcome("A4a", "invalid_not_locked"));
        when(modules.a4b(any(), any(), any())).thenReturn(outcome("A4b", "locked_not_present"));
        when(modules.a4d(any(), any(), any())).thenReturn(outcome("A4d", "locked_valid"));

        service.execute("r1", work(Prompt2ClientInput.of("Test", List.of())));

        assertEquals(Status.FAILED, run.getStatus());
        assertEquals("modules: A4a invalid_not_locked; see their _controle.txt files", run.getError());
        assertEquals("A4a", run.getCurrentStep());  // A4a–A4d run at once under the first one's step
        assertEquals(Map.of("A4a", "invalid_not_locked", "A4b", "locked_not_present", "A4c", "locked_not_present",
                "A4d", "locked_valid"), new ObjectMapper().convertValue(MAPPER.readTree(run.getModules()), Map.class));
        verify(runFiles).write("r1", "modules/A4a.json", "{}");
        verify(modules, never()).a4e(any(), any(), any(), any());
        verifyNoInteractions(turnRunService);
        assertEquals(0L, run.getInputTokens());
        assertTrue(run.getFinishedAt() != null);
    }

    @Test
    void withParallelModulesOffTheModulesRunOneAfterTheOtherWithTheSameOutcome() throws Exception {
        service.parallelModules = false;
        Prompt2RunEntity run = queued();
        when(modules.a4a(any(), any(), any())).thenReturn(outcome("A4a", "invalid_not_locked"));
        when(modules.a4b(any(), any(), any())).thenReturn(outcome("A4b", "locked_not_present"));
        when(modules.a4d(any(), any(), any())).thenReturn(outcome("A4d", "locked_valid"));

        service.execute("r1", work(Prompt2ClientInput.of("Test", List.of())));

        assertEquals("modules: A4a invalid_not_locked; see their _controle.txt files", run.getError());
        assertEquals("A4d", run.getCurrentStep());  // each module under its own step
        assertEquals(Map.of("A4a", "invalid_not_locked", "A4b", "locked_not_present", "A4c", "locked_not_present",
                "A4d", "locked_valid"), new ObjectMapper().convertValue(MAPPER.readTree(run.getModules()), Map.class));
    }

    @Test
    void aMissingReferenceKeyOfAModuleIsNotedOnTheRun() throws Exception {
        Prompt2RunEntity run = queued();
        when(modules.a4a(any(), any(), any())).thenAnswer(call -> {
            ((Prompt2Turns) call.getArgument(2)).missing("07:fss");
            return outcome("A4a", "invalid_not_locked");
        });
        when(modules.a4b(any(), any(), any())).thenReturn(outcome("A4b", "locked_not_present"));
        when(modules.a4d(any(), any(), any())).thenAnswer(call -> {
            ((Prompt2Turns) call.getArgument(2)).missing("23:1.1");
            return outcome("A4d", "locked_valid");
        });

        service.execute("r1", work(Prompt2ClientInput.of("Test", List.of())));

        List<String> notes = MAPPER.readValue(run.getNotes(), new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
        });
        assertTrue(notes.contains("retrieval: 2 key(s) not found: 07:fss, 23:1.1"), notes.toString());
    }

    @Test
    void anA4eThatIsNotLockedStopsTheRunAndHrvDataWithoutItsAnalysisIsNoted() throws Exception {
        Prompt2RunEntity run = queued();
        when(modules.a4a(any(), any(), any())).thenReturn(outcome("A4a", "locked_valid"));
        when(modules.a4b(any(), any(), any())).thenReturn(outcome("A4b", "locked_valid"));
        when(modules.a4d(any(), any(), any())).thenReturn(outcome("A4d", "locked_not_present"));
        when(modules.a4e(any(), any(), any(), any())).thenReturn(outcome("A4e", "invalid_not_locked"));
        Prompt2ClientInput withHrv = Prompt2ClientInput.of("Test",
                List.of(new Prompt2ClientInput.ClientFile("HRV", "A4c", MAPPER.createObjectNode())));

        service.execute("r1", work(withHrv));

        assertEquals("A4e: invalid_not_locked; see A4e_controle.txt", run.getError());
        verify(modules).a4e(any(), org.mockito.ArgumentMatchers.eq(CLIENT), any(), any());
        assertEquals(List.of("A4c (HRV): the client has HRV data, but the HRV analysis is not available yet; A4c is not present in this run."),
                MAPPER.readValue(run.getNotes(), List.class));
        verifyNoInteractions(turnRunService);
    }

    @Test
    void aCoreRunThatIsNotValidStopsTheRunBeforeA5() {
        Prompt2RunEntity run = queued();
        when(modules.a4a(any(), any(), any())).thenReturn(outcome("A4a", "locked_not_present"));
        when(modules.a4b(any(), any(), any())).thenReturn(outcome("A4b", "locked_not_present"));
        when(modules.a4d(any(), any(), any())).thenReturn(outcome("A4d", "locked_not_present"));
        ObjectNode a4e = MAPPER.createObjectNode().put("module_lock_status", Prompt2Turns.LOCKED);
        when(modules.a4e(any(), any(), any(), any())).thenReturn(new Prompt2Turns.ModuleRun(a4e, Prompt2Turns.LOCKED,
                Map.of("A4e_prompt1_bron.json", "{}")));
        Prompt1ExperimentResult core = Prompt1ExperimentResult.builder().build();
        core.setError("Turn A1: no answer");
        when(turnRunService.run(any(), any(), any(), any(Prompt1TurnRunService.Plan.class), any(), any())).thenReturn(core);

        service.execute("r1", work(Prompt2ClientInput.of("Test", List.of())));

        assertEquals(Status.FAILED, run.getStatus());
        assertEquals("core run: Turn A1: no answer", run.getError());
        verify(modules, never()).a5(any(), any(), any(), any(), any(), anyBoolean(), any(), any());
        assertNull(run.getProductionResult());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aFinalAssemblyThatIsNotValidFailsTheRunWithItsValidationErrors(boolean hrv) {
        Prompt2RunEntity run = queued();
        when(modules.a4a(any(), any(), any())).thenReturn(outcome("A4a", "locked_not_present"));
        when(modules.a4b(any(), any(), any())).thenReturn(outcome("A4b", "locked_not_present"));
        when(modules.a4d(any(), any(), any())).thenReturn(outcome("A4d", "locked_not_present"));
        when(modules.a4e(any(), any(), any(), any())).thenReturn(outcome("A4e", Prompt2Turns.LOCKED));
        when(modules.a5(any(), any(), any(), any(), any(), anyBoolean(), any(), any())).thenReturn(outcome("A5", Prompt2Turns.LOCKED));
        Prompt1ExperimentResult core = Prompt1ExperimentResult.builder().build();
        core.setResult(MAPPER.createObjectNode().put("run_status", "valid"));
        when(turnRunService.run(any(), any(), any(), any(Prompt1TurnRunService.Plan.class), any(), any())).thenReturn(core);
        ObjectNode control = MAPPER.createObjectNode().put("run_status", "invalid");
        control.putArray("validation_errors").add("first").add("second");
        Prompt2Assemble.Result assembled = new Prompt2Assemble.Result(MAPPER.createObjectNode(), control,
                MAPPER.createObjectNode(), Map.of("output_controle.json", "{}"), List.of());

        try (var coreInput = org.mockito.Mockito.mockStatic(Prompt2Core.class);
             var assemble = org.mockito.Mockito.mockStatic(Prompt2Assemble.class)) {
            coreInput.when(() -> Prompt2Core.input(any(), any(), any(), any(), any())).thenReturn(new Prompt2Core.Input(
                    mock(Prompt1P2Basis.class), new Prompt1ExperimentService.IntakeFile("a4e.json", new byte[0]), List.of()));
            assemble.when(() -> Prompt2Assemble.run(any(), any(), any(), any(), any(), any())).thenReturn(assembled);
            service.execute("r1", work(Prompt2ClientInput.of("Test", hrv
                    ? List.of(new Prompt2ClientInput.ClientFile("HRV", "A4c", MAPPER.createObjectNode())) : List.of())));
        }

        verify(modules).a5(any(), any(), any(), any(), any(), eq(hrv), any(), any());

        assertEquals(Status.FAILED, run.getStatus());
        assertEquals("final: first; second", run.getError());
        assertEquals("final", run.getCurrentStep());
        verify(runFiles).write("r1", "final/output_controle.json", "{}");
        assertNull(run.getProductionResult());
        assertNull(run.getPrompt3Input());
    }

    @Test
    void theLatestResultIsTheNewestValidRunWithItsPlatformJson() {
        Prompt2RunEntity valid = Prompt2RunEntity.builder().id("r2").status(Status.VALID).productionResult("{\"A5\": {}}")
                .result("{\"control\": true}").build();
        when(runs.findFirstByClientIdAndStatusInOrderByCreatedAtDesc(CLIENT, List.of(Status.VALID))).thenReturn(Optional.of(valid));
        when(runs.findById("r2")).thenReturn(Optional.of(valid));

        Prompt2RunDto latest = service.latest(CLIENT).orElseThrow();

        assertEquals(MAPPER.createObjectNode().set("A5", MAPPER.createObjectNode()), latest.getResult());
        assertNull(service.status("r2").orElseThrow().getResult(), "the status holds no client text");
    }

    @Test
    void unfinishedRunsAreInterruptedAtStart() {
        Prompt2RunEntity run = Prompt2RunEntity.builder().id("r3").status(Status.RUNNING).build();
        when(runs.findByStatusIn(List.of(Status.QUEUED, Status.RUNNING))).thenReturn(List.of(run));

        service.markUnfinishedRunsInterrupted();

        assertEquals(Status.INTERRUPTED, run.getStatus());
        verify(runs).save(run);
    }

    @Test
    void theSmVersionOfAPrompt1ReleaseIsItsVersionPart() {
        assertEquals("v0.157", Prompt2RunService.smVersion("P1-v0.157"));
        assertEquals("v0.157", Prompt2RunService.smVersion("v0.157"));
        assertEquals("", Prompt2RunService.smVersion(null));
    }
}
