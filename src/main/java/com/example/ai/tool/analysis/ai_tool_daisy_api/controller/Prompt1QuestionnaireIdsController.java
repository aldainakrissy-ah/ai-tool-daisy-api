package com.example.ai.tool.analysis.ai_tool_daisy_api.controller;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1QuestionnaireIds;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Which questionnaire IDs Prompt 1 can recommend (IDs only), for the questionnaire admin. */
@RestController
@RequestMapping("/api/v1/ai-tool-daisy/prompt1")
@RequiredArgsConstructor
public class Prompt1QuestionnaireIdsController {

    private final Prompt1QuestionnaireIds questionnaireIds;

    @GetMapping("/questionnaire-ids")
    public Prompt1QuestionnaireIds.Result questionnaireIds() {
        return questionnaireIds.current();
    }
}
