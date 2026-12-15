package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt1ExperimentResult.CallUsage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2TestTexts.TEXTS;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.A4E_NO_MODULES;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.A5_CORE_NOT_VALID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class Prompt2ModuleServiceTest {

    private static final Prompt2Release RELEASE = Prompt2TestFiles.release();

    @Test
    void aTurnAsksTheModelWithJansCacheKeyAndTheStrictSchema() {
        Prompt1OpenAiCaller caller = mock(Prompt1OpenAiCaller.class);
        Prompt2ModuleService service = new Prompt2ModuleService(caller);
        ReflectionTestUtils.setField(service, "model", "gpt-6.1-terra");
        ReflectionTestUtils.setField(service, "effort", "medium");
        ReflectionTestUtils.setField(service, "maxOutputTokens", 32000L);
        JsonNode schema = new ObjectMapper().createObjectNode().put("type", "object");
        CallUsage usage = new CallUsage();
        when(caller.askStructured("A4a_fss_repair", "SM", "fix", "r1", "gpt-6.1-terra", "medium", "daisy-p2-A4a", schema, 32000L))
                .thenReturn(new Prompt1TurnRunService.Answer("{}", "r2", usage));

        Prompt2Turns.Reply reply = service.liveAsker().ask("A4a_fss_repair", "SM", "fix", "r1", schema);

        assertEquals(new Prompt2Turns.Reply("{}", "r2", usage), reply);
        verify(caller).askStructured("A4a_fss_repair", "SM", "fix", "r1", "gpt-6.1-terra", "medium", "daisy-p2-A4a", schema, 32000L);
    }

    @Test
    void aClientWithoutQuestionnairesGivesANotPresentModuleWithoutAModelCall() {
        Prompt1OpenAiCaller caller = mock(Prompt1OpenAiCaller.class);
        Prompt2ModuleService service = new Prompt2ModuleService(caller);

        Prompt2Turns.ModuleRun run = service.a4a(Prompt2ClientInput.of("Test", List.of()), null, service.turns(RELEASE));

        assertEquals("locked_not_present", run.lock());
        verifyNoInteractions(caller);
    }

    @Test
    void aClientWithoutAnHmaGivesANotPresentA4bWithoutAModelCall() {
        Prompt1OpenAiCaller caller = mock(Prompt1OpenAiCaller.class);
        Prompt2ModuleService service = new Prompt2ModuleService(caller);

        Prompt2Turns.ModuleRun run = service.a4b(Prompt2ClientInput.of("Test", List.of()), null, service.turns(RELEASE));

        assertEquals("A4b_HMA", run.output().get("module_id").asText());
        assertEquals("locked_not_present", run.lock());
        verifyNoInteractions(caller);
    }

    @Test
    void a4eStopsWithoutAnyModuleOutcomeAsJansRunnerDoes() {
        Prompt1OpenAiCaller caller = mock(Prompt1OpenAiCaller.class);
        Prompt2ModuleService service = new Prompt2ModuleService(caller);

        IllegalStateException stop = assertThrows(IllegalStateException.class, () -> service.a4e(Map.of(), "CASE", RELEASE, service.turns(RELEASE)));

        assertEquals(TEXTS.line(A4E_NO_MODULES), stop.getMessage());
        verifyNoInteractions(caller);
    }

    @Test
    void a5StopsBeforeAnyModelCallWhenTheCoreRunIsNotValid() {
        Prompt1OpenAiCaller caller = mock(Prompt1OpenAiCaller.class);
        Prompt2ModuleService service = new Prompt2ModuleService(caller);
        Prompt2A5.Core core = new Prompt2A5.Core("p2_run01", JsonNodeFactory.instance.objectNode(),
                JsonNodeFactory.instance.objectNode().put("run_status", "invalid"), "p2_modules_run01");

        IllegalStateException stop = assertThrows(IllegalStateException.class, () -> service.a5(Map.of(), null, core, null, null, false, RELEASE, service.turns(RELEASE)));

        assertEquals(TEXTS.line(A5_CORE_NOT_VALID, "p2_run01", "invalid"), stop.getMessage());
        verifyNoInteractions(caller);
    }

    @Test
    void aClientWithoutLabReportsGivesANotPresentA4dWithoutAModelCall() {
        Prompt1OpenAiCaller caller = mock(Prompt1OpenAiCaller.class);
        Prompt2ModuleService service = new Prompt2ModuleService(caller);

        Prompt2Turns.ModuleRun run = service.a4d(Prompt2ClientInput.of("Test", List.of()), null, service.turns(RELEASE));

        assertEquals("A4d_LAB", run.output().get("module_id").asText());
        assertEquals("locked_not_present", run.lock());
        verifyNoInteractions(caller);
    }
}
