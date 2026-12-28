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

    // ---------- independent turns in parallel ----------

    /** An asker that answers by label after a random short wait; t3 first needs a repair; a label in "fail" throws. */
    private static Prompt2Turns byLabel(int concurrency, List<String> fail) {
        java.util.Random random = new java.util.Random();
        return new Prompt2Turns((label, instructions, input, previous, schema) -> {
            try {
                Thread.sleep(random.nextInt(30));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (fail.contains(label)) {
                throw new Prompt1TurnRunService.TurnFailedException(label, "API error");
            }
            CallUsage usage = new CallUsage();
            usage.setCall(label);
            String text = label.equals("t3") ? "{\"ok\": false}" : "{\"ok\": true, \"label\": \"" + label + "\"}";
            return new Prompt2Turns.Reply(text, "id-" + label, usage);
        }, TEXTS, concurrency);
    }

    private static List<Prompt2Turns.Turn> eightTurns() {
        List<Prompt2Turns.Turn> list = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            list.add(new Prompt2Turns.Turn("t" + i, "SM", "PROMPT " + i, MAPPER.createObjectNode(), OK_CHECK, null, null));
        }
        return list;
    }

    @Test
    void turnsInParallelGiveTheSameOutcomesFilesAndCallOrderAsOneAfterTheOther() {
        Prompt2Turns sequential = byLabel(1, List.of());
        List<Prompt2Turns.Outcome> expected = sequential.runAll(eightTurns());

        for (int round = 0; round < 5; round++) {
            Prompt2Turns parallel = byLabel(6, List.of());
            List<Prompt2Turns.Outcome> outcomes = parallel.runAll(eightTurns());

            assertEquals(expected.size(), outcomes.size());
            for (int i = 0; i < expected.size(); i++) {
                assertEquals(expected.get(i).result(), outcomes.get(i).result());
                assertEquals(List.copyOf(expected.get(i).files().entrySet()), List.copyOf(outcomes.get(i).files().entrySet()));
            }
            assertEquals(sequential.usages().stream().map(u -> u.getCall()).toList(),
                    parallel.usages().stream().map(u -> u.getCall()).toList());
        }
        // t3's repair comes right after t3, as in a sequential run
        assertEquals(List.of("t0", "t1", "t2", "t3", "t3_repair", "t4", "t5", "t6", "t7"),
                sequential.usages().stream().map(u -> u.getCall()).toList());
        assertEquals(Prompt2Turns.LOCKED, expected.get(3).result().lock());
        assertTrue(expected.get(3).files().containsKey("antwoord_t3_repair.txt"));
    }

    @Test
    void aFailingTurnFailsLikeTheFirstFailureInOrderAndKeepsThePaidCalls() {
        Prompt2Turns parallel = byLabel(4, List.of("t5", "t2"));

        RuntimeException e = assertThrows(RuntimeException.class, () -> parallel.runAll(eightTurns()));

        assertEquals("Turn t2: API error", e.getMessage());
        // every other turn ran to its end; its calls were paid and are kept (t3 with its repair)
        assertEquals(List.of("t0", "t1", "t3", "t3_repair", "t4", "t6", "t7"),
                parallel.usages().stream().map(u -> u.getCall()).toList());

        Prompt2Turns sequential = byLabel(1, List.of("t5", "t2"));
        RuntimeException first = assertThrows(RuntimeException.class, () -> sequential.runAll(eightTurns()));
        assertEquals(e.getMessage(), first.getMessage());
        assertEquals(List.of("t0", "t1"), sequential.usages().stream().map(u -> u.getCall()).toList());
    }

    @Test
    void joinAddsTheChildrenInListOrder() {
        Prompt2Turns parent = byLabel(3, List.of());
        Prompt2Turns a = parent.fork();
        Prompt2Turns b = parent.fork();
        b.missing("07:b");
        b.runAll(List.of(eightTurns().get(1)));
        a.missing("05:a");
        a.runAll(List.of(eightTurns().get(0)));

        parent.join(List.of(a, b));

        assertEquals(List.of("t0", "t1"), parent.usages().stream().map(u -> u.getCall()).toList());
        assertEquals(List.of("05:a", "07:b"), parent.missingKeys());
    }

    @Test
    void theMissingKeysNoteNamesEachKeyOnce() {
        assertNull(Prompt1TurnRunService.missingKeysNote(List.of()));
        assertEquals("retrieval: 2 key(s) not found: 23:1.1, 07:fss",
                Prompt1TurnRunService.missingKeysNote(List.of("23:1.1", "07:fss", "23:1.1")));
    }
}
