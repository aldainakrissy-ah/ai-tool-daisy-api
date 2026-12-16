package com.example.ai.tool.analysis.ai_tool_daisy_api.controller;

import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt2RunDto;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt2RunRequest;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2RunService;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2RunService.Client;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2RunService.Submit;
import lombok.AllArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Objects;

/**
 * Prompt 2 for a client, started by the professional app with IDs: the sources are gathered from our own databases,
 * the run builds on the client's latest VALID Prompt 1 run and goes to the background. Status answers hold no client
 * text; the latest-result answer holds the platform result (output.json). Errors: {@link Prompt1ExceptionHandler}.
 */
@RestController
@RequestMapping("/api/v1/ai-tool-daisy/analyze/prompt2/runs")
@AllArgsConstructor
@CrossOrigin(origins = "*")
public class Prompt2RunController {

    private final Prompt2RunService runService;

    /**
     * 202 with the queued run; 200 with the client's QUEUED or RUNNING run when there is one (no second run); 400 when
     * clientId or clientEmail is missing; 404/409 when the client cannot be run (no valid Prompt 1 result, its files are
     * gone, the intake changed, a Prompt 1 run is still running, or the client data cannot be used); 503 when Prompt 2
     * is not ready or the queue is full.
     */
    @PostMapping
    public ResponseEntity<Prompt2RunDto> start(@RequestBody Prompt2RunRequest request) {
        Client client = new Client(Prompt1RunController.required(request.clientId(), "clientId"),
                Prompt1RunController.required(request.clientEmail(), "clientEmail"),
                Prompt1RunController.optional(request.clientName()), Prompt1RunController.optional(request.professionalId()),
                Objects.requireNonNullElse(Prompt1RunController.optional(request.professionalName()), Prompt1RunController.NO_PROFESSIONAL));
        Submit submitted = runService.submit(client);
        return submitted.existing() ? ResponseEntity.ok(submitted.run()) : ResponseEntity.accepted().body(submitted.run());
    }

    /** One run: its status, step, releases, usage, notes and error, without client text. */
    @GetMapping("/{runId}")
    public ResponseEntity<Prompt2RunDto> get(@PathVariable String runId) {
        return ResponseEntity.of(runService.status(runId));
    }

    /** The client's latest VALID run with its platform result (output.json); 404 when there is none. */
    @GetMapping("/latest")
    public ResponseEntity<Prompt2RunDto> latest(@RequestParam String clientId) {
        return ResponseEntity.of(runService.latest(Prompt1RunController.required(clientId, "clientId")));
    }

    /** A client's or a professional's runs, newest first, without results. */
    @GetMapping
    public ResponseEntity<List<Prompt2RunDto>> list(@RequestParam(required = false) String clientId,
                                                    @RequestParam(required = false) String professionalName,
                                                    @RequestParam(defaultValue = "20") int limit) {
        String client = Prompt1RunController.optional(clientId);
        if (client != null) {
            return ResponseEntity.ok(runService.listForClient(client, limit));
        }
        return ResponseEntity.ok(runService.listForProfessional(
                Prompt1RunController.required(professionalName, "clientId or professionalName"), limit));
    }
}
