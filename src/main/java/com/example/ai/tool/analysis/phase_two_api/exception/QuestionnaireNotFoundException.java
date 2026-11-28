package com.example.ai.tool.analysis.phase_two_api.exception;

/** No questionnaire with this ID; answered with 404. */
public class QuestionnaireNotFoundException extends RuntimeException {

    public QuestionnaireNotFoundException(String id) {
        super("Questionnaire not found: " + id);
    }
}
