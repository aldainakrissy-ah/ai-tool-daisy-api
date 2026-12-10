package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.phase_two_api.entity.QuestionnaireResponse;
import com.example.ai.tool.analysis.phase_two_api.pojo.OptionDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionColumnDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionResponseDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireResponseDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.SectionDto;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The client's saved questionnaires as Jan's Prompt 2 questionnaire files (module A4a, p2 v0.47): one
 * {@code questionnaire_result} per doc 07 questionnaire and one {@code heta_module_questionnaire_result} with a
 * section per HETA module. Jan's steps read the title, completion date, instruction, and per section its id and title
 * and per question {@code id | question | answer}; an unanswered question stays in with answer null
 * ({@code not_answered}). The rules:
 * <ul>
 *   <li>question IDs: SSQ-6 gets Jan's 1a–6b by position ({@link #FIXED_IDS}); otherwise the numbers the question
 *       texts start with ("5.10", "3.") when every question has a different one, else by position ("3" in a
 *       one-section questionnaire, "2.4" = section 2, question 4); IPAQ-SF thus gets Jan's 1.1–4.1, which his backend
 *       scoring reads;</li>
 *   <li>answers as the intake reads them ({@link IntakeAnswers}: Dutch option labels, lists joined); a scale question
 *       without options whose description counts from 0 ("0 = Nooit") is shown 1–N by the app, so 1 is taken off;</li>
 *   <li>"[Gekozen kernwaarde N]" in a question becomes the N-th chosen value of the questionnaire;</li>
 *   <li>a table answer (the food diary) gives one item per row: the first column in the question ("Tijdstip 07:30"),
 *       the other columns as the answer, joined by " — ".</li>
 * </ul>
 */
final class Prompt2Questionnaires {

    static final String QUESTIONNAIRE_RESULT = "questionnaire_result";
    static final String HETA_RESULT = "heta_module_questionnaire_result";
    /** The Ethos scans are module A4a1, the other doc 07 questionnaires A4a2, the HETA modules A4a3 (p2_a4a). */
    static final Set<String> ETHOS = Set.of("ethos-scan-adult", "ethos-scan-child", "ethos-scan-hybride");
    /** Our questionnaire IDs that doc 07 writes differently. */
    static final Map<String, String> DOC07_IDS = Map.of("phq-9", "phq9", "YSQ", "ysq",
            "ethos-scan-hybrid", "ethos-scan-hybride");
    /**
     * Questionnaires whose IDs Jan's backend reads, by position: SSQ-6 part a ("1a") holds names that p2_a4a
     * replaces by a count. Our SSQ-6 texts do not all carry their number (4a has none).
     */
    static final Map<String, List<String>> FIXED_IDS = Map.of("ssq-6",
            List.of("1a", "1b", "2a", "2b", "3a", "3b", "4a", "4b", "5a", "5b", "6a", "6b"));
    /** A HETA module: HETA-&lt;number&gt;-&lt;code&gt;. */
    static final Pattern HETA_ID = Pattern.compile("HETA-\\d+-[A-Z0-9]+");

    /** "1a. …", "5.10 …" or "3. …": the question's own number; a bare number ("3 dagen") is not one. */
    private static final Pattern LEADING_ID = Pattern.compile("^\\s*(\\d+(?:\\.\\d+)+[a-z]?|\\d+[a-z]?(?=\\.))\\.?\\s+(.*)$",
            Pattern.DOTALL);
    private static final Pattern ZERO_BASED = Pattern.compile("(^|\\s)0\\s?=");
    private static final Pattern LIKERT = Pattern.compile("likert-scale-\\d+");
    private static final Pattern CHOSEN_VALUE = Pattern.compile("\\[Gekozen kernwaarde (\\d+)]");
    private static final String TABLE = "table";
    private static final List<String> NOTES = List.of(
            "Antwoorden zoals het platform ze heeft opgeslagen; er zijn geen scores berekend.",
            "Een niet ingevuld antwoord staat als null (not_answered) en is geen evidence.");

    /** A questionnaire and the client's response to it. */
    record Answered(QuestionnaireDto questionnaire, QuestionnaireResponseDto response) {
    }

    private record Item(String id, String question, String answer) {
    }

    private Prompt2Questionnaires() {
    }

    /** The doc 07 identifier of one of our questionnaires; null when doc 07 does not list it (e.g. the intake). */
    static String doc07Id(String questionnaireId, String doc07) {
        String id = DOC07_IDS.getOrDefault(questionnaireId, questionnaireId);
        return Prompt2Text.doc07Row(doc07, id) != null ? id : null;
    }

    /** Module A4a1 for an Ethos scan, A4a2 for the other questionnaires. */
    static String module(String doc07Id) {
        return ETHOS.contains(doc07Id) ? "A4a1" : "A4a2";
    }

    /** Jan's questionnaire file of one questionnaire. */
    static ObjectNode questionnaire(ObjectMapper mapper, Answered answered, String doc07Id, String clientName) {
        QuestionnaireDto questionnaire = answered.questionnaire();
        ObjectNode doc = Prompt2ClientInput.header(mapper, QUESTIONNAIRE_RESULT,
                "platform: vragenlijst " + questionnaire.getId(), clientName);
        doc.put("qest_json_identifier", doc07Id);
        doc.put("title", text(IntakeAnswers.dutch(questionnaire.getTitle())));
        doc.put("completion_date", date(answered.response()));
        String instruction = Stream.of(questionnaire.getDescription(), questionnaire.getInstructions())
                .map(t -> IntakeAnswers.dutch(t))
                .filter(t -> t != null && !t.isBlank())
                .map(t -> t.strip())
                .collect(Collectors.joining("\n\n"));
        if (!instruction.isEmpty()) {
            doc.put("instruction", instruction);
        }
        List<List<Item>> items = items(mapper, questionnaire, answered.response(), FIXED_IDS.get(doc07Id), null);
        ArrayNode sections = doc.putObject("structured_data").putArray("sections");
        for (int s = 0; s < items.size(); s++) {
            ObjectNode section = sections.addObject();
            section.put("id", String.valueOf(s + 1));
            section.put("title", sectionTitle(questionnaire.getSections().get(s)));
            putItems(section, items.get(s));
        }
        doc.set("conversion_notes", notes(mapper, List.of(answered), questionnaire));
        return doc;
    }

    /** Jan's HETA file: one section per HETA module (its ID as heta_json_identifier, its title as heta_id). */
    static ObjectNode heta(ObjectMapper mapper, List<Answered> modules, String clientName) {
        ObjectNode doc = Prompt2ClientInput.header(mapper, HETA_RESULT, "platform: HETA-modules", clientName);
        doc.put("title", "HETA-modules");
        doc.put("completion_date", modules.stream()
                .map(a -> date(a.response()))
                .max(Comparator.naturalOrder())
                .orElse(""));
        ArrayNode sections = doc.putObject("structured_data").putArray("sections");
        for (Answered module : modules) {
            String id = module.questionnaire().getId();
            ObjectNode section = sections.addObject();
            section.put("id", id);
            section.put("heta_json_identifier", id);
            section.put("heta_id", text(IntakeAnswers.dutch(module.questionnaire().getTitle())));
            putItems(section, items(mapper, module.questionnaire(), module.response(), null, id).stream()
                    .flatMap(list -> list.stream())
                    .toList());
        }
        doc.set("conversion_notes", notes(mapper, modules, null));
        return doc;
    }

    private static void putItems(ObjectNode section, List<Item> items) {
        ArrayNode questions = section.putArray("questions");
        for (Item item : items) {
            ObjectNode q = questions.addObject();
            q.put("id", item.id());
            q.put("question", item.question());
            q.put("answer", item.answer());
            q.put("capture_status", item.answer() == null ? "not_answered" : "answered");
        }
    }

    /**
     * The items of every section, in order. Fixed IDs (one per question) win; a HETA module (hetaId given) numbers
     * its questions hetaId.1, .2, … over all its sections.
     */
    private static List<List<Item>> items(ObjectMapper mapper, QuestionnaireDto questionnaire,
                                          QuestionnaireResponseDto response, List<String> fixedIds, String hetaId) {
        Map<String, QuestionResponseDto> answers = new HashMap<>();
        if (response.getQuestionResponses() != null) {
            response.getQuestionResponses().forEach(r -> answers.put(r.getQuestionId(), r));
        }
        List<SectionDto> sections = questionnaire.getSections();
        List<QuestionDto> all = sections.stream().flatMap(s -> s.getQuestions().stream()).toList();
        List<String> fixed = fixedIds != null && fixedIds.size() == all.size() ? fixedIds : null;
        boolean ownNumbers = hetaId == null && fixed == null && ownNumbers(all);
        boolean zeroBased = shiftsScale(questionnaire);
        List<String> chosen = chosenValues(all, answers);
        boolean onlyTable = all.size() == 1 && TABLE.equals(all.get(0).getType());

        List<List<Item>> items = new ArrayList<>();
        int counter = 0;
        for (int s = 0; s < sections.size(); s++) {
            List<Item> list = new ArrayList<>();
            List<QuestionDto> questions = sections.get(s).getQuestions();
            for (int q = 0; q < questions.size(); q++) {
                QuestionDto question = questions.get(q);
                counter++;
                String questionText = text(IntakeAnswers.dutch(question.getText())).strip();
                String id;
                Matcher own = LEADING_ID.matcher(questionText);
                if (hetaId != null) {
                    id = hetaId + "." + counter;
                } else if (fixed != null) {
                    id = fixed.get(counter - 1);
                    questionText = own.matches() ? own.group(2).strip() : questionText;
                } else if (ownNumbers) {
                    own.matches();
                    id = own.group(1);
                    questionText = own.group(2).strip();
                } else {
                    id = sections.size() == 1 ? String.valueOf(q + 1) : (s + 1) + "." + (q + 1);
                }
                QuestionResponseDto saved = answers.get(question.getId());
                if (TABLE.equals(question.getType())) {
                    list.addAll(tableRows(mapper, question, saved, onlyTable ? null : id));
                    continue;
                }
                list.add(new Item(id, chosenValues(questionText, chosen), answer(question, saved, zeroBased)));
            }
            items.add(list);
        }
        return items;
    }

    /** True when every question text starts with its own number and no two numbers are the same. */
    private static boolean ownNumbers(List<QuestionDto> questions) {
        Set<String> seen = new HashSet<>();
        for (QuestionDto question : questions) {
            Matcher m = LEADING_ID.matcher(text(IntakeAnswers.dutch(question.getText())).strip());
            if (!m.matches() || !seen.add(m.group(1))) {
                return false;
            }
        }
        return !questions.isEmpty();
    }

    /** The answer text; in a 0-based questionnaire a scale question without options loses the 1 the app adds. */
    private static String answer(QuestionDto question, QuestionResponseDto saved, boolean zeroBased) {
        String answer = IntakeAnswers.answer(question, saved);
        if (answer != null && zeroBased && bareScale(question) && answer.matches("\\d+")) {
            return String.valueOf(Integer.parseInt(answer) - 1);
        }
        return answer;
    }

    /**
     * True when the description counts its scale from 0 ("0 = Nooit") and a scale question has no options of its
     * own: the app then shows that question as 1 to N.
     */
    private static boolean shiftsScale(QuestionnaireDto questionnaire) {
        return ZERO_BASED.matcher(text(IntakeAnswers.dutch(questionnaire.getDescription()))).find()
                && questionnaire.getSections().stream()
                .flatMap(s -> s.getQuestions().stream())
                .anyMatch(q -> bareScale(q));
    }

    /** A likert-scale question without options of its own. */
    private static boolean bareScale(QuestionDto question) {
        return question.getType() != null && LIKERT.matcher(question.getType()).matches()
                && (question.getOptions() == null || question.getOptions().isEmpty());
    }

    /** The labels of the values chosen in the questionnaire's multiple-choice question, in the order chosen. */
    private static List<String> chosenValues(List<QuestionDto> questions, Map<String, QuestionResponseDto> answers) {
        for (QuestionDto question : questions) {
            QuestionResponseDto saved = answers.get(question.getId());
            if (question.getType() != null && question.getType().startsWith("multi-choice")
                    && saved != null && saved.getAnswerJson() instanceof Collection<?> values) {
                return values.stream()
                        .filter(v -> v != null)
                        .map(v -> label(question, String.valueOf(v)))
                        .toList();
            }
        }
        return List.of();
    }

    private static String label(QuestionDto question, String value) {
        for (OptionDto option : question.getOptions()) {
            if (value.equals(option.getValue())) {
                String label = IntakeAnswers.dutch(option.getLabel());
                return label == null || label.isBlank() ? value : label;
            }
        }
        return value;
    }

    /** "[Gekozen kernwaarde 2]" → the second chosen value (left as it is when there is none). */
    private static String chosenValues(String questionText, List<String> chosen) {
        Matcher m = CHOSEN_VALUE.matcher(questionText);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            int n = Integer.parseInt(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(n >= 1 && n <= chosen.size() ? chosen.get(n - 1) : m.group()));
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * One item per filled-in table row: the first column (label and value) as the question, the other columns as
     * the answer. Rows are numbered 1, 2, … (prefix given: prefix.1, prefix.2, …).
     */
    private static List<Item> tableRows(ObjectMapper mapper, QuestionDto question, QuestionResponseDto saved, String prefix) {
        List<QuestionColumnDto> columns = question.getColumns() == null ? List.of() : question.getColumns();
        List<Item> rows = new ArrayList<>();
        if (columns.isEmpty()) {
            return rows;
        }
        for (JsonNode row : tableAnswer(mapper, saved)) {
            List<String> values = columns.stream().map(c -> cell(row, c.getId())).toList();
            if (values.stream().allMatch(v -> v.isEmpty())) {
                continue;
            }
            String id = String.valueOf(rows.size() + 1);
            String first = text(IntakeAnswers.dutch(columns.get(0).getLabel())) + " " + values.get(0);
            String rest = values.subList(1, values.size()).stream()
                    .filter(v -> !v.isEmpty())
                    .collect(Collectors.joining(" — "));
            rows.add(new Item(prefix == null ? id : prefix + "." + id, first.strip(), rest.isEmpty() ? null : rest));
        }
        return rows;
    }

    /** The saved rows: the app stores the table as JSON text, an older save may hold it as JSON. */
    private static List<JsonNode> tableAnswer(ObjectMapper mapper, QuestionResponseDto saved) {
        if (saved == null) {
            return List.of();
        }
        JsonNode rows;
        try {
            if (saved.getAnswerText() != null && !saved.getAnswerText().isBlank()) {
                rows = mapper.readTree(saved.getAnswerText());
            } else {
                rows = mapper.valueToTree(saved.getAnswerJson());
            }
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return List.of();
        }
        List<JsonNode> list = new ArrayList<>();
        if (rows != null && rows.isArray()) {
            rows.forEach(row -> list.add(row));
        }
        return list;
    }

    private static String cell(JsonNode row, String column) {
        JsonNode value = row.get(column);
        return value == null || value.isNull() ? "" : value.asText().strip();
    }

    private static String sectionTitle(SectionDto section) {
        return Stream.of(section.getTitle(), section.getDescription())
                .map(t -> IntakeAnswers.dutch(t))
                .filter(t -> t != null && !t.isBlank())
                .map(t -> t.strip())
                .collect(Collectors.joining(" — "));
    }

    /** Completed date, else the date the client started (a saved but unfinished questionnaire); "" when neither. */
    private static String date(QuestionnaireResponseDto response) {
        LocalDateTime when = response.getCompletedAt() != null ? response.getCompletedAt() : response.getStartedAt();
        return when == null ? "" : when.toLocalDate().toString();
    }

    /** Jan's two notes, the scale shift when there was one, and the questionnaires the client did not finish. */
    private static ArrayNode notes(ObjectMapper mapper, List<Answered> answered, QuestionnaireDto questionnaire) {
        ArrayNode notes = mapper.createArrayNode();
        NOTES.forEach(note -> notes.add(note));
        if (questionnaire != null && shiftsScale(questionnaire)) {
            notes.add("De app toont de schaal als 1 tot en met het aantal keuzes; de antwoorden zijn met 1 verlaagd, "
                    + "zodat ze de schaal van de beschrijving volgen (vanaf 0).");
        }
        List<String> open = answered.stream()
                .filter(a -> a.response().getStatus() != QuestionnaireResponse.ResponseStatus.COMPLETED)
                .map(a -> a.questionnaire().getId())
                .toList();
        if (!open.isEmpty()) {
            notes.add("Niet afgerond in het platform (opgeslagen antwoorden gebruikt): " + String.join(", ", open) + ".");
        }
        return notes;
    }

    private static String text(String text) {
        return text == null ? "" : text;
    }
}
