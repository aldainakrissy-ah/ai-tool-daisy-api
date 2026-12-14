package com.example.ai.tool.analysis.ai_tool_daisy_api.pojo;

/**
 * Starts Prompt 2 for a client from the professional app: IDs and names only; the sources are gathered from our own
 * databases and the run builds on the client's latest VALID Prompt 1 run.
 *
 * @param clientId         our client ID (questionnaire answers, Prompt 1 runs)
 * @param clientEmail      the portal email (personal data and analyses)
 * @param clientName       optional, checked against the portal
 * @param professionalName optional; without it the run is stored with professional "client"
 */
public record Prompt2RunRequest(String clientId, String clientEmail, String clientName, String professionalId,
                                String professionalName) {
}
