package com.example.ai.tool.analysis.phase_two_api.repository;

import com.example.ai.tool.analysis.phase_two_api.entity.Question;
import com.example.ai.tool.analysis.phase_two_api.entity.Questionnaire;
import com.example.ai.tool.analysis.phase_two_api.entity.QuestionnaireResponse;
import com.example.ai.tool.analysis.phase_two_api.entity.Section;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireRepository.IdOwner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** The new lookups against a real (in-memory) database: who owns a section or question ID, and who answered. */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=create-drop", "questionnaire.auto-load-on-startup=false"})
@ContextConfiguration(classes = QuestionnaireRepositoryQueriesTest.QuestionnaireJpa.class)
class QuestionnaireRepositoryQueriesTest {

    /** Only the questionnaire entities and repositories (the application class lives in another package). */
    @EntityScan(basePackageClasses = Questionnaire.class)
    @EnableJpaRepositories(basePackageClasses = QuestionnaireRepository.class)
    static class QuestionnaireJpa {
    }

    @Autowired
    private QuestionnaireRepository questionnaires;
    @Autowired
    private QuestionnaireResponseRepository responses;

    @BeforeEach
    void setUp() {
        Questionnaire ysq = new Questionnaire();
        ysq.setId("YSQ");
        ysq.setIsActive(true);
        ysq.setVersion(1);
        Section section = new Section();
        section.setId("section-1");
        section.setSortOrder(0);
        Question question = new Question();
        question.setId("ysq-q1");
        question.setType("text");
        question.setSortOrder(0);
        question.setSection(section);
        section.getQuestions().add(question);
        ysq.getSections().add(section);
        questionnaires.saveAndFlush(ysq);

        for (String[] response : new String[][]{{"user-1", "c-1"}, {"user-1", "c-1"}, {null, "c-2"}}) {
            QuestionnaireResponse r = new QuestionnaireResponse();
            r.setQuestionnaire(ysq);
            r.setUserId(response[0]);
            r.setClientId(response[1]);
            r.setSessionId(response[1]);
            r.setStartedAt(LocalDateTime.now());
            responses.saveAndFlush(r);
        }
    }

    private static Map<String, String> asMap(List<IdOwner> owners) {
        return owners.stream().collect(Collectors.toMap(IdOwner::getId, IdOwner::getOwner));
    }

    @Test
    void findsTheOwnerOfASectionAndAQuestion() {
        assertEquals(Map.of("section-1", "YSQ"), asMap(questionnaires.findSectionOwners(List.of("section-1", "unknown"))));
        assertEquals(Map.of("ysq-q1", "YSQ"), asMap(questionnaires.findQuestionOwners(List.of("ysq-q1", "unknown"))));
    }

    @Test
    void countsResponsesAndDifferentClients() {
        QuestionnaireResponseRepository.ResponseCounts ysq = responses.countForQuestionnaire("YSQ").orElseThrow();
        assertEquals(3, ysq.getResponses());
        assertEquals(2, ysq.getClients());
        assertTrue(responses.countForQuestionnaire("nope").isEmpty());
    }

    @Test
    void countsPerQuestionnaireForTheAdminList() {
        Questionnaire empty = new Questionnaire();
        empty.setId("melatonin");
        Section emptySection = new Section();
        emptySection.setId("melatonin-s1");
        emptySection.setSortOrder(0);
        empty.getSections().add(emptySection);
        Questionnaire heta = new Questionnaire();
        heta.setId("HETA-14-MEL");
        questionnaires.saveAndFlush(empty);
        questionnaires.saveAndFlush(heta);

        Map<String, String> structure = questionnaires.countSectionsAndQuestions().stream()
                .collect(Collectors.toMap(QuestionnaireRepository.StructureCounts::getId, c -> c.getSections() + "/" + c.getQuestions()));
        assertEquals(Map.of("YSQ", "1/1", "melatonin", "1/0"), structure, "HETA-14-MEL has no sections, so no row");

        Map<String, String> answers = responses.countPerQuestionnaire().stream()
                .collect(Collectors.toMap(QuestionnaireResponseRepository.ResponseCounts::getId, c -> c.getResponses() + "/" + c.getClients()));
        assertEquals(Map.of("YSQ", "3/2"), answers);

        assertEquals(List.of("HETA-14-MEL"), questionnaires.findHetaIds());
    }
}
