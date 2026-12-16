package com.example.ai.tool.analysis.ai_tool_daisy_api.pojo;

import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt1ExperimentResult.CallUsage;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * A Prompt 2 run as the run endpoints return it. {@code result} (output.json, the platform result) is filled only by
 * the latest-result endpoint, and only for a VALID run; the other answers hold no client text.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Prompt2RunDto {
    private String runId;
    /** QUEUED, RUNNING, VALID, FAILED or INTERRUPTED. */
    private String status;
    /** The step the run is in or reached: A4a … A4e, core A1 … core D, A5, final. */
    private String currentStep;
    private LocalDateTime createdAt;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private String releaseName;
    private String prompt1ReleaseName;
    private String basisRunId;
    private String coreRunId;
    private String model;
    private String reasoningEffort;
    private String coreModel;
    private String coreReasoningEffort;
    /** Module → its lock status, e.g. locked_valid or locked_not_present. */
    private Map<String, String> modules;
    private Long inputTokens;
    private Long cachedInputTokens;
    private Long outputTokens;
    private Double estimatedCostUsd;
    private List<CallUsage> calls;
    private List<String> notes;
    private String error;
    private String clientId;
    private String clientName;
    private String professionalId;
    private String professionalName;
    /** output.json of a VALID run (latest-result endpoint only). */
    private JsonNode result;
}
