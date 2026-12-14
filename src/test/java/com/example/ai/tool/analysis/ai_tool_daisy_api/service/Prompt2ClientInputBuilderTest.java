package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1IntakeBuilder.PortalClient;
import com.example.ai.tool.analysis.phase_three_api.service.ClientDataDumpService;
import com.example.ai.tool.analysis.phase_three_api.service.ClientDataDumpService.Analyses;
import com.example.ai.tool.analysis.phase_two_api.entity.QuestionnaireResponse.ResponseStatus;
import com.example.ai.tool.analysis.phase_two_api.pojo.LocalizedTextDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionResponseDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireResponseDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.SectionDto;
import com.example.ai.tool.analysis.phase_two_api.service.QuestionnaireResponseService;
import com.example.ai.tool.analysis.phase_two_api.service.QuestionnaireService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Gathering a client's Prompt 2 sources: which questionnaires count (doc 07 and HETA modules, newest response with
 * answers), the portal analyses, the modules left "not present" (a client without lab data, a client without
 * anything), and the order of the checks.
 */
class Prompt2ClientInputBuilderTest {

    private static final String DOC07 = "| Vragenlijst | QEST-JSON | Doel |\n| FSS | fss | vermoeidheid |\n"
            + "| PHQ-9 | phq9 | stemming |\n";
    private static final Map<String, Object> PORTAL_ROW = Map.of("id", 1L, "schema_name", "pro_1");

    private Prompt2ReleaseService releaseService;
    private Prompt1IntakeBuilder intakeBuilder;
    private QuestionnaireResponseService responseService;
    private QuestionnaireService questionnaireService;
    private ClientDataDumpService dumpService;
    private Prompt2ClientInputBuilder builder;
    private final List<QuestionnaireResponseDto> responses = new ArrayList<>();

    @BeforeEach
    void setUp() {
        releaseService = mock(Prompt2ReleaseService.class);
        intakeBuilder = mock(Prompt1IntakeBuilder.class);
        responseService = mock(QuestionnaireResponseService.class);
        questionnaireService = mock(QuestionnaireService.class);
        dumpService = mock(ClientDataDumpService.class);
        builder = new Prompt2ClientInputBuilder(releaseService, intakeBuilder, responseService, questionnaireService,
                dumpService, new ObjectMapper());
        when(releaseService.current()).thenReturn(new Prompt2Release("r1", "P2-test", "sm.md", Map.of(), Map.of(),
                null, null, null, Map.of("07", DOC07), Map.of("07", "9"), Prompt2TestTexts.TEXTS));
        when(intakeBuilder.portalClient("c@example.org", null)).thenReturn(new PortalClient(PORTAL_ROW, "Test Client"));
        when(responseService.getUserResponses("c-1")).thenReturn(responses);
        for (String id : List.of("fss", "phq-9", "myhealth-intake", "HETA-10-GLUC", "HETA-6-CRH")) {
            when(questionnaireService.getQuestionnaireById(id)).thenReturn(Optional.of(questionnaire(id)));
        }
        when(dumpService.findAnalyses(PORTAL_ROW)).thenReturn(new Analyses(null, null, null, null, List.of()));
    }

    @Test
    void aClientWithoutLabDataHasOnlyItsQuestionnaires() {
        responses.add(response(1L, "fss", LocalDateTime.of(2026, 11, 1, 9, 0), "7"));
        responses.add(response(2L, "phq-9", LocalDateTime.of(2026, 11, 1, 9, 0), "2"));
        responses.add(response(3L, "myhealth-intake", LocalDateTime.of(2026, 11, 1, 9, 0), "x"));
        responses.add(response(4L, "HETA-10-GLUC", LocalDateTime.of(2026, 11, 2, 9, 0), "Ja"));
        responses.add(response(5L, "HETA-6-CRH", LocalDateTime.of(2026, 11, 3, 9, 0), "Nee"));

        Prompt2ClientInput input = builder.build("c-1", "c@example.org", null);

        assertEquals("Test Client", input.clientName());
        assertEquals(List.of("fss:A4a2", "phq9:A4a2", "heta-modules:A4a3"),
                input.files().stream().map(f -> f.clientFileId() + ":" + f.module()).toList(), "the intake is not a Prompt 2 source");
        assertEquals(List.of("A4b", "A4c", "A4d"), input.notPresent());
        assertEquals("Test Client", input.files().get(0).document().get("client_name").asText());
        assertEquals(List.of("HETA-6-CRH", "HETA-10-GLUC"), sections(input.files().get(2)), "HETA modules in HETA order");
    }

    @Test
    void aClientWithNothingHasNoSourceAtAll() {
        Prompt2ClientInput input = builder.build("c-1", "c@example.org", null);
        assertTrue(input.files().isEmpty());
        assertEquals(Prompt2ClientInput.MODULES, input.notPresent());
    }

    @Test
    void theNewestResponseWithAnswersCounts() {
        responses.add(response(1L, "fss", LocalDateTime.of(2026, 10, 1, 9, 0), "3"));
        responses.add(response(2L, "fss", LocalDateTime.of(2026, 11, 1, 9, 0), "6"));
        QuestionnaireResponseDto newerButEmpty = response(3L, "fss", LocalDateTime.of(2026, 12, 1, 9, 0), "1");
        newerButEmpty.setQuestionResponses(List.of());
        responses.add(newerButEmpty);

        Prompt2ClientInput input = builder.build("c-1", "c@example.org", null);
        assertEquals("6", input.files().get(0).document().at("/structured_data/sections/0/questions/0/answer").asText());
    }

    @Test
    void theAnalysesBecomeTheirModules() {
        when(dumpService.findAnalyses(PORTAL_ROW)).thenReturn(new Analyses(
                "{\"date_of_analysis\": \"2026-10-01\", \"calcium\": 45, \"copper\": 1.230}",
                "{\"date_of_analysis\": \"2026-09-15\", \"glucose\": 5.600}",
                "{\"date_of_analysis\": \"2026-08-01\", \"iodide_24h_excretion\": 23.150}",
                "{\"date_of_analysis\": \"2026-11-01\", \"report_number\": \"H-1\"}", List.of("attachment")));

        Prompt2ClientInput input = builder.build("c-1", "c@example.org", null);

        assertEquals(List.of("HMA:A4b", "HRV:A4c", "LAB_IR_combi:A4d", "LAB_jodium:A4d"),
                input.files().stream().map(f -> f.clientFileId() + ":" + f.module()).toList());
        assertEquals(List.of("A4a"), input.notPresent());
        assertEquals("1.23", input.files().get(0).document().at("/structured_data/elements/5/value").toString(),
                "numbers stay exact");
        assertEquals(2, input.files("A4d").size());
    }

    @Test
    void withoutAnActiveReleaseNothingIsLookedUp() {
        when(releaseService.current()).thenThrow(new Prompt2NotReadyException("No active Prompt 2 release.", null));
        assertThrows(Prompt2NotReadyException.class, () -> builder.build("c-1", "c@example.org", null));
        verifyNoInteractions(intakeBuilder, responseService, dumpService);
    }

    @Test
    void aRefusedPortalClientStopsBeforeTheAnalyses() {
        when(intakeBuilder.portalClient(anyString(), any()))
                .thenThrow(new Prompt1ClientDataException(HttpStatus.NOT_FOUND, "No portal client has this email."));
        assertThrows(Prompt1ClientDataException.class, () -> builder.build("c-1", "x@example.org", null));
        verifyNoInteractions(dumpService, responseService);
    }

    private static QuestionnaireDto questionnaire(String id) {
        QuestionDto question = new QuestionDto();
        question.setId(id + "-q1");
        question.setType("text");
        question.setText(new LocalizedTextDto(null, "Vraag?"));
        SectionDto section = new SectionDto();
        section.setId(id);
        section.setQuestions(List.of(question));
        QuestionnaireDto q = new QuestionnaireDto();
        q.setId(id);
        q.setTitle(new LocalizedTextDto(null, id.startsWith("HETA") ? id.split("-")[2] : id));
        q.setSections(List.of(section));
        return q;
    }

    private static QuestionnaireResponseDto response(Long id, String questionnaireId, LocalDateTime started, String answer) {
        QuestionResponseDto saved = new QuestionResponseDto();
        saved.setQuestionId(questionnaireId + "-q1");
        saved.setAnswerText(answer);
        QuestionnaireResponseDto r = new QuestionnaireResponseDto();
        r.setId(id);
        r.setQuestionnaireId(questionnaireId);
        r.setStatus(ResponseStatus.IN_PROGRESS);
        r.setStartedAt(started);
        r.setQuestionResponses(List.of(saved));
        return r;
    }

    private static List<String> sections(Prompt2ClientInput.ClientFile file) {
        List<String> ids = new ArrayList<>();
        file.document().at("/structured_data/sections").forEach(s -> ids.add(s.get("id").asText()));
        return ids;
    }
}
