package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt1ExperimentResult.CallUsage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;

/**
 * One Prompt 2 model turn as Jan's {@code p2_run_modules.run_turn} (v0.14) runs it: the SM part as instructions, the
 * prompt as input, the answer contract enforced as a strict structured output, the backend checks, and at most one
 * repair request in the same conversation. The turn files are written as Jan names them, into {@code files}:
 * {@code <label>.sm.txt}, {@code <label>.prompt.txt}, {@code antwoord_<label>.txt}, {@code antwoord_<label>_repair.txt}
 * and {@code <label>_controle.txt}.
 *
 * <p>One deviation: a repair request sends the SM part again. The Responses API does not carry instructions over from
 * the previous response, and Jan's runner sends none; Prompt 1 does the same (cached input keeps it cheap).
 */
final class Prompt2Turns {

    static final String LOCKED = "locked_valid";
    static final String NOT_LOCKED = "invalid_not_locked";

    private static final ObjectMapper JSON = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Pattern FENCES = Pattern.compile("^```(?:json)?\\s*|\\s*```$", Pattern.UNICODE_CHARACTER_CLASS);
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    /** The model calls, so a replay can answer from Jan's recorded answers. */
    interface Asker {
        /**
         * @param label    the turn label ({@code A4a_fss}; {@code A4a_fss_repair} for the repair)
         * @param previous the response ID the repair continues; null for a first answer
         */
        Reply ask(String label, String instructions, String input, String previous, JsonNode schema);
    }

    /** A model answer: its text, its response ID and its usage (both null when replayed). */
    record Reply(String text, String responseId, CallUsage usage) {
    }

    /** Problems (one repair is asked for) and warnings (only noted). */
    record Check(List<String> problems, List<String> warnings) {
    }

    /**
     * One turn.
     *
     * @param backendAnswer the answer the backend calculates by a fixed rule (IPAQ-SF); then the model is not asked
     * @param finish        extra warnings of a valid answer (Jan's {@code finish}); may be null
     */
    record Turn(String label, String sm, String prompt, JsonNode schema, Function<JsonNode, Check> check,
                JsonNode backendAnswer, Function<JsonNode, List<String>> finish) {
    }

    /** A module run: the module output, its lock and the run files (turn files, control files, the module JSON). */
    record ModuleRun(ObjectNode output, String lock, Map<String, String> files) {
    }

    /** The checked answer (null when it was no JSON), the final problems and warnings, and the lock. */
    record Result(JsonNode answer, List<String> problems, List<String> warnings, String lock) {
    }

    /** A turn run by {@link #runAll}: its checked answer and its own turn files, in the order they were written. */
    record Outcome(Result result, Map<String, String> files) {
    }

    private final Asker asker;
    private final Prompt2Texts wording;
    /** At most this many turns of one {@link #runAll} at once; 1 runs them one after the other. */
    private final int concurrency;
    private final List<CallUsage> usages = new ArrayList<>();
    /** Reference keys a module looked up and did not find (key IDs only), in the order they were looked up. */
    private final List<String> missingKeys = new ArrayList<>();

    Prompt2Turns(Asker asker, Prompt2Texts wording) {
        this(asker, wording, 1);
    }

    Prompt2Turns(Asker asker, Prompt2Texts wording, int concurrency) {
        this.asker = asker;
        this.wording = wording;
        this.concurrency = Math.max(1, concurrency);
    }

    /** The usage of every model call so far. */
    List<CallUsage> usages() {
        return usages;
    }

    /** The reference keys not found so far. */
    List<String> missingKeys() {
        return missingKeys;
    }

    /** Notes a reference key that was looked up and not found (its ID, never its content). */
    void missing(String key) {
        missingKeys.add(key);
    }

    /** A child for work on another thread: the same asker, wording and concurrency, its own usages and missing keys. */
    Prompt2Turns fork() {
        return new Prompt2Turns(asker, wording, concurrency);
    }

    /** Adds the children's usages and missing keys, in the order of the list (the order a sequential run has). */
    void join(List<Prompt2Turns> children) {
        children.forEach(child -> {
            usages.addAll(child.usages);
            missingKeys.addAll(child.missingKeys);
        });
    }

    /**
     * Runs independent turns (none reads another's answer; a repair continues only its own turn), at most
     * {@code concurrency} at once. The outcomes, their files and the call usages come back in the order of
     * {@code list}, exactly as when the turns run one after the other. With concurrency 1 they do: the first failing
     * turn stops the rest. Otherwise every turn runs to its end, the usages of all of them are kept (they were paid),
     * and the failure of the first failing turn in list order is thrown.
     */
    List<Outcome> runAll(List<Turn> list) {
        List<Outcome> outcomes = new ArrayList<>();
        if (concurrency <= 1 || list.size() <= 1) {
            for (Turn turn : list) {
                Map<String, String> files = new java.util.LinkedHashMap<>();
                outcomes.add(new Outcome(run(turn, files), files));
            }
            return outcomes;
        }
        List<Prompt2Turns> children = new ArrayList<>();
        List<Callable<Outcome>> tasks = new ArrayList<>();
        for (Turn turn : list) {
            Prompt2Turns child = fork();
            children.add(child);
            tasks.add(() -> {
                Map<String, String> files = new java.util.LinkedHashMap<>();
                return new Outcome(child.run(turn, files), files);
            });
        }
        try {
            return inOrder(tasks, concurrency, "prompt2-turn", list.get(0).label());
        } finally {
            join(children);
        }
    }

    /**
     * Runs tasks at most {@code concurrency} at once and gives their results in the order of {@code tasks}. Every task
     * runs to its end; then the failure of the first failing task in list order is thrown (a checked one wrapped).
     *
     * @param label the turn or module named when the waiting thread is interrupted
     */
    static <T> List<T> inOrder(List<Callable<T>> tasks, int concurrency, String threadName, String label) {
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, Math.min(concurrency, tasks.size())), task -> {
            Thread thread = new Thread(task, threadName);
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<Future<T>> futures = new ArrayList<>();
            tasks.forEach(task -> futures.add(pool.submit(task)));
            List<T> results = new ArrayList<>();
            RuntimeException failure = null;
            for (Future<T> future : futures) {
                try {
                    results.add(future.get());
                } catch (ExecutionException e) {
                    if (failure == null) {
                        failure = e.getCause() instanceof RuntimeException runtime ? runtime
                                : new IllegalStateException(e.getCause().getMessage(), e.getCause());
                    }
                }
            }
            if (failure != null) {
                throw failure;
            }
            return results;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Prompt1TurnRunService.TurnFailedException(label, "interrupted");
        } finally {
            pool.shutdownNow();
        }
    }

    /** Runs one turn and writes its files into {@code files}. */
    Result run(Turn turn, Map<String, String> files) {
        String label = turn.label();
        files.put(label + ".sm.txt", turn.sm());
        files.put(label + ".prompt.txt", turn.prompt());
        Reply reply;
        if (turn.backendAnswer() != null) {
            reply = new Reply(Prompt2Py.dumps(turn.backendAnswer()), null, null);
        } else {
            reply = ask(label, turn.sm(), turn.prompt(), null, turn.schema());
        }
        files.put("antwoord_" + label + ".txt", reply.text());
        Evaluation evaluation = evaluate(reply.text(), turn);
        List<String> firstProblems = List.copyOf(evaluation.problems());
        if (!evaluation.problems().isEmpty()) {
            String fix = wording.line(REPAIR, label, String.join("\n- ", evaluation.problems()));
            reply = ask(label + "_repair", turn.sm(), fix, reply.responseId(), turn.schema());
            files.put("antwoord_" + label + "_repair.txt", reply.text());
            evaluation = evaluate(reply.text(), turn);
        }
        List<String> warnings = new ArrayList<>(evaluation.warnings());
        if (Prompt2Py.truthy(evaluation.answer()) && evaluation.problems().isEmpty() && turn.finish() != null) {
            warnings.addAll(0, turn.finish().apply(evaluation.answer()));
        }
        files.put(label + "_controle.txt", wording.line(CONTROL_FILE, orGeen(evaluation.problems()), orGeen(warnings), orGeen(firstProblems)));
        return new Result(evaluation.answer(), evaluation.problems(), warnings,
                evaluation.problems().isEmpty() ? LOCKED : NOT_LOCKED);
    }

    private Reply ask(String label, String sm, String input, String previous, JsonNode schema) {
        Reply reply = asker.ask(label, sm, input, previous, schema);
        if (reply.usage() != null) {
            usages.add(reply.usage());
        }
        return reply;
    }

    private record Evaluation(JsonNode answer, List<String> problems, List<String> warnings) {
    }

    private Evaluation evaluate(String text, Turn turn) {
        JsonNode answer;
        try {
            answer = parseJson(text);
        } catch (JsonProcessingException e) {
            return new Evaluation(null, List.of(wording.line(NO_JSON, e.getOriginalMessage())), List.of());
        }
        Check check = turn.check().apply(answer);
        return new Evaluation(answer, check.problems(), check.warnings());
    }

    private static String orGeen(List<String> lines) {
        return lines.isEmpty() ? "geen" : String.join("\n", lines);
    }

    /** Jan's {@code parse_json}: without code fences, from the first { to the last }. */
    static JsonNode parseJson(String text) throws JsonProcessingException {
        String t = FENCES.matcher(Prompt2Text.pyStrip(text)).replaceAll("");
        int start = t.indexOf('{');
        int end = t.lastIndexOf('}') + 1;
        // Python slicing: a start of -1 counts from the end; a start past the end gives ""
        int from = start < 0 ? Math.max(t.length() - 1, 0) : start;
        String json = from < end ? t.substring(from, end) : "";
        JsonNode answer = JSON.readTree(json);
        if (answer == null || answer.isMissingNode()) {
            throw new JsonProcessingException("Expecting value: line 1 column 1 (char 0)") {
            };
        }
        return answer;
    }

    /** Answer contract → strict structured-output schema: every object with properties is closed. */
    static JsonNode strictSchema(JsonNode schema) {
        if (schema.isObject()) {
            ObjectNode out = NODES.objectNode();
            schema.properties().forEach(entry -> out.set(entry.getKey(), strictSchema(entry.getValue())));
            if ("object".equals(out.path("type").textValue()) && out.has("properties")) {
                out.put("additionalProperties", false);
            }
            return out;
        }
        if (schema.isArray()) {
            ArrayNode out = NODES.arrayNode();
            schema.forEach(item -> out.add(strictSchema(item)));
            return out;
        }
        return schema;
    }

    /** Jan's {@code p2_client.not_present} (v0.4): a module without source data, in the schema form. */
    static ObjectNode notPresent(String module) {
        ObjectNode out = NODES.objectNode();
        switch (module) {
            case "A4a" -> {
                out.put("module_id", Prompt2A4a.MODULE_ID);
                notPresentStatus(out);
                for (String[] sub : Prompt2A4a.SUBMODULES) {
                    ObjectNode block = out.putObject(sub[0]);
                    block.put("module_id", sub[1]);
                    block.put("status", "not_present");
                    block.putArray("items");
                    block.put("uncertainty_label", "");
                }
                out.put("uncertainty_label", "");
            }
            case "A4b" -> {
                out.put("module_id", "A4b_HMA");
                notPresentStatus(out);
                emptyTexts(out.putObject("sections"), "epistemic_positioning", "lab_report_context", "overall_pattern",
                        "eap_profile_narrative", "eap_index_client_explanation", "pattern_minerals_ratios",
                        "hma_adaptation_context", "followup_exploration", "summary", "closing");
                ObjectNode summary = out.putObject("summary_components");
                emptyTexts(summary, "eap_profile", "eap_index");
                summary.put("intensity", 0);
                emptyTexts(summary, "direction", "buffer");
                summary.putArray("pattern_markers");
                summary.putArray("eap_decision_basis");
                summary.put("eap_validation_status", "valid_no_eap");
                summary.putArray("eap_validation_errors");
                summary.put("followup_flag", "");
                out.put("uncertainty_label", "");
            }
            case "A4c" -> {
                out.put("module_id", "A4c_HRV");
                notPresentStatus(out);
                emptyTexts(out.putObject("sections"), "epistemic_positioning", "measurement_context", "global_load_recovery",
                        "night_recovery_sleep_rhythm", "activity_day_distribution", "rap_profile", "rap_index", "summary");
                out.put("uncertainty_label", "");
            }
            case "A4d" -> {
                out.put("module_id", "A4d_LAB");
                notPresentStatus(out);
                out.putObject("sections").putArray("lab_reports");
            }
            default -> {
                out.put("module_id", module);
                notPresentStatus(out);
            }
        }
        return out;
    }

    private static void notPresentStatus(ObjectNode out) {
        out.put("status", "not_present");
        out.put("module_lock_status", "locked_not_present");
    }

    private static void emptyTexts(ObjectNode out, String... keys) {
        for (String key : keys) {
            out.put(key, "");
        }
    }
}
