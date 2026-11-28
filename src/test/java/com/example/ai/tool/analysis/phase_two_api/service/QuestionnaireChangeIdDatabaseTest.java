package com.example.ai.tool.analysis.phase_two_api.service;

import com.example.ai.tool.analysis.phase_two_api.entity.Questionnaire;
import com.example.ai.tool.analysis.phase_two_api.pojo.LocalizedTextDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.SectionDto;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Change ID against a real (in-memory) database: the sections and questions move along, with the same IDs. */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=create-drop", "questionnaire.auto-load-on-startup=false",
        "spring.datasource.url=jdbc:h2:mem:change-id;NON_KEYWORDS=VALUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = QuestionnaireChangeIdDatabaseTest.Config.class)
class QuestionnaireChangeIdDatabaseTest {

    @EntityScan(basePackageClasses = Questionnaire.class)
    @EnableJpaRepositories(basePackageClasses = QuestionnaireRepository.class)
    @Import({QuestionnaireService.class, QuestionnaireFiles.class})
    static class Config {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }

    @Autowired
    private QuestionnaireService service;
    @Autowired
    private QuestionnaireRepository questionnaires;
    @Autowired
    private EntityManager entityManager;

    private static SectionDto section(String id, String... questionIds) {
        SectionDto section = new SectionDto();
        section.setId(id);
        section.setTitle(new LocalizedTextDto(id, id));
        for (String questionId : questionIds) {
            QuestionDto question = new QuestionDto();
            question.setId(questionId);
            question.setType("text");
            question.setText(new LocalizedTextDto("Text " + questionId, "Tekst " + questionId));
            section.getQuestions().add(question);
        }
        return section;
    }

    @Test
    void theQuestionnaireMovesToTheNewIdWithItsSectionsAndQuestions() {
        QuestionnaireDto old = new QuestionnaireDto();
        old.setId("herstel-ritme-old");
        old.setTitle(new LocalizedTextDto("Recovery, rhythm and shifting gears", "Herstel, ritme en schakelen"));
        old.setSections(List.of(section("hr-s1", "hr-q1", "hr-q2"), section("hr-s2", "hr-q3")));
        service.createQuestionnaire(old);
        entityManager.flush();
        entityManager.clear();

        QuestionnaireDto moved = service.changeId("herstel-ritme-old", "herstel-ritme");
        entityManager.flush();
        entityManager.clear();

        assertEquals("herstel-ritme", moved.getId());
        assertFalse(questionnaires.existsById("herstel-ritme-old"));
        QuestionnaireDto reloaded = service.getQuestionnaireById("herstel-ritme").orElseThrow();
        assertEquals("Herstel, ritme en schakelen", reloaded.getTitle().getNl());
        assertEquals(List.of("hr-s1", "hr-s2"), reloaded.getSections().stream().map(SectionDto::getId).toList());
        assertEquals(List.of("hr-q1", "hr-q2"), reloaded.getSections().get(0).getQuestions().stream().map(QuestionDto::getId).toList());
        assertEquals("Tekst hr-q3", reloaded.getSections().get(1).getQuestions().get(0).getText().getNl());
        Map<String, String> owners = questionnaires.findQuestionOwners(List.of("hr-q1", "hr-q2", "hr-q3")).stream()
                .collect(Collectors.toMap(QuestionnaireRepository.IdOwner::getId, QuestionnaireRepository.IdOwner::getOwner));
        assertEquals(Map.of("hr-q1", "herstel-ritme", "hr-q2", "herstel-ritme", "hr-q3", "herstel-ritme"), owners);
    }
}
