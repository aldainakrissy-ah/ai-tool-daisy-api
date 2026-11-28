package com.example.ai.tool.analysis.phase_two_api.service;

import com.example.ai.tool.analysis.phase_two_api.entity.Questionnaire;
import com.example.ai.tool.analysis.phase_two_api.exception.QuestionnaireConflictException;
import com.example.ai.tool.analysis.phase_two_api.exception.QuestionnaireNotFoundException;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionRepository;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireRepository;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireResponseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Change ID: every refusal comes before anything is written; when allowed, the row is copied under the new ID, the
 * sections are moved and the old row is deleted, in that order.
 */
class QuestionnaireChangeIdTest {

    private final QuestionnaireRepository questionnaires = mock(QuestionnaireRepository.class);
    private final QuestionnaireResponseRepository responses = mock(QuestionnaireResponseRepository.class);
    private final QuestionnaireFiles files = mock(QuestionnaireFiles.class);
    private final QuestionnaireService service =
            new QuestionnaireService(questionnaires, mock(QuestionRepository.class), responses, files);

    @BeforeEach
    void setUp() {
        Set<String> existing = Set.of("herstel, ritme en schakelen", "drang", "psqi", "YSQ");
        when(questionnaires.existsById(anyString())).thenAnswer(call -> existing.contains(call.<String>getArgument(0)));
        when(files.fileOf("psqi")).thenReturn("sleep-quality-psqi.json");
        when(questionnaires.copyWithNewId(anyString(), anyString())).thenReturn(1);
        when(questionnaires.moveSections(anyString(), anyString())).thenReturn(1);
        Questionnaire moved = new Questionnaire();
        moved.setId("herstel-ritme");
        when(questionnaires.findByIdWithDetails("herstel-ritme")).thenReturn(Optional.of(moved));
    }

    private void assertNothingWritten() {
        verify(questionnaires, never()).copyWithNewId(any(), any());
        verify(questionnaires, never()).moveSections(any(), any());
        verify(questionnaires, never()).deleteRowOnly(any());
    }

    @Test
    void theRowIsCopiedTheSectionsMovedAndTheOldRowDeletedInThatOrder() {
        assertEquals("herstel-ritme", service.changeId("herstel, ritme en schakelen", "herstel-ritme").getId());

        InOrder order = inOrder(questionnaires);
        order.verify(questionnaires).copyWithNewId("herstel, ritme en schakelen", "herstel-ritme");
        order.verify(questionnaires).moveSections("herstel, ritme en schakelen", "herstel-ritme");
        order.verify(questionnaires).deleteRowOnly("herstel, ritme en schakelen");
    }

    @Test
    void anUnknownQuestionnaireIsNotFound() {
        assertThrows(QuestionnaireNotFoundException.class, () -> service.changeId("nope", "new-id"));
        assertNothingWritten();
    }

    @Test
    void anInvalidOrUnchangedNewIdIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> service.changeId("drang", "drang en zucht"));
        assertThrows(IllegalArgumentException.class, () -> service.changeId("drang", null));
        IllegalArgumentException same = assertThrows(IllegalArgumentException.class, () -> service.changeId("drang", "drang"));
        assertTrue(same.getMessage().contains("same"));
        assertNothingWritten();
    }

    @Test
    void aQuestionnaireFromABackendFileKeepsItsId() {
        QuestionnaireConflictException e = assertThrows(QuestionnaireConflictException.class, () -> service.changeId("psqi", "psqi-nl"));

        assertEquals(QuestionnaireConflictException.Reason.FROM_FILE, e.getReason());
        assertEquals("Questionnaire psqi comes from the backend file sleep-quality-psqi.json; change its ID in that file instead",
                e.getMessage());
        assertNothingWritten();
    }

    @Test
    void aTakenNewIdIsAConflict() {
        QuestionnaireConflictException e = assertThrows(QuestionnaireConflictException.class, () -> service.changeId("drang", "YSQ"));

        assertEquals(QuestionnaireConflictException.Reason.ID_TAKEN, e.getReason());
        assertNothingWritten();
    }

    @Test
    void anAnsweredQuestionnaireKeepsItsId() {
        when(responses.countForQuestionnaire("drang")).thenReturn(Optional.of(new Counts("drang", 2L, 1L)));

        QuestionnaireConflictException e = assertThrows(QuestionnaireConflictException.class, () -> service.changeId("drang", "drang-2"));

        assertEquals(QuestionnaireConflictException.Reason.HAS_RESPONSES, e.getReason());
        assertEquals("Questionnaire drang has answers from 1 client and keeps its ID", e.getMessage());
        assertNothingWritten();
    }

    @Test
    void whenTheCopyFailsNothingElseHappens() {
        when(questionnaires.copyWithNewId("drang", "drang-2")).thenReturn(0);

        assertThrows(IllegalStateException.class, () -> service.changeId("drang", "drang-2"));

        verify(questionnaires, never()).moveSections(any(), any());
        verify(questionnaires, never()).deleteRowOnly(any());
    }
}
