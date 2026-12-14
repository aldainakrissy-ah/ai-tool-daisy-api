package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt1ExperimentResult.CallUsage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2TestTexts.TEXTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Prompt2TurnsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** Problem when field "ok" is not true. */
    private static final Function<JsonNode, Prompt2Turns.Check> OK_CHECK = answer -> new Prompt2Turns.Check(
            answer.path("ok").asBoolean() ? List.of() : List.of("ok moet true zijn"), List.of("let op"));

    private record Call(String label, String instructions, String input, String previous) {
    }

    /** An asker that gives the answers in order, with response IDs r1, r2 … and records the calls. */
    private static Prompt2Turns asker(List<Call> calls, String... answers) {
        return new Prompt2Turns((label, instructions, input, previous, schema) -> {
            calls.add(new Call(label, instructions, input, previous));
            CallUsage usage = new CallUsage();
            return new Prompt2Turns.Reply(answers[calls.size() - 1], "r" + calls.size(), usage);
        }, TEXTS);
    }

    private static Prompt2Turns.Turn turn(JsonNode backend) {
        return new Prompt2Turns.Turn("A4a_fss", "SM", "PROMPT", MAPPER.createObjectNode(), OK_CHECK, backend, null);
    }

    @Test
    void aValidAnswerIsLockedWithoutRepair() {
        List<Call> calls = new ArrayList<>();
        Prompt2Turns turns = asker(calls, "{\"ok\": true}");
        Map<String, String> files = new LinkedHashMap<>();

        Prompt2Turns.Result result = turns.run(turn(null), files);

        assertEquals(Prompt2Turns.LOCKED, result.lock());
        assertEquals(List.of(new Call("A4a_fss", "SM", "PROMPT", null)), calls);
        assertEquals(List.of("A4a_fss.sm.txt", "A4a_fss.prompt.txt", "antwoord_A4a_fss.txt", "A4a_fss_controle.txt"),
                List.copyOf(files.keySet()));
        assertEquals(TEXTS.line(CONTROL_FILE, "geen", "let op", "geen"),
                files.get("A4a_fss_controle.txt"));
        assertEquals(1, turns.usages().size());
    }

    @Test
    void aProblemAsksOneRepairInTheSameConversationWithTheSmAgain() {
        List<Call> calls = new ArrayList<>();
        Map<String, String> files = new LinkedHashMap<>();

        Prompt2Turns.Result result = asker(calls, "{\"ok\": false}", "{\"ok\": true}").run(turn(null), files);

        assertEquals(Prompt2Turns.LOCKED, result.lock());
        assertEquals(new Call("A4a_fss_repair", "SM", TEXTS.line(REPAIR, "A4a_fss", "ok moet true zijn"), "r1"), calls.get(1));
        assertEquals("{\"ok\": true}", files.get("antwoord_A4a_fss_repair.txt"));
        assertEquals(TEXTS.line(CONTROL_FILE, "geen", "let op", "ok moet true zijn"), files.get("A4a_fss_controle.txt"));
    }

    @Test
    void aFailedRepairLeavesTheTurnUnlocked() {
        Map<String, String> files = new LinkedHashMap<>();

        Prompt2Turns.Result result = asker(new ArrayList<>(), "{\"ok\": false}", "{\"ok\": false}").run(turn(null), files);

        assertEquals(Prompt2Turns.NOT_LOCKED, result.lock());
        assertEquals(List.of("ok moet true zijn"), result.problems());
        assertEquals(TEXTS.line(CONTROL_FILE, "ok moet true zijn", "let op", "ok moet true zijn"), files.get("A4a_fss_controle.txt"));
    }

    @Test
    void anAnswerThatIsNoJsonIsAProblemWithoutAnAnswer() {
        List<Call> calls = new ArrayList<>();
        Map<String, String> files = new LinkedHashMap<>();

        Prompt2Turns.Result result = asker(calls, "geen json", "nog steeds niet").run(turn(null), files);

        assertNull(result.answer());
        assertEquals(Prompt2Turns.NOT_LOCKED, result.lock());
        assertTrue(result.problems().get(0).startsWith("NO_JSON ("));
        assertTrue(result.warnings().isEmpty());
        assertTrue(calls.get(1).input().contains("NO_JSON ("));
    }

    @Test
    void aBackendAnswerIsWrittenAsJsonWithoutAModelCall() {
        List<Call> calls = new ArrayList<>();
        Map<String, String> files = new LinkedHashMap<>();
        JsonNode backend = MAPPER.createObjectNode().put("ok", true).put("x", 1.5);

        Prompt2Turns.Result result = asker(calls).run(turn(backend), files);

        assertTrue(calls.isEmpty());
        assertEquals("{\"ok\": true, \"x\": 1.5}", files.get("antwoord_A4a_fss.txt"));
        assertEquals(Prompt2Turns.LOCKED, result.lock());
    }

    @Test
    void finishWarningsComeFirstForAValidAnswer() {
        Prompt2Turns.Turn turn = new Prompt2Turns.Turn("A4b", "SM", "PROMPT", MAPPER.createObjectNode(), OK_CHECK, null,
                answer -> List.of("eerst"));

        Prompt2Turns.Result result = asker(new ArrayList<>(), "{\"ok\": true}").run(turn, new LinkedHashMap<>());

        assertEquals(List.of("eerst", "let op"), result.warnings());
    }

    @Test
    void parseJsonTakesTheObjectAsJanDoes() throws JsonProcessingException {
        assertEquals(MAPPER.createObjectNode().put("a", 1), Prompt2Turns.parseJson("```json\n{\"a\": 1}\n```"));
        assertEquals(MAPPER.createObjectNode().put("a", 1), Prompt2Turns.parseJson("Hier: {\"a\": 1} klaar"));
        assertThrows(JsonProcessingException.class, () -> Prompt2Turns.parseJson("geen object"));
        assertThrows(JsonProcessingException.class, () -> Prompt2Turns.parseJson("{\"a\": 1} {\"b\": 2}"));
        assertThrows(JsonProcessingException.class, () -> Prompt2Turns.parseJson(""));
    }

    @Test
    void theStrictSchemaClosesEveryObjectWithProperties() throws JsonProcessingException {
        JsonNode contract = MAPPER.readTree("{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"array\",\"items\":"
                + "{\"type\":\"object\",\"properties\":{\"b\":{\"type\":\"string\"}}}},\"c\":{\"type\":\"object\"}}}");

        assertEquals("{\"type\": \"object\", \"properties\": {\"a\": {\"type\": \"array\", \"items\": {\"type\": \"object\", "
                        + "\"properties\": {\"b\": {\"type\": \"string\"}}, \"additionalProperties\": false}}, "
                        + "\"c\": {\"type\": \"object\"}}, \"additionalProperties\": false}",
                Prompt2Py.dumps(Prompt2Turns.strictSchema(contract)));
    }

    @Test
    void aModuleWithoutSourceDataHasJansNotPresentForm() {
        assertEquals("{\"module_id\": \"A4a_QUEST\", \"status\": \"not_present\", \"module_lock_status\": \"locked_not_present\", "
                        + "\"A4a1_ethos\": {\"module_id\": \"A4a1_ETHOS\", \"status\": \"not_present\", \"items\": [], \"uncertainty_label\": \"\"}, "
                        + "\"A4a2_qest\": {\"module_id\": \"A4a2_QEST\", \"status\": \"not_present\", \"items\": [], \"uncertainty_label\": \"\"}, "
                        + "\"A4a3_heta\": {\"module_id\": \"A4a3_HETA\", \"status\": \"not_present\", \"items\": [], \"uncertainty_label\": \"\"}, "
                        + "\"uncertainty_label\": \"\"}",
                Prompt2Py.dumps(Prompt2Turns.notPresent("A4a")));
        assertEquals("{\"module_id\": \"A4d_LAB\", \"status\": \"not_present\", \"module_lock_status\": \"locked_not_present\", "
                + "\"sections\": {\"lab_reports\": []}}", Prompt2Py.dumps(Prompt2Turns.notPresent("A4d")));
        assertEquals("{\"module_id\": \"A5\", \"status\": \"not_present\", \"module_lock_status\": \"locked_not_present\"}",
                Prompt2Py.dumps(Prompt2Turns.notPresent("A5")));
        JsonNode hma = Prompt2Turns.notPresent("A4b");
        assertEquals(10, hma.path("sections").size());
        assertEquals("valid_no_eap", hma.path("summary_components").path("eap_validation_status").asText());
        assertEquals(8, Prompt2Turns.notPresent("A4c").path("sections").size());
    }
}
