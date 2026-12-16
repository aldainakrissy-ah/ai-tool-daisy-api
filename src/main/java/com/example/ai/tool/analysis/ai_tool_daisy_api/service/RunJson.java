package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

/** The JSON columns of the Prompt 1 and Prompt 2 run tables. */
@Slf4j
final class RunJson {

    private RunJson() {
    }

    static String write(ObjectMapper mapper, Object value) {
        try {
            return value == null ? null : mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise run data: " + e.getOriginalMessage(), e);
        }
    }

    /** The stored value, or the fallback when there is none or it cannot be read. */
    static <T> T read(ObjectMapper mapper, String json, TypeReference<T> type, T fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            log.warn("Could not read stored run data: {}", e.getOriginalMessage());
            return fallback;
        }
    }
}
