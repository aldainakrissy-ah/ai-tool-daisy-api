package com.example.ai.tool.analysis.phase_two_api.service;

import com.example.ai.tool.analysis.phase_two_api.entity.LocalizedText;
import com.example.ai.tool.analysis.phase_two_api.entity.Questionnaire;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireSummaryDto;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionRepository;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireRepository;
import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireResponseRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** The admin list: each questionnaire with its counts, zero when it has no sections or no answers. */
class QuestionnaireSummariesTest {

    private record Structure(String getId, Long getSections, Long getQuestions) implements QuestionnaireRepository.StructureCounts {
    }

    private static Questionnaire questionnaire(String id, String nl) {
        Questionnaire questionnaire = new Questionnaire();
        questionnaire.setId(id);
        LocalizedText title = new LocalizedText();
        title.setEn(nl);
        title.setNl(nl);
        questionnaire.setTitle(title);
        return questionnaire;
    }

    @Test
    void eachQuestionnaireGetsItsCountsAndNoSectionsAreLoaded() {
        QuestionnaireRepository questionnaires = mock(QuestionnaireRepository.class);
        QuestionnaireResponseRepository responses = mock(QuestionnaireResponseRepository.class);
        QuestionnaireFiles files = mock(QuestionnaireFiles.class);
        when(files.isFromFile("melatonin")).thenReturn(true);  // only to see the flag pass through
        Questionnaire ysq = spy(questionnaire("YSQ", "Young Schema Vragenlijst"));
        Questionnaire melatonin = spy(questionnaire("melatonin", "Melatonine"));
        Questionnaire newOne = spy(questionnaire("drang", "Drang"));
        when(questionnaires.findAll()).thenReturn(List.of(ysq, melatonin, newOne));
        when(questionnaires.countSectionsAndQuestions()).thenReturn(List.of(
                new Structure("YSQ", 6L, 90L), new Structure("melatonin", 1L, 0L)));
        when(responses.countPerQuestionnaire()).thenReturn(List.of(new Counts("YSQ", 5L, 3L)));

        List<QuestionnaireSummaryDto> summaries =
                new QuestionnaireService(questionnaires, mock(QuestionRepository.class), responses, files).getSummaries();

        assertEquals(List.of(
                new QuestionnaireSummaryDto("YSQ", summaries.get(0).getTitle(), true, 1, 6, 90, 5, 3, false),
                new QuestionnaireSummaryDto("melatonin", summaries.get(1).getTitle(), true, 1, 1, 0, 0, 0, true),
                new QuestionnaireSummaryDto("drang", summaries.get(2).getTitle(), true, 1, 0, 0, 0, 0, false)), summaries);
        assertEquals("Melatonine", summaries.get(1).getTitle().getNl());
        verify(ysq, never()).getSections();
        verify(melatonin, never()).getSections();
        verify(newOne, never()).getSections();
    }
}
