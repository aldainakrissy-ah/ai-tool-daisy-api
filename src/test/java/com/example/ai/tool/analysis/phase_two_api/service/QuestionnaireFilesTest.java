package com.example.ai.tool.analysis.phase_two_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.InputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The questionnaire files the backend loads at start. Section and question IDs are unique across all questionnaires
 * (database keys), so two files may never share one: on a fresh database the second file would be refused (or, before
 * the safeguards, would take the section over from the first).
 */
class QuestionnaireFilesTest {

    private static final Map<String, JsonNode> files = new TreeMap<>();

    @BeforeAll
    static void readFiles() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath:questionnaires/*.json")) {
            try (InputStream in = resource.getInputStream()) {
                files.put(resource.getFilename(), mapper.readTree(in));
            }
        }
        assertFalse(files.isEmpty(), "no questionnaire files found");
    }

    @Test
    void everyFileHasAValidUniqueQuestionnaireId() {
        Map<String, String> fileById = new HashMap<>();
        for (Map.Entry<String, JsonNode> file : files.entrySet()) {
            String id = file.getValue().path("id").asText(null);
            assertTrue(QuestionnaireIds.isValid(id), file.getKey() + " has an invalid ID: " + id);
            String other = fileById.put(id, file.getKey());
            assertNull(other, "ID " + id + " is used by " + other + " and " + file.getKey());
        }
    }

    @Test
    void noSectionOrQuestionIdIsUsedTwice() {
        Map<String, String> sections = new HashMap<>();
        Map<String, String> questions = new HashMap<>();
        List<String> clashes = new ArrayList<>();
        for (Map.Entry<String, JsonNode> file : files.entrySet()) {
            for (JsonNode section : file.getValue().path("sections")) {
                remember(sections, "section", section.path("id").asText(), file.getKey(), clashes);
                for (JsonNode question : section.path("questions")) {
                    remember(questions, "question", question.path("id").asText(), file.getKey(), clashes);
                }
            }
        }
        assertEquals(List.of(), clashes);
    }

    @Test
    void heta14MelatonineKeepsItsOwnSectionAndQuestions() {
        JsonNode melatonine = files.values().stream().filter(f -> f.path("id").asText().equals("HETA-14-MEL")).findFirst().orElseThrow();
        assertEquals(4, melatonine.path("sections").get(0).path("questions").size());
    }

    private static void remember(Map<String, String> seen, String kind, String id, String file, List<String> clashes) {
        String other = seen.put(id, file);
        if (other != null) {
            clashes.add(kind + " " + id + " in " + other + " and " + file);
        }
    }
}
