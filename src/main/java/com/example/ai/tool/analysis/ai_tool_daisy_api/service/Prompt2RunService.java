package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt1RunEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt1RunEntity.Status;
import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt2RunEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt1ExperimentResult;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt1ExperimentResult.CallUsage;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt2RunDto;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.Prompt1RunRepository;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.Prompt2RunRepository;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1ExperimentService.IntakeFile;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Background Prompt 2 runs for a client, in the order of Jan's {@code p2_run_all.py}: the modules A4a–A4d, A4e, the core
 * run (the Prompt 1 route on the A4e observations, on top of the client's latest VALID Prompt 1 run), A5 and the final
 * step. A run stops at the first step that is not valid, as his runner does, and is VALID only when the final step's
 * three results pass their schemas.
 * <p>
 * Everything that would make the run stop for a reason known up front is checked when it is started, before any paid
 * call: an active Prompt 2 release, a Prompt 1 release that has the core-run texts, no Prompt 1 or Prompt 2 run of the
 * client still running, a VALID Prompt 1 run whose working files are still stored, and personal data and intake that
 * are still those of that run. The releases are pinned at the start. The client's sources are held in memory only;
 * the run stores its working files (module, A5 and final files under its ID, the core run's under its own), and its
 * results only when VALID. Runs left QUEUED or RUNNING when the app stopped are marked INTERRUPTED at the next start
 * (single instance, as for Prompt 1).
 * <p>
 * A4c (HRV) is not ported yet: until it is, A4c is not present in every run, with a note when the client has HRV data.
 */
@Slf4j
@Service
public class Prompt2RunService {

    private static final List<Status> ACTIVE = List.of(Status.QUEUED, Status.RUNNING);
    /** Module lock statuses that let the run go on (Jan's {@code p2_run_all}). */
    private static final List<String> MODULE_OK = List.of(Prompt2Turns.LOCKED, "locked_not_present");
    static final String MODULES = "modules/";
    static final String FINAL = "final/";

    /** The client and professional of a run; {@code email} finds the client in the portal. */
    public record Client(String clientId, String email, String clientName, String professionalId, String professionalName) {
    }

    /** A started run; {@code existing} = the client already had a QUEUED or RUNNING Prompt 2 run, returned instead. */
    public record Submit(Prompt2RunDto run, boolean existing) {
    }

    /** What a run needs and holds in memory only: the client's sources and the Prompt 1 files, never stored as such. */
    record Work(Prompt2ClientInput input, List<IntakeFile> intake, Prompt2Release release, Prompt1Release prompt1Release,
                Prompt1RunEntity basis, Map<String, String> basisFiles) {
    }

    /** A step that is not valid: the run stops there, as Jan's runner does. */
    static class Stop extends RuntimeException {
        Stop(String message) {
            super(message);
        }
    }

    private final Prompt2ReleaseService releaseService;
    private final Prompt1ReleaseService prompt1ReleaseService;
    private final Prompt2ClientInputBuilder inputBuilder;
    private final Prompt1IntakeBuilder intakeBuilder;
    private final Prompt2ModuleService moduleService;
    private final Prompt1TurnRunService turnRunService;
    private final Prompt1RunFiles runFiles;
    private final Prompt1RunRepository prompt1Runs;
    private final Prompt2RunRepository runs;
    private final ObjectMapper objectMapper;
    private final Executor executor;
    /** The clients whose run is being started right now, so two quick requests cannot start two paid runs. */
    private final Set<String> starting = ConcurrentHashMap.newKeySet();

    /** Days the Prompt 1 working files are kept (for the refusal message). */
    @Value("${prompt1.run-files.retention-days:30}")
    private int retentionDays = 30;

    /** A4a–A4d at the same time (false: one after the other, as Jan's runner). The outcome is the same. */
    @Value("${prompt2.parallel-modules:true}")
    boolean parallelModules = true;

    /**
     * Module A4c (HRV) until it is ported (subtask 6, which needs the HRV PDF): not present. A replay test puts Jan's
     * outcome here.
     */
    Function<Prompt2ClientInput, Prompt2Turns.ModuleRun> a4c = input -> notPresent("A4c");
    /** New run IDs (a test gives fixed ones). */
    Supplier<String> ids = () -> UUID.randomUUID().toString();

    @Autowired
    public Prompt2RunService(Prompt2ReleaseService releaseService, Prompt1ReleaseService prompt1ReleaseService,
                             Prompt2ClientInputBuilder inputBuilder, Prompt1IntakeBuilder intakeBuilder,
                             Prompt2ModuleService moduleService, Prompt1TurnRunService turnRunService, Prompt1RunFiles runFiles,
                             Prompt1RunRepository prompt1Runs, Prompt2RunRepository runs, ObjectMapper objectMapper,
                             @Value("${prompt2.runs.concurrency:2}") int concurrency,
                             @Value("${prompt2.runs.queue-capacity:20}") int queueCapacity) {
        this(releaseService, prompt1ReleaseService, inputBuilder, intakeBuilder, moduleService, turnRunService, runFiles,
                prompt1Runs, runs, objectMapper, Prompt1RunService.newExecutor("prompt2-run-", concurrency, queueCapacity));
    }

    Prompt2RunService(Prompt2ReleaseService releaseService, Prompt1ReleaseService prompt1ReleaseService,
                      Prompt2ClientInputBuilder inputBuilder, Prompt1IntakeBuilder intakeBuilder, Prompt2ModuleService moduleService,
                      Prompt1TurnRunService turnRunService, Prompt1RunFiles runFiles, Prompt1RunRepository prompt1Runs,
                      Prompt2RunRepository runs, ObjectMapper objectMapper, Executor executor) {
        this.releaseService = releaseService;
        this.prompt1ReleaseService = prompt1ReleaseService;
        this.inputBuilder = inputBuilder;
        this.intakeBuilder = intakeBuilder;
        this.moduleService = moduleService;
        this.turnRunService = turnRunService;
        this.runFiles = runFiles;
        this.prompt1Runs = prompt1Runs;
        this.runs = runs;
        this.objectMapper = objectMapper;
        this.executor = executor;
    }

    @PreDestroy
    void shutdown() {
        if (executor instanceof ExecutorService service) {
            service.shutdownNow();
        }
    }

    // ---------- starting a run ----------

    /**
     * Starts Prompt 2 for a client, cheapest checks first: the client's QUEUED or RUNNING Prompt 2 run is returned when
     * there is one (no second paid run); then the releases, the Prompt 1 basis and the client's sources are checked, and
     * only then is the run queued.
     *
     * @throws Prompt2NotReadyException   503: no active Prompt 2 release, or the Prompt 1 release lacks the core-run texts
     * @throws Prompt1ClientDataException 409: a run of this client is being started, a Prompt 1 run of the client is still
     *                                    running, the client has no VALID Prompt 1 run, its working files are gone, or
     *                                    the personal data or intake changed since it; or as the client builders throw
     * @throws Prompt1RunService.QueueFullException 503 when the worker queue is full
     */
    public Submit submit(Client client) {
        if (!starting.add(client.clientId())) {
            throw new Prompt1ClientDataException(HttpStatus.CONFLICT, "A Prompt 2 run for this client is being started; try again in a moment.");
        }
        try {
            Prompt2RunEntity active = runs.findFirstByClientIdAndStatusInOrderByCreatedAtDesc(client.clientId(), ACTIVE).orElse(null);
            if (active != null) {
                log.info("Prompt 2 run {} is already {} for this client; not starting another", active.getId(), active.getStatus());
                return new Submit(toDto(active, false), true);
            }
            Prompt2Release release = releaseService.current();
            Prompt1Release prompt1Release = prompt1ReleaseService.current();
            try {
                Prompt1P2Basis.requireTexts(prompt1Release.config());
            } catch (IllegalStateException e) {
                throw new Prompt2NotReadyException(e.getMessage(), e);
            }
            if (prompt1Runs.findFirstByClientIdAndStatusInOrderByCreatedAtDesc(client.clientId(), ACTIVE).isPresent()) {
                throw new Prompt1ClientDataException(HttpStatus.CONFLICT,
                        "A Prompt 1 run of this client is still running; start Prompt 2 when it has finished.");
            }
            Prompt1RunEntity basis = prompt1Runs.findFirstByClientIdAndStatusInOrderByCreatedAtDesc(client.clientId(),
                    List.of(Status.VALID)).orElseThrow(() -> new Prompt1ClientDataException(HttpStatus.CONFLICT,
                    "The client has no valid Prompt 1 result; run Prompt 1 first."));
            Map<String, String> basisFiles = runFiles.workingFiles(basis.getId());
            if (!basisFiles.containsKey("meanings.tsv") || !basisFiles.containsKey("observations.tsv")) {
                throw new Prompt1ClientDataException(HttpStatus.CONFLICT, "The working files of the client's Prompt 1 run of "
                        + basis.getCreatedAt().toLocalDate() + " are no longer stored (they are kept " + retentionDays
                        + " days); run Prompt 1 again.");
            }
            Prompt1TurnRunService.Plan corePlan;
            try {
                corePlan = turnRunService.plan(basis.getModel(), basis.getReasoningEffort());
            } catch (RuntimeException e) {
                throw new Prompt1ClientDataException(HttpStatus.CONFLICT, "The model settings of the client's Prompt 1 run "
                        + "cannot be used for the core run (" + e.getMessage() + "); run Prompt 1 again.");
            }
            Prompt1IntakeBuilder.ClientFiles intake = intakeBuilder.build(client.clientId(), client.email(), client.clientName());
            try {
                new Prompt1P2Basis(basis.getId(), basisFiles, null, null)
                        .check(Prompt1TurnInventory.build(intake.files()).observations());
            } catch (IllegalStateException e) {
                throw new Prompt1ClientDataException(HttpStatus.CONFLICT, "The client's personal data or intake changed after "
                        + "the Prompt 1 run of " + basis.getCreatedAt().toLocalDate() + "; run Prompt 1 again first.");
            }
            Prompt2ClientInput input = inputBuilder.build(client.clientId(), client.email(), intake.clientName());
            Client named = new Client(client.clientId(), client.email(), intake.clientName(), client.professionalId(),
                    client.professionalName());
            return new Submit(queue(new Work(input, intake.files(), release, prompt1Release, basis, basisFiles), corePlan, named), false);
        } finally {
            starting.remove(client.clientId());
        }
    }

    private Prompt2RunDto queue(Work work, Prompt1TurnRunService.Plan corePlan, Client client) {
        Prompt2RunEntity run = Prompt2RunEntity.builder()
                .id(ids.get())
                .status(Status.QUEUED)
                .createdAt(LocalDateTime.now())
                .releaseId(work.release().id())
                .releaseName(work.release().name())
                .prompt1ReleaseName(work.prompt1Release().name())
                .basisRunId(work.basis().getId())
                .coreRunId(ids.get())
                .model(moduleService.model())
                .reasoningEffort(moduleService.effort())
                .coreModel(corePlan.modelSpec())
                .coreReasoningEffort(corePlan.effortSpec())
                .clientId(client.clientId())
                .clientName(client.clientName())
                .professionalId(client.professionalId())
                .professionalName(client.professionalName())
                .build();
        runs.save(run);
        String runId = run.getId();
        try {
            executor.execute(() -> execute(runId, work));
        } catch (RejectedExecutionException e) {
            run.setStatus(Status.FAILED);
            run.setError("The run queue is full; try again later.");
            run.setFinishedAt(LocalDateTime.now());
            runs.save(run);
            throw new Prompt1RunService.QueueFullException("The Prompt 2 run queue is full; try again later.");
        }
        log.info("Prompt 2 run {} queued: release {}, Prompt 1 release {}, basis run {}", runId, run.getReleaseName(),
                run.getPrompt1ReleaseName(), run.getBasisRunId());
        return toDto(run, false);
    }

    // ---------- the run ----------

    /** Runs Prompt 2 for a queued run and records the outcome. Called on a worker thread. */
    void execute(String runId, Work work) {
        Prompt2RunEntity run = runs.findById(runId).orElse(null);
        if (run == null) {
            log.warn("Prompt 2 run {} disappeared before it started", runId);
            return;
        }
        run.setStatus(Status.RUNNING);
        run.setStartedAt(LocalDateTime.now());
        runs.save(run);
        log.info("Prompt 2 run {} started", runId);
        Prompt2Turns turns = moduleService.turns(work.release());
        Steps steps = new Steps(run, work, turns);
        try {
            steps.execute();
        } catch (Stop e) {
            log.warn("Prompt 2 run {} stopped: {}", runId, e.getMessage());
            run.setStatus(Status.FAILED);
            run.setError(e.getMessage());
        } catch (Exception e) {
            log.error("Prompt 2 run {} failed: {}", runId, e.getMessage(), e);
            run.setStatus(Status.FAILED);
            run.setError(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        String missing = Prompt1TurnRunService.missingKeysNote(turns.missingKeys());
        if (missing != null) {
            steps.notes.add(missing);
        }
        List<CallUsage> calls = steps.calls();
        CallUsage total = Prompt1ExperimentService.total(calls);
        run.setInputTokens(total.getInputTokens());
        run.setCachedInputTokens(total.getCachedInputTokens());
        run.setOutputTokens(total.getOutputTokens());
        run.setEstimatedCostUsd(total.getEstimatedCostUsd());
        run.setCalls(RunJson.write(objectMapper, calls));
        run.setNotes(RunJson.write(objectMapper, steps.notes));
        run.setModules(RunJson.write(objectMapper, steps.lockStatus));
        run.setFinishedAt(LocalDateTime.now());
        runs.save(run);
        log.info("Prompt 2 run {} finished: {}", runId, run.getStatus());
    }

    /** The steps of one run, with what they collect: notes, lock statuses and the model calls. */
    private final class Steps {
        private final Prompt2RunEntity run;
        private final Work work;
        private final Prompt2Turns turns;
        private final List<String> notes = new ArrayList<>();
        private final Map<String, String> lockStatus = new LinkedHashMap<>();
        private final List<CallUsage> coreCalls = new ArrayList<>();
        /** The number of module calls made before the core run (so the calls are listed in the order they were made). */
        private int callsBeforeCore = -1;

        Steps(Prompt2RunEntity run, Work work, Prompt2Turns turns) {
            this.run = run;
            this.work = work;
            this.turns = turns;
        }

        List<CallUsage> calls() {
            List<CallUsage> modules = turns.usages();
            int split = callsBeforeCore < 0 ? modules.size() : callsBeforeCore;
            List<CallUsage> all = new ArrayList<>(modules.subList(0, split));
            all.addAll(coreCalls);
            all.addAll(modules.subList(split, modules.size()));
            return all;
        }

        void execute() throws IOException {
            String runId = run.getId();
            Prompt2Release release = work.release();
            Map<String, Prompt2A4e.Locked> lock = new LinkedHashMap<>();
            if (parallelModules) {
                // A4a–A4d read none of each other's output: all at once, then stored and joined in their fixed order,
                // so A4e, the run files and the call list are the same as one after the other
                step(Prompt2ClientInput.MODULES.get(0));
                List<Prompt2Turns> forks = new ArrayList<>();
                List<Callable<Prompt2Turns.ModuleRun>> tasks = new ArrayList<>();
                for (String module : Prompt2ClientInput.MODULES) {
                    Prompt2Turns fork = turns.fork();
                    forks.add(fork);
                    tasks.add(() -> runModule(module, release, fork));
                }
                List<Prompt2Turns.ModuleRun> outcomes;
                try {
                    outcomes = Prompt2Turns.inOrder(tasks, tasks.size(), "prompt2-module", "modules");
                } finally {
                    turns.join(forks);
                }
                for (int i = 0; i < outcomes.size(); i++) {
                    String module = Prompt2ClientInput.MODULES.get(i);
                    module(module, outcomes.get(i));
                    lock.put(module, new Prompt2A4e.Locked(runId, outcomes.get(i)));
                }
            } else {
                for (String module : Prompt2ClientInput.MODULES) {
                    step(module);
                    Prompt2Turns.ModuleRun outcome = runModule(module, release, turns);
                    module(module, outcome);
                    lock.put(module, new Prompt2A4e.Locked(runId, outcome));
                }
            }
            List<String> bad = lock.entrySet().stream().filter(e -> !MODULE_OK.contains(e.getValue().module().lock()))
                    .map(e -> e.getKey() + " " + e.getValue().module().lock()).toList();
            if (!bad.isEmpty()) {
                throw new Stop("modules: " + String.join(", ", bad) + "; see their _controle.txt files");
            }

            step("A4e");
            Prompt2Turns.ModuleRun a4eRun = moduleService.a4e(lock, run.getClientId(), release, turns);
            module("A4e", a4eRun);
            requireLocked("A4e", a4eRun);
            Prompt2A4e.Locked a4e = new Prompt2A4e.Locked(runId, a4eRun);

            step("core");
            Prompt2Core.Input coreInput = Prompt2Core.input(run.getBasisRunId(), work.basisFiles(), release, a4eRun, lock);
            notes.addAll(coreInput.notes());
            List<IntakeFile> coreFiles = new ArrayList<>(work.intake());
            coreFiles.add(coreInput.a4eSource());
            callsBeforeCore = turns.usages().size();
            Prompt1ExperimentResult core = turnRunService.run(run.getCoreRunId(), coreFiles, work.prompt1Release(),
                    turnRunService.plan(run.getCoreModel(), run.getCoreReasoningEffort()), phase -> step("core " + phase),
                    coreInput.basis());
            coreCalls.addAll(core.getCalls());
            core.getNotes().forEach(note -> notes.add("core: " + note));
            if (core.getError() != null || core.getResult() == null || !"valid".equals(core.getResult().path("run_status").asText(null))) {
                throw new Stop("core run: " + Prompt1RunService.failureReason(core));
            }
            Prompt2A5.Core coreRun = new Prompt2A5.Core(run.getCoreRunId(), core.getProductionResult(), core.getResult(), runId);
            Map<String, String> coreWorkingFiles = runFiles.workingFiles(run.getCoreRunId());

            step("A5");
            Prompt2Turns.ModuleRun a5 = moduleService.a5(lock, a4e, coreRun, clientFile(coreWorkingFiles, "intake_questionnaire"),
                    clientFile(coreWorkingFiles, "personal_data"), hrvMeasured(), release, turns);
            module("A5", a5);
            requireLocked("A5", a5);

            step("final");
            ObjectNode basisEntry = objectMapper.createObjectNode();
            basisEntry.put("case_id", run.getClientId());
            basisEntry.put("run", run.getBasisRunId());
            basisEntry.put("sm_version", smVersion(work.basis().getReleaseName()));
            Prompt2Assemble.Result result = Prompt2Assemble.run(lock, a4e,
                    new Prompt2Assemble.CoreRun(coreRun, coreWorkingFiles, Prompt2Text.lstrip(work.prompt1Release().config().release(), "v")),
                    new Prompt2Assemble.Basis(basisEntry, work.basisFiles().get("meanings.tsv")),
                    new Prompt2A4e.Locked(runId, a5), release);
            result.files().forEach((name, text) -> runFiles.write(runId, FINAL + name, text));
            notes.addAll(result.notes());
            JsonNode errors = result.control().path("validation_errors");
            if (!"valid".equals(result.control().path("run_status").asText(null))) {
                List<String> reasons = new ArrayList<>();
                errors.forEach(e -> reasons.add(e.asText()));
                throw new Stop("final: " + String.join("; ", reasons));
            }
            run.setStatus(Status.VALID);
            run.setProductionResult(RunJson.write(objectMapper, result.production()));
            run.setResult(RunJson.write(objectMapper, result.control()));
            run.setPrompt3Input(RunJson.write(objectMapper, result.prompt3()));
            run.setError(null);
        }

        /** One of the modules A4a–A4d, on the given turns. */
        private Prompt2Turns.ModuleRun runModule(String module, Prompt2Release release, Prompt2Turns on) {
            return switch (module) {
                case "A4a" -> moduleService.a4a(work.input(), release, on);
                case "A4b" -> moduleService.a4b(work.input(), release, on);
                case "A4c" -> a4c(work.input());
                default -> moduleService.a4d(work.input(), release, on);
            };
        }

        private Prompt2Turns.ModuleRun a4c(Prompt2ClientInput input) {
            Prompt2Turns.ModuleRun outcome = a4c.apply(input);
            if (hrvMeasured() && "not_present".equals(outcome.output().path("status").asText())) {
                notes.add("A4c (HRV): the client has HRV data, but the HRV analysis is not available yet; A4c is not present in this run.");
            }
            return outcome;
        }

        private boolean hrvMeasured() {
            return !work.input().files("A4c").isEmpty();
        }

        /** Stores a module's files and its lock status. */
        private void module(String module, Prompt2Turns.ModuleRun outcome) {
            outcome.files().forEach((name, text) -> runFiles.write(run.getId(), MODULES + name, text));
            lockStatus.put(module, outcome.lock());
        }

        private void requireLocked(String module, Prompt2Turns.ModuleRun outcome) {
            if (!Prompt2Turns.LOCKED.equals(outcome.lock())) {
                throw new Stop(module + ": " + outcome.lock() + "; see " + module + "_controle.txt");
            }
        }

        /** Records the step the run is in; a failure to record it is logged, never the run's. */
        private void step(String step) {
            run.setCurrentStep(step);
            try {
                runs.updateCurrentStep(run.getId(), step);
            } catch (RuntimeException e) {
                log.warn("Prompt 2 run {}: could not record step {}: {}", run.getId(), step, e.getMessage());
            }
        }

        /**
         * The client file of a source type as the core run read it (Jan's setup_a5 takes the core run's manifest), or
         * null when it has none.
         */
        private JsonNode clientFile(Map<String, String> coreFiles, String sourceType) throws IOException {
            for (Map<String, String> m : Prompt1Tsv.rows(coreFiles.get("manifest.tsv"))) {
                if (sourceType.equals(m.get("source_type"))) {
                    for (IntakeFile file : work.intake()) {
                        if (file.name().equals(m.get("source_name"))) {
                            return objectMapper.readTree(file.content());
                        }
                    }
                }
            }
            return null;
        }
    }

    /** A module without its own run here: not present, with its JSON as the module file. */
    static Prompt2Turns.ModuleRun notPresent(String module) {
        ObjectNode out = Prompt2Turns.notPresent(module);
        return new Prompt2Turns.ModuleRun(out, out.path("module_lock_status").asText(), Map.of(module + ".json", Prompt2Py.dumpsIndent1(out)));
    }

    /** The Prompt 1 SM version of a release name (P1-v0.157 → v0.157), as Jan's client configuration names it. */
    static String smVersion(String releaseName) {
        if (releaseName == null) {
            return "";
        }
        return releaseName.startsWith(Prompt1Release.PROMPT + "-") ? releaseName.substring(Prompt1Release.PROMPT.length() + 1) : releaseName;
    }

    // ---------- reading runs ----------

    /** A run without its results (which hold client text): status, step, releases, usage, notes and error. */
    public Optional<Prompt2RunDto> status(String runId) {
        return runs.findById(runId).map(run -> toDto(run, false));
    }

    /** The client's latest VALID run with its platform result (output.json). */
    public Optional<Prompt2RunDto> latest(String clientId) {
        return runs.findFirstByClientIdAndStatusInOrderByCreatedAtDesc(clientId, List.of(Status.VALID)).map(run -> toDto(run, true));
    }

    /** A client's runs, newest first, without results. */
    public List<Prompt2RunDto> listForClient(String clientId, int limit) {
        return runs.findByClientIdOrderByCreatedAtDesc(clientId, Prompt1RunService.page(limit)).stream().map(run -> toDto(run, false)).toList();
    }

    /** A professional's runs, newest first, without results. */
    public List<Prompt2RunDto> listForProfessional(String professionalName, int limit) {
        return runs.findByProfessionalNameOrderByCreatedAtDesc(professionalName, Prompt1RunService.page(limit)).stream()
                .map(run -> toDto(run, false)).toList();
    }


    /** Runs the app did not finish (it stopped or restarted) can never finish now. */
    @EventListener(ApplicationReadyEvent.class)
    public void markUnfinishedRunsInterrupted() {
        List<Prompt2RunEntity> unfinished = runs.findByStatusIn(ACTIVE);
        for (Prompt2RunEntity run : unfinished) {
            run.setStatus(Status.INTERRUPTED);
            run.setFinishedAt(LocalDateTime.now());
            run.setError("The application stopped before this run finished. Start it again.");
            runs.save(run);
        }
        if (!unfinished.isEmpty()) {
            log.warn("Marked {} unfinished Prompt 2 run(s) as INTERRUPTED", unfinished.size());
        }
    }

    private Prompt2RunDto toDto(Prompt2RunEntity run, boolean withResult) {
        return Prompt2RunDto.builder()
                .runId(run.getId())
                .status(run.getStatus().name())
                .currentStep(run.getCurrentStep())
                .createdAt(run.getCreatedAt())
                .startedAt(run.getStartedAt())
                .finishedAt(run.getFinishedAt())
                .releaseName(run.getReleaseName())
                .prompt1ReleaseName(run.getPrompt1ReleaseName())
                .basisRunId(run.getBasisRunId())
                .coreRunId(run.getCoreRunId())
                .model(run.getModel())
                .reasoningEffort(run.getReasoningEffort())
                .coreModel(run.getCoreModel())
                .coreReasoningEffort(run.getCoreReasoningEffort())
                .modules(RunJson.read(objectMapper, run.getModules(), new TypeReference<LinkedHashMap<String, String>>() {
                }, new LinkedHashMap<>()))
                .inputTokens(run.getInputTokens())
                .cachedInputTokens(run.getCachedInputTokens())
                .outputTokens(run.getOutputTokens())
                .estimatedCostUsd(run.getEstimatedCostUsd())
                .calls(RunJson.read(objectMapper, run.getCalls(), new TypeReference<List<CallUsage>>() {
                }, new ArrayList<>()))
                .notes(RunJson.read(objectMapper, run.getNotes(), new TypeReference<List<String>>() {
                }, new ArrayList<>()))
                .error(run.getError())
                .clientId(run.getClientId())
                .clientName(run.getClientName())
                .professionalId(run.getProfessionalId())
                .professionalName(run.getProfessionalName())
                .result(withResult && run.getProductionResult() != null ? RunJson.read(objectMapper, run.getProductionResult(),
                        new TypeReference<JsonNode>() {
                        }, null) : null)
                .build();
    }

}
