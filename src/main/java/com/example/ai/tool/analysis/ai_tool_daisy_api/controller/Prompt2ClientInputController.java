package com.example.ai.tool.analysis.ai_tool_daisy_api.controller;

import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt2ClientRequest;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2ClientInput;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2ClientInputBuilder;
import lombok.AllArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * The Prompt 2 sources of a client as the backend gathers them from our databases (questionnaires, HMA, HRV, IR
 * Combi, Iodine), in Jan's file form, with the modules that have none. Errors: {@link Prompt1ExceptionHandler}
 * (503 without an active Prompt 2 release, 404/409 when the email gives no single portal client with this name).
 */
@RestController
@RequestMapping("/api/v1/ai-tool-daisy/analyze/prompt2")
@AllArgsConstructor
@CrossOrigin(origins = "*")
public class Prompt2ClientInputController {

    private final Prompt2ClientInputBuilder inputBuilder;

    /** 200 with the client's sources; 400 when clientId or clientEmail is missing. */
    @PostMapping("/client-input")
    public Prompt2ClientInput clientInput(@RequestBody Prompt2ClientRequest request) {
        return inputBuilder.build(Prompt1RunController.required(request.clientId(), "clientId"),
                Prompt1RunController.required(request.clientEmail(), "clientEmail"),
                Prompt1RunController.optional(request.clientName()));
    }
}
