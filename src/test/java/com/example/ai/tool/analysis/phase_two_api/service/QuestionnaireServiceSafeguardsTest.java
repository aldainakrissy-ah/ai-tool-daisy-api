package com.example.ai.tool.analysis.phase_two_api.service;

import com.example.ai.tool.analysis.phase_two_api.entity.Questionnaire;
import com.example.ai.tool.analysis.phase_two_api.entity.Section;
import com.example.ai.tool.analysis.phase_two_api.exception.QuestionnaireConflictException;
import com.example.ai.tool.analysis.phase_two_api.exception.QuestionnaireNotFoundException;
import com.example.ai.tool.analysis.phase_two_api.pojo.LocalizedTextDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.SectionDto;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionRepository;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireRepository;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireRepository.IdOwner;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireResponseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * The admin safeguards: a new questionnaire needs a valid, free ID; it may never take another questionnaire's section
 * or question; an update may not add another questionnaire's section; an answered questionnaire cannot be deleted.
 * Every refusal happens before anything is saved or deleted.
 */
class QuestionnaireServiceSafeguardsTest {

    private record Owner(String id, String owner) implements IdOwner {
        public String getId() {
            return id;
        }

        public String getOwner() {
            return owner;
        }
    }

    /** The stored questionnaires, and which questionnaire owns each section and question ID. */
    private final Map<String, Questionnaire> table = new HashMap<>();
    private final Map<String, String> sectionOwners = new HashMap<>();
    private final Map<String, String> questionOwners = new HashMap<>();
    private QuestionnaireRepository questionnaires;
    private QuestionnaireResponseRepository responses;
    private final QuestionnaireFiles files = mock(QuestionnaireFiles.class);
    private QuestionnaireService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        questionnaires = mock(QuestionnaireRepository.class);
        when(questionnaires.existsById(anyString())).thenAnswer(call -> table.containsKey(call.<String>getArgument(0)));
        when(questionnaires.findById(anyString())).thenAnswer(call -> Optional.ofNullable(table.get(call.<String>getArgument(0))));
        when(questionnaires.save(any())).thenAnswer(call -> {
            Questionnaire questionnaire = call.getArgument(0);
            table.put(questionnaire.getId(), questionnaire);
            for (Section section : questionnaire.getSections()) {
                sectionOwners.put(section.getId(), questionnaire.getId());
                section.getQuestions().forEach(question -> questionOwners.put(question.getId(), questionnaire.getId()));
            }
            return questionnaire;
        });
        when(questionnaires.findSectionOwners(anyCollection())).thenAnswer(call -> owners(sectionOwners, call.getArgument(0)));
        when(questionnaires.findQuestionOwners(anyCollection())).thenAnswer(call -> owners(questionOwners, call.getArgument(0)));
        QuestionRepository questions = mock(QuestionRepository.class);
        when(questions.existsById(anyString())).thenAnswer(call -> questionOwners.containsKey(call.<String>getArgument(0)));
        responses = mock(QuestionnaireResponseRepository.class);
        service = new QuestionnaireService(questionnaires, questions, responses, files);
    }

    private static List<IdOwner> owners(Map<String, String> owners, Collection<String> ids) {
        return ids.stream().filter(owners::containsKey).map(id -> (IdOwner) new Owner(id, owners.get(id))).toList();
    }

    private static QuestionnaireDto questionnaire(String id, SectionDto... sections) {
        QuestionnaireDto dto = new QuestionnaireDto();
        dto.setId(id);
        dto.setTitle(new LocalizedTextDto(id, id));
        dto.setSections(new ArrayList<>(List.of(sections)));
        return dto;
    }

    private static SectionDto section(String id, String... questionIds) {
        SectionDto dto = new SectionDto();
        dto.setId(id);
        dto.setTitle(new LocalizedTextDto(id, id));
        for (String questionId : questionIds) {
            QuestionDto question = new QuestionDto();
            question.setId(questionId);
            question.setType("text");
            question.setText(new LocalizedTextDto(questionId, questionId));
            dto.getQuestions().add(question);
        }
        return dto;
    }

    /** YSQ as on production before Jan's questionnaires: it owns section-1 with two questions. */
    private void givenYsq() {
        service.createQuestionnaire(questionnaire("YSQ", section("section-1", "ysq-q1", "ysq-q2"), section("section-2", "ysq-q3")));
        clearInvocations(questionnaires);
    }

    // --- create ---

    @Test
    void aValidNewQuestionnaireIsCreated() {
        QuestionnaireDto created = service.createQuestionnaire(questionnaire("herstel-ritme", section("herstel-ritme-s1", "q-1", "q-2")));

        assertEquals("herstel-ritme", created.getId());
        assertEquals(List.of("q-1", "q-2"), table.get("herstel-ritme").getSections().get(0).getQuestions().stream().map(q -> q.getId()).toList());
    }

    @Test
    void anInvalidIdIsRefusedBeforeAnythingIsSaved() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.createQuestionnaire(questionnaire("herstel, ritme en schakelen", section("s-1", "q-1"))));

        assertTrue(e.getMessage().contains("herstel, ritme en schakelen"));
        verify(questionnaires, never()).save(any());
    }

    @Test
    void aTakenIdIsAConflict() {
        givenYsq();

        QuestionnaireConflictException e = assertThrows(QuestionnaireConflictException.class,
                () -> service.createQuestionnaire(questionnaire("YSQ", section("other-s1", "other-q1"))));

        assertEquals(QuestionnaireConflictException.Reason.ID_TAKEN, e.getReason());
        verify(questionnaires, never()).save(any());
    }

    @Test
    void aSectionOfAnotherQuestionnaireIsNeverTakenOver() {
        givenYsq();
        Section ysqSection1 = table.get("YSQ").getSections().get(0);

        QuestionnaireConflictException e = assertThrows(QuestionnaireConflictException.class,
                () -> service.createQuestionnaire(questionnaire("relaties", section("section-1", "q-new"))));

        assertEquals(QuestionnaireConflictException.Reason.IDS_TAKEN, e.getReason());
        assertEquals(List.of("section-1"), e.getIds());
        assertTrue(e.getMessage().contains("section section-1 (YSQ)"), e.getMessage());
        verify(questionnaires, never()).save(any());
        assertSame(ysqSection1, table.get("YSQ").getSections().get(0), "YSQ keeps its section");
        assertEquals(List.of("ysq-q1", "ysq-q2"), ysqSection1.getQuestions().stream().map(q -> q.getId()).toList());
        assertFalse(table.containsKey("relaties"));
    }

    @Test
    void aQuestionOfAnotherQuestionnaireIsAConflictAndAllClashesAreReportedTogether() {
        givenYsq();

        QuestionnaireConflictException e = assertThrows(QuestionnaireConflictException.class,
                () -> service.createQuestionnaire(questionnaire("relaties", section("section-2", "ysq-q1", "q-new"))));

        assertEquals(List.of("section-2", "ysq-q1"), e.getIds());
        assertTrue(e.getMessage().contains("question ysq-q1 (YSQ)"), e.getMessage());
        verify(questionnaires, never()).save(any());
    }

    @Test
    void anIdUsedTwiceInOneRequestIsRefused() {
        IllegalArgumentException sections = assertThrows(IllegalArgumentException.class,
                () -> service.createQuestionnaire(questionnaire("drang", section("drang-s1", "q-1"), section("drang-s1", "q-2"))));
        IllegalArgumentException questions = assertThrows(IllegalArgumentException.class,
                () -> service.createQuestionnaire(questionnaire("drang", section("drang-s1", "q-1", "q-1"))));

        assertTrue(sections.getMessage().contains("drang-s1"));
        assertTrue(questions.getMessage().contains("q-1"));
        verify(questionnaires, never()).save(any());
    }

    @Test
    void sectionsAndQuestionsWithoutAnIdGetARandomOne() {
        QuestionnaireDto created = service.createQuestionnaire(questionnaire("buik", section(null, (String) null)));

        assertNotNull(created.getSections().get(0).getId());
        assertNotNull(created.getSections().get(0).getQuestions().get(0).getId());
    }

    // --- update ---

    @Test
    void anUpdateMayNotAddASectionOfAnotherQuestionnaire() {
        givenYsq();
        service.createQuestionnaire(questionnaire("relaties", section("relaties-s1", "rel-q1")));
        clearInvocations(questionnaires);

        QuestionnaireConflictException e = assertThrows(QuestionnaireConflictException.class,
                () -> service.updateQuestionnaire("relaties", questionnaire("relaties", section("relaties-s1", "rel-q1"), section("section-1", "q-x"))));

        assertEquals(List.of("section-1"), e.getIds());
        verify(questionnaires, never()).save(any());
        assertEquals(List.of("relaties-s1"), table.get("relaties").getSections().stream().map(Section::getId).toList(), "nothing changed");
        assertEquals("YSQ", sectionOwners.get("section-1"));
    }

    @Test
    void anUpdateOfItsOwnSectionsStillWorks() {
        givenYsq();

        service.updateQuestionnaire("YSQ", questionnaire("YSQ", section("section-1", "ysq-q1", "ysq-q2", "ysq-q9"), section("section-2", "ysq-q3"),
                section("ysq-s3", "ysq-q10")));

        assertEquals(List.of("section-1", "section-2", "ysq-s3"), table.get("YSQ").getSections().stream().map(Section::getId).toList());
    }

    @Test
    void updatingAnUnknownQuestionnaireIsNotFound() {
        assertThrows(QuestionnaireNotFoundException.class, () -> service.updateQuestionnaire("nope", questionnaire("nope")));
    }

    // --- delete ---

    @Test
    void aQuestionnaireWithoutAnswersIsDeleted() {
        givenYsq();
        when(responses.countForQuestionnaire("YSQ")).thenReturn(Optional.empty());

        service.deleteQuestionnaire("YSQ");

        verify(questionnaires).deleteById("YSQ");
    }

    @Test
    void anAnsweredQuestionnaireIsNotDeletedAndSaysHowManyClients() {
        givenYsq();
        when(responses.countForQuestionnaire("YSQ")).thenReturn(Optional.of(new Counts("YSQ", 3L, 2L)));

        QuestionnaireConflictException e = assertThrows(QuestionnaireConflictException.class, () -> service.deleteQuestionnaire("YSQ"));

        assertEquals(QuestionnaireConflictException.Reason.HAS_RESPONSES, e.getReason());
        assertEquals("Questionnaire YSQ has answers from 2 clients and cannot be deleted", e.getMessage());
        verify(questionnaires, never()).deleteById(any());
    }

    @Test
    void oneClientIsSingular() {
        assertEquals("Questionnaire melatonin has answers from 1 client and cannot be deleted",
                QuestionnaireConflictException.hasResponses("melatonin", 1, "cannot be deleted").getMessage());
    }

    @Test
    void deletingAnUnknownQuestionnaireIsNotFound() {
        assertThrows(QuestionnaireNotFoundException.class, () -> service.deleteQuestionnaire("nope"));
        verify(questionnaires, never()).deleteById(any());
    }
}
