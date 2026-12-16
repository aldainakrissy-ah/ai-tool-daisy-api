package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

/**
 * Prompt 2 cannot run: there is no usable Prompt 2 release (none active, or the active one cannot be read by this
 * backend). The message names only the release and what to do, never file content.
 */
public class Prompt2NotReadyException extends IllegalStateException {

    public Prompt2NotReadyException(String message, Throwable cause) {
        super(message, cause);
    }
}
