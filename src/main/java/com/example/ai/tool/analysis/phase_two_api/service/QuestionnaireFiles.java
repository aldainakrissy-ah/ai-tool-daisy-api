package com.example.ai.tool.analysis.phase_two_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Which questionnaires come from the backend's files ({@code classpath:questionnaires/*.json}). The loader creates
 * such a questionnaire again at start whenever its ID is missing, so its ID must be changed in the file, not in the
 * admin (renaming it in the database would bring the old one back, with clashing section IDs). Read once.
 */
@Slf4j
@Component
public class QuestionnaireFiles {

    private volatile Map<String, String> fileById;

    /** The file a questionnaire comes from, or null when it was created in the admin. */
    public String fileOf(String questionnaireId) {
        return fileById().get(questionnaireId);
    }

    public boolean isFromFile(String questionnaireId) {
        return fileOf(questionnaireId) != null;
    }

    private Map<String, String> fileById() {
        Map<String, String> files = fileById;
        if (files == null) {
            files = read();
            fileById = files;
        }
        return files;
    }

    private static Map<String, String> read() {
        Map<String, String> files = new HashMap<>();
        ObjectMapper mapper = new ObjectMapper();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath:questionnaires/*.json")) {
                try (InputStream in = resource.getInputStream()) {
                    JsonNode id = mapper.readTree(in).get("id");
                    if (id != null && id.isTextual()) {
                        files.put(id.asText(), resource.getFilename());
                    }
                }
            }
        } catch (IOException e) {
            log.error("Questionnaire files could not be read; every questionnaire is treated as created in the admin", e);
        }
        return Collections.unmodifiableMap(files);
    }
}
