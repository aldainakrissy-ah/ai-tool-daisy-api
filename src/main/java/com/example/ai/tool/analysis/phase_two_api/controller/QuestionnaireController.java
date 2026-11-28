package com.example.ai.tool.analysis.phase_two_api.controller;

import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireSummaryDto;
import com.example.ai.tool.analysis.phase_two_api.service.QuestionnaireService;
import com.example.ai.tool.analysis.phase_two_api.service.QuestionnaireLoaderService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/v1/questionnaires")
@RequiredArgsConstructor
@Slf4j
@CrossOrigin(origins = "*")
public class QuestionnaireController {
    
    private final QuestionnaireService questionnaireService;
    private final QuestionnaireLoaderService questionnaireLoaderService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    
    @GetMapping
    public ResponseEntity<List<QuestionnaireDto>> getAllActiveQuestionnaires() {
        try {
            List<QuestionnaireDto> questionnaires = questionnaireService.getAllActiveQuestionnaires();
            return ResponseEntity.ok(questionnaires);
        } catch (Exception e) {
            log.error("Error retrieving questionnaires", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }
    
    /** The admin list: every questionnaire with its counts, without sections and questions. */
    @GetMapping("/summaries")
    public List<QuestionnaireSummaryDto> getSummaries() {
        return questionnaireService.getSummaries();
    }

    @GetMapping("/{id}")
    public ResponseEntity<QuestionnaireDto> getQuestionnaire(@PathVariable String id) {
        try {
            return questionnaireService.getQuestionnaireById(id)
                    .map(ResponseEntity::ok)
                    .orElse(ResponseEntity.notFound().build());
        } catch (Exception e) {
            log.error("Error retrieving questionnaire: {}", id, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }
    
    // Create, update and delete answer their errors through QuestionnaireExceptionHandler:
    // 400 invalid request, 404 unknown questionnaire, 409 clash with existing data (with the IDs).

    @PostMapping("/create")
    public ResponseEntity<QuestionnaireDto> createQuestionnaire(@RequestBody QuestionnaireDto questionnaireDto) {
        return ResponseEntity.status(HttpStatus.CREATED).body(questionnaireService.createQuestionnaire(questionnaireDto));
    }

    @PutMapping("/{id}")
    public ResponseEntity<QuestionnaireDto> updateQuestionnaire(
            @PathVariable String id,
            @RequestBody QuestionnaireDto questionnaireDto) {
        return ResponseEntity.ok(questionnaireService.updateQuestionnaire(id, questionnaireDto));
    }

    @PutMapping("/{id}/upload")
    public ResponseEntity<QuestionnaireDto> updateQuestionnaireWithUpload(
            @PathVariable String id,
            @RequestBody JsonNode jsonNode) {
        QuestionnaireDto questionnaireDto = questionnaireLoaderService.parseJsonToQuestionnaireDto(jsonNode);
        return ResponseEntity.ok(questionnaireService.updateQuestionnaire(id, questionnaireDto));
    }

    /** The body of a Change ID request. */
    public record ChangeIdRequest(String newId) {
    }

    /** Gives the questionnaire a new ID (only when it has no answers and is not from a backend file). */
    @PostMapping("/{id}/change-id")
    public ResponseEntity<QuestionnaireDto> changeId(@PathVariable String id, @RequestBody ChangeIdRequest request) {
        return ResponseEntity.ok(questionnaireService.changeId(id, request == null ? null : request.newId()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteQuestionnaire(@PathVariable String id) {
        questionnaireService.deleteQuestionnaire(id);
        return ResponseEntity.noContent().build();
    }
    
    @PostMapping("/load-json")
    public ResponseEntity<?> loadQuestionnaireFromJson(@RequestParam String fileName) {
        try {
            questionnaireLoaderService.loadQuestionnaireFromJson(fileName);
            return ResponseEntity.ok("Questionnaire loaded successfully");
        } catch (IOException e) {
            log.error("Error loading questionnaire: {}", fileName, e);
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
        } catch (Exception e) {
            log.error("Error loading questionnaire: {}", fileName, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }
}
