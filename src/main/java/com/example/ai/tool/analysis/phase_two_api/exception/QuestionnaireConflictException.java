package com.example.ai.tool.analysis.phase_two_api.exception;

import lombok.Getter;

import java.util.List;

/**
 * A questionnaire change that would clash with data that already exists: the questionnaire ID is taken, a section or
 * question ID already belongs to another questionnaire (section and question IDs are unique across all
 * questionnaires), or clients have answered the questionnaire. Answered with 409 and the conflicting IDs.
 */
@Getter
public class QuestionnaireConflictException extends RuntimeException {

    public enum Reason { ID_TAKEN, IDS_TAKEN, HAS_RESPONSES, FROM_FILE }

    private final Reason reason;
    private final List<String> ids;

    private QuestionnaireConflictException(Reason reason, String message, List<String> ids) {
        super(message);
        this.reason = reason;
        this.ids = List.copyOf(ids);
    }

    public static QuestionnaireConflictException idTaken(String id) {
        return new QuestionnaireConflictException(Reason.ID_TAKEN, "Questionnaire with ID " + id + " already exists", List.of(id));
    }

    /** {@code descriptions} name each clash for people, e.g. "section core-values (ethos-scan-adult)". */
    public static QuestionnaireConflictException idsTaken(List<String> ids, List<String> descriptions) {
        return new QuestionnaireConflictException(Reason.IDS_TAKEN,
                "These IDs already belong to another questionnaire: " + String.join(", ", descriptions), ids);
    }

    /** {@code refusal} completes the sentence, e.g. "cannot be deleted" or "keeps its ID". */
    public static QuestionnaireConflictException hasResponses(String id, long clients, String refusal) {
        return new QuestionnaireConflictException(Reason.HAS_RESPONSES,
                "Questionnaire " + id + " has answers from " + clients + " client" + (clients == 1 ? "" : "s")
                        + " and " + refusal, List.of(id));
    }

    public static QuestionnaireConflictException fromFile(String id, String file) {
        return new QuestionnaireConflictException(Reason.FROM_FILE, "Questionnaire " + id + " comes from the backend file "
                + file + "; change its ID in that file instead", List.of(id));
    }
}
