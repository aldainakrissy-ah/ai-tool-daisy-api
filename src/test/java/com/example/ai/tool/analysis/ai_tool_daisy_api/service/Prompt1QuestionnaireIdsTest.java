package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** The IDs Prompt 1 can recommend: B1, the active release's B2 order plus YSQ, and the HETA questionnaires. */
class Prompt1QuestionnaireIdsTest {

    private final Prompt1ReleaseService releaseService = mock(Prompt1ReleaseService.class);
    private final QuestionnaireRepository questionnaires = mock(QuestionnaireRepository.class);
    private final Prompt1QuestionnaireIds ids = new Prompt1QuestionnaireIds(releaseService, questionnaires);

    @BeforeEach
    void setUp() {
        when(questionnaires.findHetaIds()).thenReturn(List.of("HETA-14-MEL", "HETA-5-COR"));
    }

    private static List<String> idsOf(Prompt1QuestionnaireIds.Result result, String group) {
        return result.ids().stream().filter(item -> item.group().equals(group)).map(Prompt1QuestionnaireIds.Item::id).toList();
    }

    @Test
    void theActiveReleaseGivesB1B2AndB3() {
        Prompt1Release release = mock(Prompt1Release.class);
        Prompt1TurnConfig config = mock(Prompt1TurnConfig.class);
        when(release.name()).thenReturn("P1-v0.139");
        when(release.config()).thenReturn(config);
        when(config.b2Order()).thenReturn(List.of("psqi", "pss-10", "phq9"));
        when(releaseService.current()).thenReturn(release);

        Prompt1QuestionnaireIds.Result result = ids.current();

        assertEquals("P1-v0.139", result.release());
        assertEquals(List.of("ethos-scan-child", "ethos-scan-hybride", "ethos-scan-adult"), idsOf(result, "B1"));
        assertEquals(List.of("psqi", "pss-10", "phq9", "ysq"), idsOf(result, "B2"), "as the release has them, ysq last");
        assertEquals(List.of("HETA-14-MEL", "HETA-5-COR"), idsOf(result, "B3"));
    }

    @Test
    void withoutAReleaseB1AndTheHetaQuestionnairesAreStillGiven() {
        when(releaseService.current()).thenThrow(new IllegalStateException("No active Prompt 1 release"));

        Prompt1QuestionnaireIds.Result result = ids.current();

        assertNull(result.release());
        assertEquals(3, idsOf(result, "B1").size());
        assertEquals(List.of(), idsOf(result, "B2"));
        assertEquals(List.of("HETA-14-MEL", "HETA-5-COR"), idsOf(result, "B3"));
    }

    /** The B1 and YSQ IDs are written in Jan's turn code too (which we don't change): keep the two in step. */
    @Test
    void theTurnCodeStillOutputsTheseB1AndYsqIds() throws Exception {
        String turnCode = Files.readString(Path.of(
                "src/main/java/com/example/ai/tool/analysis/ai_tool_daisy_api/service/Prompt1TurnOutput.java"));
        for (String id : Prompt1QuestionnaireIds.B1) {
            assertTrue(turnCode.contains("\"" + id + "\""), id + " is no longer in Prompt1TurnOutput");
        }
        assertTrue(turnCode.contains("\"" + Prompt1QuestionnaireIds.YSQ + "\""));
    }
}
