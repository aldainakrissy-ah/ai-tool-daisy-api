package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnRunService.Answer;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * Runs the Prompt 2 modules on a client's sources with the live model, as Jan's {@code p2_run_modules.py} does: model
 * and reasoning effort for every turn, at most 32000 output tokens, and the cache key {@code daisy-p2-<module>} (no
 * client data in it). The caller gives the release (pinned for the whole run) and the turns (which collect the usage
 * of every model call); storing the run is left to {@link Prompt2RunService}.
 */
@Service
public class Prompt2ModuleService {

    private final Prompt1OpenAiCaller caller;

    @Value("${prompt2.model:gpt-6.1-terra}")
    private String model;

    @Value("${prompt2.effort:medium}")
    private String effort;

    @Value("${prompt2.max-output-tokens:32000}")
    private long maxOutputTokens;

    /** Independent turns of one module (A4a's questionnaires) at most this many at once; 1 = one after the other. */
    @Value("${prompt2.turn-concurrency:6}")
    private int turnConcurrency = 6;

    public Prompt2ModuleService(Prompt1OpenAiCaller caller) {
        this.caller = caller;
    }

    String model() {
        return model;
    }

    String effort() {
        return effort;
    }

    /** Turns that ask the live model; one per run, so its usage list covers the run's module turns. */
    Prompt2Turns turns(Prompt2Release release) {
        return new Prompt2Turns(liveAsker(), release.texts(), turnConcurrency);
    }

    /** Module A4a over the client's questionnaires, in the order of the client input. */
    Prompt2Turns.ModuleRun a4a(Prompt2ClientInput input, Prompt2Release release, Prompt2Turns turns) {
        List<JsonNode> questionnaires = input.files("A4a").stream().map(file -> (JsonNode) file.document()).toList();
        return Prompt2A4a.run(questionnaires, release, turns);
    }

    /** Module A4b over the client's first HMA file, as Jan's runner takes it. */
    Prompt2Turns.ModuleRun a4b(Prompt2ClientInput input, Prompt2Release release, Prompt2Turns turns) {
        List<Prompt2ClientInput.ClientFile> hma = input.files("A4b");
        return Prompt2A4b.run(hma.isEmpty() ? null : hma.get(0).document(), release, turns);
    }

    /** Module A4d over the client's laboratory reports (IR Combi, Iodine), one turn per report. */
    Prompt2Turns.ModuleRun a4d(Prompt2ClientInput input, Prompt2Release release, Prompt2Turns turns) {
        List<Prompt2A4d.Report> reports = input.files("A4d").stream()
                .map(file -> new Prompt2A4d.Report(file.clientFileId(), file.document())).toList();
        return Prompt2A4d.run(reports, release, turns);
    }

    /**
     * Module A4e over the locked outcomes of A4a–A4d: the neutral observations that the core run adds to Prompt 1.
     *
     * @param lock   module → its newest locked outcome (a module that was not run is left out)
     * @param caseId the client's case, written into the Prompt 1 source
     */
    Prompt2Turns.ModuleRun a4e(Map<String, Prompt2A4e.Locked> lock, String caseId, Prompt2Release release, Prompt2Turns turns) {
        return Prompt2A4e.run(lock, caseId, release, turns);
    }

    /**
     * Module A5, the points for the professional before the intake: after the locked A4a–A4d, a locked_valid A4e and a
     * valid core run made on that A4e.
     *
     * @param intake   the client's intake questionnaire, or null
     * @param personal the client's personal data, or null (only its health fields are used)
     * @param hrvMeasured the client's sources have an HRV measurement, also when A4c did not assess it
     */
    Prompt2Turns.ModuleRun a5(Map<String, Prompt2A4e.Locked> lock, Prompt2A4e.Locked a4e, Prompt2A5.Core core, JsonNode intake,
                              JsonNode personal, boolean hrvMeasured, Prompt2Release release, Prompt2Turns turns) {
        return Prompt2A5.run(lock, a4e, core, intake, personal, hrvMeasured, release, turns);
    }

    /** The live model calls of a module turn. */
    Prompt2Turns.Asker liveAsker() {
        return (label, instructions, input, previous, schema) -> {
            Answer answer = caller.askStructured(label, instructions, input, previous, model, effort,
                    "daisy-p2-" + label.split("_", -1)[0], schema, maxOutputTokens);
            return new Prompt2Turns.Reply(answer.text(), answer.responseId(), answer.usage());
        };
    }
}
