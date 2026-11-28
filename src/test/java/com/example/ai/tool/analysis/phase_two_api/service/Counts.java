package com.example.ai.tool.analysis.phase_two_api.service;

import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireResponseRepository;

/** A response-count row as the repository returns it, for the service tests. */
record Counts(String getId, Long getResponses, Long getClients) implements QuestionnaireResponseRepository.ResponseCounts {
}
