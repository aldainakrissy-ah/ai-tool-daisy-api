package com.example.ai.tool.analysis.phase_two_api.controller;

import com.example.ai.tool.analysis.phase_two_api.exception.QuestionnaireConflictException;
import com.example.ai.tool.analysis.phase_two_api.exception.QuestionnaireNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The questionnaire errors as clear answers for the admin: an invalid request is 400, an unknown questionnaire 404,
 * and a clash with existing data 409 with the conflicting IDs. The body is always {@code {error, message}} (plus
 * {@code ids} on 409). Limited to the questionnaire endpoints and ordered first, so the global
 * {@code RuntimeException} handlers do not turn these into 500s. Logs carry IDs only.
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@ControllerAdvice(assignableTypes = QuestionnaireController.class)
public class QuestionnaireExceptionHandler {

    @ExceptionHandler(QuestionnaireConflictException.class)
    public ResponseEntity<Map<String, Object>> conflict(QuestionnaireConflictException e) {
        log.warn("Questionnaire change refused ({}): {}", e.getReason(), e.getMessage());
        Map<String, Object> body = body(HttpStatus.CONFLICT, e.getMessage());
        body.put("ids", e.getIds());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(QuestionnaireNotFoundException.class)
    public ResponseEntity<Map<String, Object>> notFound(QuestionnaireNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body(HttpStatus.NOT_FOUND, e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException e) {
        log.warn("Invalid questionnaire request: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body(HttpStatus.BAD_REQUEST, e.getMessage()));
    }

    private static Map<String, Object> body(HttpStatus status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", status.getReasonPhrase());
        body.put("message", message);
        return body;
    }
}
