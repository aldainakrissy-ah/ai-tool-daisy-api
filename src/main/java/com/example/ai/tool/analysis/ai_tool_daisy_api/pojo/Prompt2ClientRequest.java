package com.example.ai.tool.analysis.ai_tool_daisy_api.pojo;

/**
 * A client for Prompt 2, as the professional app knows it: our client ID (questionnaire answers), the portal email
 * (analyses) and optionally the name, checked against the portal.
 */
public record Prompt2ClientRequest(String clientId, String clientEmail, String clientName) {
}
