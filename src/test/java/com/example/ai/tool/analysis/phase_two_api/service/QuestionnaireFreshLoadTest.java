package com.example.ai.tool.analysis.phase_two_api.service;

import com.example.ai.tool.analysis.phase_two_api.entity.Questionnaire;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A fresh database (a new environment, or a test) loads every questionnaire file at start, with the real service and
 * its safeguards: every questionnaire is created with all the questions of its file, and none is refused or loses a
 * section to another one.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=create-drop", "questionnaire.auto-load-on-startup=true",
        // the options table has a column "value", a reserved word in H2 (not in Postgres)
        "spring.datasource.url=jdbc:h2:mem:fresh-load;NON_KEYWORDS=VALUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = QuestionnaireFreshLoadTest.Config.class)
class QuestionnaireFreshLoadTest {

    @EntityScan(basePackageClasses = Questionnaire.class)
    @EnableJpaRepositories(basePackageClasses = QuestionnaireRepository.class)
    @Import({QuestionnaireService.class, QuestionnaireLoaderService.class, QuestionnaireFiles.class})
    static class Config {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }

    @Autowired
    private QuestionnaireLoaderService loader;
    @Autowired
    private QuestionnaireRepository questionnaires;

    @Test
    void everyFileLoadsCompletely() throws Exception {
        loader.loadAllQuestionnaires();

        Map<String, Integer> expected = new HashMap<>();
        ObjectMapper mapper = new ObjectMapper();
        for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath:questionnaires/*.json")) {
            try (InputStream in = resource.getInputStream()) {
                JsonNode file = mapper.readTree(in);
                int questions = 0;
                for (JsonNode section : file.path("sections")) {
                    questions += section.path("questions").size();
                }
                expected.put(file.path("id").asText(), questions);
            }
        }

        Map<String, Integer> loaded = new HashMap<>();
        for (Questionnaire questionnaire : questionnaires.findAll()) {
            loaded.put(questionnaire.getId(), questionnaire.getSections().stream().mapToInt(s -> s.getQuestions().size()).sum());
        }
        assertEquals(expected, loaded);
    }
}
