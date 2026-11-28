package com.example.ai.tool.analysis.phase_two_api.controller;

import com.example.ai.tool.analysis.phase_two_api.exception.QuestionnaireConflictException;
import com.example.ai.tool.analysis.phase_two_api.exception.QuestionnaireNotFoundException;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireSummaryDto;
import com.example.ai.tool.analysis.phase_two_api.service.QuestionnaireLoaderService;
import com.example.ai.tool.analysis.phase_two_api.service.QuestionnaireService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * What the admin receives from create, update and delete: 201/200/204 when it works, otherwise a clear status with
 * {@code {error, message}} (and the conflicting {@code ids} on 409) instead of a 500.
 */
class QuestionnaireControllerTest {

    private final QuestionnaireService service = mock(QuestionnaireService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        QuestionnaireController controller = new QuestionnaireController(service, mock(QuestionnaireLoaderService.class));
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new QuestionnaireExceptionHandler()).build();
    }

    private static final String BODY = "{\"id\":\"relaties\",\"sections\":[{\"id\":\"section-1\",\"questions\":[]}]}";

    @Test
    void createReturns201() throws Exception {
        QuestionnaireDto created = new QuestionnaireDto();
        created.setId("relaties");
        when(service.createQuestionnaire(any())).thenReturn(created);

        mvc.perform(post("/api/v1/questionnaires/create").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("relaties"));
    }

    @Test
    void aTakenSectionIs409WithTheIds() throws Exception {
        when(service.createQuestionnaire(any())).thenThrow(
                QuestionnaireConflictException.idsTaken(List.of("section-1"), List.of("section section-1 (YSQ)")));

        mvc.perform(post("/api/v1/questionnaires/create").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").value("These IDs already belong to another questionnaire: section section-1 (YSQ)"))
                .andExpect(jsonPath("$.ids", contains("section-1")));
    }

    @Test
    void anInvalidIdIs400WithTheMessage() throws Exception {
        when(service.createQuestionnaire(any())).thenThrow(new IllegalArgumentException("Invalid questionnaire ID 'a b'"));

        mvc.perform(post("/api/v1/questionnaires/create").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid questionnaire ID 'a b'"));
    }

    @Test
    void updatingAnUnknownQuestionnaireIs404() throws Exception {
        when(service.updateQuestionnaire(eq("nope"), any())).thenThrow(new QuestionnaireNotFoundException("nope"));

        mvc.perform(put("/api/v1/questionnaires/nope").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Questionnaire not found: nope"));
    }

    @Test
    void summariesListTheCounts() throws Exception {
        when(service.getSummaries()).thenReturn(List.of(new QuestionnaireSummaryDto("YSQ", null, true, 1, 6, 90, 5, 3, false)));

        mvc.perform(get("/api/v1/questionnaires/summaries"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("YSQ"))
                .andExpect(jsonPath("$[0].questionCount").value(90))
                .andExpect(jsonPath("$[0].clientCount").value(3));
    }

    @Test
    void changeIdReturnsTheQuestionnaireUnderItsNewId() throws Exception {
        QuestionnaireDto moved = new QuestionnaireDto();
        moved.setId("herstel-ritme");
        when(service.changeId("herstel-ritme-old", "herstel-ritme")).thenReturn(moved);

        mvc.perform(post("/api/v1/questionnaires/herstel-ritme-old/change-id").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newId\":\"herstel-ritme\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("herstel-ritme"));
    }

    @Test
    void changeIdOfAFileQuestionnaireIs409() throws Exception {
        when(service.changeId("psqi", "psqi-nl")).thenThrow(QuestionnaireConflictException.fromFile("psqi", "sleep-quality-psqi.json"));

        mvc.perform(post("/api/v1/questionnaires/psqi/change-id").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newId\":\"psqi-nl\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(
                        "Questionnaire psqi comes from the backend file sleep-quality-psqi.json; change its ID in that file instead"));
    }

    @Test
    void deleteReturns204() throws Exception {
        mvc.perform(delete("/api/v1/questionnaires/melatonin")).andExpect(status().isNoContent());
        verify(service).deleteQuestionnaire("melatonin");
    }

    @Test
    void deletingAnAnsweredQuestionnaireIs409() throws Exception {
        doThrow(QuestionnaireConflictException.hasResponses("YSQ", 2, "cannot be deleted")).when(service).deleteQuestionnaire("YSQ");

        mvc.perform(delete("/api/v1/questionnaires/YSQ"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Questionnaire YSQ has answers from 2 clients and cannot be deleted"));
    }
}
