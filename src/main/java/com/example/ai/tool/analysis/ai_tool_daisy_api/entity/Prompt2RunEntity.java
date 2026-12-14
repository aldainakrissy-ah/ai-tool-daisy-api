package com.example.ai.tool.analysis.ai_tool_daisy_api.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * One Prompt 2 run of a client (Jan's {@code p2_run_all.py}): the modules A4a–A4d, A4e, the core run on top of the
 * client's Prompt 1 run, A5 and the final step. It keeps the releases, settings, usage and the step it reached; the
 * three results only when the run is {@code VALID}. The working files are in {@code prompt1_run_file}: the module, A5
 * and final files under this run's ID ({@code modules/…}, {@code final/…}), the core run's under {@link #coreRunId}.
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "prompt2_run", indexes = {
        @Index(name = "idx_prompt2_run_created_at", columnList = "created_at"),
        @Index(name = "idx_prompt2_run_client_id", columnList = "client_id"),
        @Index(name = "idx_prompt2_run_professional_name", columnList = "professional_name")})
public class Prompt2RunEntity {

    @Id
    @Column(name = "id", length = 36)
    private String id;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Prompt1RunEntity.Status status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    /** The step the run is in or the last one it reached: A4a, A4b, A4c, A4d, A4e, core A1 … core D, A5, final. */
    @Column(name = "current_step", length = 16)
    private String currentStep;

    /** The Prompt 2 release (modules, A5, final step). */
    @Column(name = "release_id", length = 36)
    private String releaseId;

    @Column(name = "release_name", length = 64)
    private String releaseName;

    /** The Prompt 1 release of the core run. */
    @Column(name = "prompt1_release_name", length = 64)
    private String prompt1ReleaseName;

    /** The client's VALID Prompt 1 run the core run builds on. */
    @Column(name = "basis_run_id", length = 36)
    private String basisRunId;

    /** The core run's ID: its working files are stored under it. */
    @Column(name = "core_run_id", length = 36)
    private String coreRunId;

    /** Model and effort of the module turns (A4a–A4e, A5). */
    @Column(name = "model")
    private String model;

    @Column(name = "reasoning_effort")
    private String reasoningEffort;

    /** Model and effort of the core run: those of the Prompt 1 basis run, as Jan's runner takes them. */
    @Column(name = "core_model")
    private String coreModel;

    @Column(name = "core_reasoning_effort")
    private String coreReasoningEffort;

    /** Module → its lock status (JSON), as the run reached them. */
    @Column(name = "modules", columnDefinition = "text")
    private String modules;

    @Column(name = "input_tokens")
    private Long inputTokens;

    @Column(name = "cached_input_tokens")
    private Long cachedInputTokens;

    @Column(name = "output_tokens")
    private Long outputTokens;

    @Column(name = "estimated_cost_usd")
    private Double estimatedCostUsd;

    /** Per-call usage (JSON): module turns and core turns. */
    @Column(name = "calls", columnDefinition = "text")
    private String calls;

    /** Notes from the run (JSON list): Jan's LET OP messages, warnings, what was left out. */
    @Column(name = "notes", columnDefinition = "text")
    private String notes;

    /** output.json, the platform result; only for VALID runs. */
    @Column(name = "production_result", columnDefinition = "text")
    private String productionResult;

    /** output_controle.json; only for VALID runs. */
    @Column(name = "result", columnDefinition = "text")
    private String result;

    /** input_prompt3.json, the transfer to Prompt 3; only for VALID runs. */
    @Column(name = "prompt3_input", columnDefinition = "text")
    private String prompt3Input;

    @Column(name = "error", columnDefinition = "text")
    private String error;

    @Column(name = "client_id", length = 64)
    private String clientId;

    @Column(name = "client_name")
    private String clientName;

    @Column(name = "professional_id", length = 64)
    private String professionalId;

    @Column(name = "professional_name")
    private String professionalName;
}
