package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line.*;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Words.*;

/**
 * Module A4a (questionnaires), Jan's {@code p2_a4a.py} (p2 v0.47) in Java, so the same client file gives the same
 * prompt, the same checks and the same module output:
 * <ul>
 *   <li>{@link #units}: one assessment per questionnaire, one per HETA module section;</li>
 *   <li>{@link #prompt}: the canonical context (doc 07 row, or doc 06 identity + doc 05 module + R3 pattern), the
 *       questionnaire source (no scores; SSQ-6 names replaced by a count) and the answer contract;</li>
 *   <li>{@link #ipaqAnswer}: IPAQ-SF scored by the backend (IPAQ protocol), no model turn;</li>
 *   <li>{@link #check}: Jan's checks (problems ask for one repair, warnings are only noted);</li>
 *   <li>{@link #item} and {@link #module}: the A4a output in schema form.</li>
 * </ul>
 */
final class Prompt2A4a {

    static final String MODULE_ID = "A4a_QUEST";
    static final String HETA = "A4a3_heta";
    static final List<String> DIRECTIONS = List.of("", "cohererend", "spanningsverhogend", "dempend", "ambivalent");
    static final List<String> AMPLITUDES = List.of("", "laag", "middel", "hoog");
    static final List<String> CONGRUENCES = List.of("", "congruent", "partieel_congruent", "incongruent");
    static final List<String> MODEL_FIELDS = List.of("direction", "direction_note", "amplitude", "amplitude_note",
            "congruence", "congruence_note", "narrative", "uncertainty_label");
    static final List<String> UNCERTAINTY = List.of("Laag", "Gemiddeld", "Hoog");
    /** The submodules in output order: key and module_id. */
    static final List<String[]> SUBMODULES = List.of(new String[]{"A4a1_ethos", "A4a1_ETHOS"},
            new String[]{"A4a2_qest", "A4a2_QEST"}, new String[]{"A4a3_heta", "A4a3_HETA"});
    private static final List<Map.Entry<String, List<String>>> AXES = List.of(Map.entry("direction", DIRECTIONS),
            Map.entry("amplitude", AMPLITUDES), Map.entry("congruence", CONGRUENCES));


    private static final int U = Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern R3_IDENT = Pattern.compile("KEY: 06:(22\\.\\d+) ", U);
    private static final Pattern HETA_LABEL = Pattern.compile("\\| (HETA [\\d.]+ [^|]+?) \\|", U);
    private static final Pattern NIEMAND = Pattern.compile("niemand", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | U);
    private static final Pattern PERSON_SPLIT = Pattern.compile(",|\\ben\\b|/|;", U);
    private static final Pattern PART_A = Pattern.compile("\\d+a", U);
    private static final Pattern NUMBER = Pattern.compile("\\d+(\\.\\d+)?", U);
    private static final Pattern HOURS = Pattern.compile("\\buur\\b|\\buren\\b", U);
    private static final Pattern MINUTES = Pattern.compile("\\bmin", U);
    private static final Pattern HOURS_QUESTION = Pattern.compile("aantal uren", U);
    private static final Pattern SCHEMA_CHARACTERS = Pattern.compile("[<>\\[\\]{}]");
    /** The schema forbids &lt; and &gt; in output text; the source block words them, so the model does not copy them. */
    private static final Map<String, Prompt2Texts.Line> COMPARISONS = new LinkedHashMap<>();

    static {
        COMPARISONS.put("(<=|≤)\\s?", A4A_AT_MOST);
        COMPARISONS.put("(>=|≥)\\s?", A4A_AT_LEAST);
        COMPARISONS.put("<\\s?", A4A_LESS_THAN);
        COMPARISONS.put(">\\s?", A4A_MORE_THAN);
    }

    /** An IPAQ-SF activity: its name and its MET value in the IPAQ scoring protocol. */
    private record Activity(Prompt2Texts.Line name, double met) {
    }

    private static final Map<String, Activity> IPAQ_MET = new LinkedHashMap<>();

    static {
        IPAQ_MET.put("1", new Activity(A4A_IPAQ_WALKING, 3.3));
        IPAQ_MET.put("2", new Activity(A4A_IPAQ_MODERATE, 4.0));
        IPAQ_MET.put("3", new Activity(A4A_IPAQ_VIGOROUS, 8.0));
    }

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    /** One assessment: its submodule (A4a1_ethos, A4a2_qest, A4a3_heta), its identifier and its sections. */
    record Unit(String submodule, String id, List<JsonNode> sections) {
    }

    private Prompt2A4a() {
    }

    /** One unit per questionnaire; a HETA-module file gives one unit per HETA section. */
    static List<Unit> units(JsonNode questionnaire) {
        List<Unit> units = new ArrayList<>();
        JsonNode sections = questionnaire.path("structured_data").path("sections");
        if (Prompt2Questionnaires.HETA_RESULT.equals(questionnaire.path("document_type").asText(null))) {
            sections.forEach(s -> units.add(new Unit(HETA, s.path("heta_json_identifier").asText(), List.of(s))));
            return units;
        }
        String id = questionnaire.has("qest_json_identifier") ? Prompt2Py.str(questionnaire.get("qest_json_identifier")) : "";
        List<JsonNode> all = new ArrayList<>();
        sections.forEach(s -> all.add(s));
        units.add(new Unit(Prompt2Questionnaires.ETHOS.contains(id) ? "A4a1_ethos" : "A4a2_qest", id, all));
        return units;
    }

    // ---------- prompt ----------

    /** The turn prompt, with the contract note in place of the contract (the API enforces the contract). */
    static String prompt(JsonNode questionnaire, Unit unit, Map<String, String> documents, Prompt2Texts wording) {
        return prompt(questionnaire, unit, documents, wording, key -> { });
    }

    /** As {@link #prompt(JsonNode, Unit, Map, Prompt2Texts)}; each reference key not found is passed to {@code missing}. */
    static String prompt(JsonNode questionnaire, Unit unit, Map<String, String> documents, Prompt2Texts wording,
                         Consumer<String> missing) {
        return String.join("\n", List.of(wording.line(A4A_HEAD_CONTEXT),
                context(unit, documents, wording, missing), "",
                wording.line(A4A_HEAD_SOURCE),
                source(questionnaire, unit, wording), "",
                wording.line(ANSWER_CONTRACT), wording.line(CONTRACT_NOTE)));
    }

    /** The doc 07 row of a questionnaire, or for a HETA module its doc 06 identity, doc 05 module and R3 pattern. */
    static String context(Unit unit, Map<String, String> documents, Prompt2Texts wording) {
        return context(unit, documents, wording, key -> { });
    }

    /** As {@link #context(Unit, Map, Prompt2Texts)}; each reference key not found is passed to {@code missing}. */
    static String context(Unit unit, Map<String, String> documents, Prompt2Texts wording, Consumer<String> missing) {
        if (HETA.equals(unit.submodule())) {
            String ident = hetaIdentity(documents.get("06"), unit.id());
            String module = Prompt2Text.docKey(documents.get("05"), "05:" + unit.id());
            String pattern = r3Pattern(documents.get("R3"), ident);
            boolean identFound = ident != null && !ident.isEmpty();
            if (!identFound) {
                missing.accept("06:" + unit.id());
            }
            return wording.line(A4A_CONTEXT_HETA, identFound ? ident.substring(5) : wording.line(NOT_FOUND),
                    orNotFound(module, "05:" + unit.id(), wording, missing),
                    orNotFound(pattern, "R3:" + unit.id() + ".5.1", wording, missing));
        }
        return wording.line(A4A_CONTEXT_QUESTIONNAIRE, orNotFound(Prompt2Text.doc07Row(documents.get("07"), unit.id()),
                "07:" + unit.id(), wording, missing));
    }

    /** The doc 06 line "KEY: 06:… " that ends with the HETA module's identifier; null when there is none. */
    private static String hetaIdentity(String doc06, String id) {
        for (String line : Prompt2Py.splitLines(doc06)) {
            if (line.startsWith("KEY: 06:") && Prompt2Text.pyRstrip(line).endsWith(id)) {
                return line;
            }
        }
        return null;
    }

    /** R3 §&lt;heta&gt;.5.1 Teleonic Dysregulation Pattern of this HETA; null when there is none. */
    private static String r3Pattern(String r3, String ident) {
        Matcher m = R3_IDENT.matcher(ident == null ? "" : ident);
        if (r3 == null || r3.isEmpty() || !m.lookingAt()) {
            return null;
        }
        Matcher block = Pattern.compile("^KEY: R3:" + Pattern.quote(m.group(1)) + "\\.5\\.1 \\|.*?$(.*?)(?=^KEY: |^#{1,4} |\\z)",
                Pattern.MULTILINE | Pattern.DOTALL | Pattern.UNIX_LINES).matcher(r3);
        return block.find() ? Prompt2Text.pyStrip(block.group(1)) : null;
    }

    /** "HETA 22.6 CRH …" from the doc 06 identity; the identifier when there is none. */
    static String hetaLabel(Unit unit, String doc06) {
        String ident = hetaIdentity(doc06, unit.id());
        Matcher m = HETA_LABEL.matcher(ident == null ? "" : ident);
        return m.find() ? Prompt2Text.pyStrip(m.group(1)) : unit.id();
    }

    private static String orNotFound(String text, String key, Prompt2Texts wording, Consumer<String> missing) {
        if (text == null || text.isEmpty()) {
            missing.accept(key);
            return wording.line(NOT_FOUND);
        }
        return text;
    }

    /** The questions and answers as filled in; SSQ-6 part a (names of others) becomes a count. */
    static String source(JsonNode questionnaire, Unit unit, Prompt2Texts wording) {
        List<String> out = new ArrayList<>();
        out.add("title: " + field(questionnaire, "title"));
        out.add("completed: " + field(questionnaire, "completion_date"));
        if (Prompt2Py.truthy(questionnaire.get("instruction"))) {
            out.add("instruction: " + Prompt2Py.str(questionnaire.get("instruction")));
        }
        if (Prompt2Py.truthy(questionnaire.get("answer_scale"))) {
            out.add("answer scale: " + Prompt2Py.dumps(questionnaire.get("answer_scale")));
        }
        boolean ssq6 = "ssq-6".equals(questionnaire.path("qest_json_identifier").textValue());
        for (JsonNode section : unit.sections()) {
            JsonNode title = Prompt2Py.truthy(section.get("title")) ? section.get("title") : section.get("heta_id");
            out.add("");
            out.add("SECTION " + field(section, "id") + ": " + (title == null ? "" : Prompt2Py.str(title)));
            for (JsonNode question : section.path("questions")) {
                JsonNode answer = question.get("answer");
                if (ssq6 && PART_A.matcher(field(question, "id")).matches()) {
                    answer = persons(answer, wording);
                }
                out.add("- " + field(question, "id") + " | " + field(question, "question") + " | answer: "
                        + (notGiven(answer) ? wording.line(A4A_NOT_FILLED_IN) : Prompt2Py.str(answer)));
            }
        }
        String text = String.join("\n", out);
        for (Map.Entry<String, Prompt2Texts.Line> comparison : COMPARISONS.entrySet()) {
            text = Pattern.compile(comparison.getKey(), U).matcher(text)
                    .replaceAll(Matcher.quoteReplacement(wording.line(comparison.getValue())));
        }
        return text;
    }

    /** SSQ-6 part a: the names of others become a count (privacy; the count is what the item asks). */
    private static JsonNode persons(JsonNode answer, Prompt2Texts wording) {
        if (!Prompt2Py.truthy(answer) || !answer.isTextual() || NIEMAND.matcher(answer.textValue()).find()) {
            return answer;
        }
        long n = PERSON_SPLIT.splitAsStream(answer.textValue()).filter(p -> !Prompt2Text.pyStrip(p).isEmpty()).count();
        return NODES.textNode(wording.line(A4A_PERSONS, n));
    }

    /** f"{d.get(key, '')}": the value as Python prints it, "" when the key is missing. */
    private static String field(JsonNode node, String key) {
        return node.has(key) ? Prompt2Py.str(node.get(key)) : "";
    }

    /** {@code x in (None, "")}: an answer that is missing, null or empty text. */
    private static boolean notGiven(JsonNode x) {
        return x == null || x.isNull() || (x.isTextual() && x.textValue().isEmpty());
    }

    // ---------- IPAQ-SF (p2 v0.44/v0.47): the IPAQ scoring protocol by the backend, no model turn ----------

    /**
     * IPAQ Research Committee scoring protocol (short form, 2005): minutes per day below 10 count as 0 and above 180
     * as 180; MET-minutes per week = MET × minutes × days; category Hoog, Matig or Laag. Sitting is reported only.
     * The three axes stay "not determinable" (doc 07). Returns the A4a answer.
     */
    static ObjectNode ipaqAnswer(JsonNode questionnaire, Prompt2Texts wording) {
        Map<String, JsonNode> answers = new LinkedHashMap<>();
        questionnaire.path("structured_data").path("sections").forEach(s -> s.path("questions").forEach(q ->
                answers.put(q.has("id") ? Prompt2Py.str(q.get("id")) : "None", q.get("answer"))));
        Map<String, Integer> days = new LinkedHashMap<>();
        Map<String, Double> minutes = new LinkedHashMap<>();
        Map<String, Double> raw = new LinkedHashMap<>();
        Map<String, Long> met = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, Activity> activity : IPAQ_MET.entrySet()) {
            String k = activity.getKey();
            Double d = ipaqNumber(answers.get(k + ".1"), true);
            Double m = ipaqNumber(answers.get(k + ".2"), false);
            if (d == null || (d != 0 && m == null)) {
                missing.add(wording.line(activity.getValue().name()));
                continue;
            }
            int day = Math.min((int) d.doubleValue(), 7);
            double minute = d == 0 ? 0 : m;
            raw.put(k, minute);
            minute = minute < 10 ? 0 : Math.min(minute, 180);
            days.put(k, day);
            minutes.put(k, minute);
            met.put(k, (long) Math.rint(activity.getValue().met() * minute * day));
        }
        String sitting = ipaqSitting(answers, questionnaire);

        List<String> facts = new ArrayList<>();
        for (String k : IPAQ_MET.keySet()) {
            if (days.containsKey(k)) {
                facts.add(wording.line(IPAQ_MET.get(k).name()) + ": " + activityFact(days.get(k), raw.get(k), wording));
            }
        }
        String fact = String.join("; ", facts) + ".";
        fact = fact.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + fact.substring(1);
        String note = wording.line(A4A_IPAQ_NOTE);
        List<String> narrative = new ArrayList<>();
        narrative.add(fact);
        String uncertainty;
        if (!missing.isEmpty()) {
            narrative.add(wording.line(A4A_IPAQ_INCOMPLETE, String.join(", ", missing)));
            uncertainty = "Hoog";
        } else {
            long total = met.values().stream().mapToLong(v -> v).sum();
            int n = Math.min(7, days.values().stream().mapToInt(v -> v).sum());
            boolean vigorous = days.get("3") >= 3;
            String category;
            if ((vigorous && met.get("3") >= 1500) || (n >= 7 && total >= 3000)) {
                category = "Hoog";
            } else if ((vigorous && minutes.get("3") >= 20)
                    || (List.of("1", "2").stream().filter(k -> minutes.get(k) >= 30).mapToInt(k -> days.get(k)).sum() >= 5)
                    || (n >= 5 && total >= 600)) {
                category = "Matig";
            } else {
                category = "Laag";
            }
            narrative.add(wording.line(A4A_IPAQ_SCORE, total, met.get("1"), met.get("2"), met.get("3"), category));
            uncertainty = "Laag";
        }
        if (sitting != null) {
            narrative.add(wording.line(A4A_IPAQ_SITTING, sitting));
        }
        ObjectNode answer = NODES.objectNode();
        answer.put("direction", "");
        answer.put("direction_note", note);
        answer.put("amplitude", "");
        answer.put("amplitude_note", note);
        answer.put("congruence", "");
        answer.put("congruence_note", note);
        ArrayNode sentences = answer.putArray("narrative");
        narrative.stream().limit(3).forEach(sentence -> sentences.add(sentence));
        answer.put("uncertainty_label", uncertainty);
        return answer;
    }

    /** The facts as answered; the protocol rule (under 10 → 0, over 180 → 180) is named separately. */
    private static String activityFact(int days, double raw, Prompt2Texts wording) {
        if (days == 0 || raw == 0) {
            return wording.line(A4A_IPAQ_NONE);
        }
        String s = wording.line(A4A_IPAQ_DAYS, days, fmt(raw));
        if (raw < 10) {
            s += wording.line(A4A_IPAQ_UNDER_10);
        } else if (raw > 180) {
            s += wording.line(A4A_IPAQ_OVER_180);
        }
        return s;
    }

    /** A count, minutes or hours from an answer text ("45 minuten", "1 uur", "1,5"); null when not given. */
    private static Double ipaqNumber(JsonNode value, boolean hours) {
        if (notGiven(value)) {
            return null;
        }
        String s = Prompt2Py.str(value).toLowerCase(java.util.Locale.ROOT).replace(",", ".");
        Matcher m = NUMBER.matcher(s);
        if (!m.find()) {
            return null;
        }
        double x = Double.parseDouble(m.group());
        if (!hours && HOURS.matcher(s).find()) {
            x *= 60;
        }
        return x;
    }

    /**
     * Sitting time per day with its unit, as answered (p2 v0.47): the unit of the answer itself, else of the question
     * ("Aantal uren" = hours, "minuten" = minutes), else hours; minutes are also given in hours.
     */
    private static String ipaqSitting(Map<String, JsonNode> answers, JsonNode questionnaire) {
        JsonNode value = answers.get("4.1");
        Double x = ipaqNumber(value, true);
        if (x == null) {
            return null;
        }
        String s = Prompt2Py.str(value).toLowerCase(java.util.Locale.ROOT);
        List<String> questions = new ArrayList<>();
        questionnaire.path("structured_data").path("sections").forEach(sec -> sec.path("questions").forEach(q -> {
            if (q.has("id") && "4.1".equals(Prompt2Py.str(q.get("id")))) {
                questions.add(q.has("question") ? Prompt2Py.str(q.get("question")) : "");
            }
        }));
        String question = String.join(" ", questions).toLowerCase(java.util.Locale.ROOT);
        String unit;
        if (MINUTES.matcher(s).find()) {
            unit = "min";
        } else if (HOURS.matcher(s).find()) {
            unit = "uur";
        } else if (MINUTES.matcher(question).find() && !HOURS_QUESTION.matcher(question).find()) {
            unit = "min";
        } else {
            unit = "uur";
        }
        if (unit.equals("min")) {
            double hoursRounded = Prompt2Py.round(x / 60, 1);
            return fmt(x) + " minuten (" + fmt(hoursRounded) + " uur)";
        }
        return fmt(x) + " uur";
    }

    /** 45.0 → "45"; 1.5 → "1,5" (one decimal, Python's rounding). */
    private static String fmt(double x) {
        if (x == Math.rint(x) && !Double.isInfinite(x)) {
            return BigDecimal.valueOf(x).toBigInteger().toString();
        }
        return new BigDecimal(x).setScale(1, RoundingMode.HALF_EVEN).toPlainString().replace(".", ",");
    }

    // ---------- checks ----------

    /** Jan's {@code validate_a4a}: the answer against the contract, doc 10 §8 and doc 07 B2. */
    static Prompt2Turns.Check check(JsonNode a, Unit unit, Prompt2Texts wording) {
        List<String> p = new ArrayList<>();
        List<String> w = new ArrayList<>();
        List<JsonNode> questions = new ArrayList<>();
        unit.sections().forEach(s -> s.path("questions").forEach(q -> questions.add(q)));
        long answered = questions.stream().filter(q -> !notGiven(q.get("answer"))).count();
        if (!questions.isEmpty() && answered >= 4 && (double) answered / questions.size() >= 0.75) {
            List<String> empty = new ArrayList<>();
            for (String k : List.of("direction", "amplitude", "congruence")) {
                if (isEmptyText(get(a, k))) {
                    empty.add(k);
                }
            }
            String reason = String.join(" ", empty.stream().map(k -> Prompt2Py.str(get(a, k + "_note"))).toList())
                    .toLowerCase(java.util.Locale.ROOT);
            if (!empty.isEmpty() && wording.words(A4A_NOT_DETERMINABLE_REASONS).stream().noneMatch(word -> reason.contains(word))) {
                w.add(wording.line(A4A_EMPTY_WITH_ANSWERS, Prompt2Py.repr(empty), answered, questions.size()));
            }
        }
        List<String> missingFields = MODEL_FIELDS.stream().filter(k -> !a.has(k)).toList();
        List<String> extra = new ArrayList<>();
        a.fieldNames().forEachRemaining(k -> {
            if (!MODEL_FIELDS.contains(k)) {
                extra.add(k);
            }
        });
        if (!missingFields.isEmpty()) {
            p.add(wording.line(FIELDS_MISSING, Prompt2Py.repr(missingFields)));
        }
        if (!extra.isEmpty()) {
            p.add(wording.line(A4A_FIELDS_EXTRA, Prompt2Py.repr(extra)));
        }
        for (Map.Entry<String, List<String>> axis : AXES) {
            String k = axis.getKey();
            JsonNode v = get(a, k);
            if (!(v.isTextual() && axis.getValue().contains(v.textValue()))) {
                p.add(wording.line(A4A_AXIS_VALUE, k, Prompt2Py.repr(v),
                        String.join(", ", axis.getValue().stream().filter(x -> !x.isEmpty()).toList())));
            }
            String note = Prompt2Py.str(get(a, k + "_note"));
            if (isEmptyText(v) && !note.toLowerCase(java.util.Locale.ROOT).contains(wording.line(NOT_DETERMINABLE))) {
                p.add(wording.line(A4A_EMPTY_WITHOUT_REASON, k));
            }
            if (Prompt2Py.truthy(v) && Prompt2Text.pyStrip(note).codePointCount(0, Prompt2Text.pyStrip(note).length()) < 15) {
                p.add(wording.line(A4A_NOTE_TOO_SHORT, k, k));
            }
        }
        JsonNode narrative = a.has("narrative") ? a.get("narrative") : NODES.arrayNode();
        if (!narrative.isArray() || narrative.size() > 3) {
            p.add(wording.line(A4A_NARRATIVE));
        }
        JsonNode label = a.get("uncertainty_label");
        if (label == null || !label.isTextual() || !UNCERTAINTY.contains(label.textValue())) {
            p.add(wording.line(UNCERTAINTY_LABEL));
        }
        List<String> texts = new ArrayList<>();
        for (String k : List.of("direction_note", "amplitude_note", "congruence_note")) {
            texts.add(Prompt2Py.str(get(a, k)));
        }
        texts.addAll(items(a.get("narrative")));
        String t = String.join(" ", texts).toLowerCase(java.util.Locale.ROOT);
        if (texts.stream().anyMatch(x -> SCHEMA_CHARACTERS.matcher(x).find())) {
            p.add(wording.line(FORBIDDEN_CHARACTERS));
        }
        TreeSet<String> bad = new TreeSet<>();
        for (String word : wording.words(A4A_FORBIDDEN)) {
            if (Pattern.compile("(?<![a-zà-ÿ])" + Pattern.quote(word), U).matcher(t).find()) {
                bad.add(word);
            }
        }
        if (HETA.equals(unit.submodule())) {
            bad.remove("heta");  // the module's own identity may be named
        }
        if (!bad.isEmpty()) {
            p.add(wording.line(A4A_FORBIDDEN_LANGUAGE, Prompt2Py.repr(bad)));
        }
        List<String> scoreWords = wording.words(A4A_SCORE_WORDS).stream().filter(word -> t.contains(word)).toList();
        if (!scoreWords.isEmpty()) {
            p.add(wording.line(A4A_SCORE_LANGUAGE, Prompt2Py.repr(scoreWords)));
        }
        String own = unit.id().split("-", -1)[0].toLowerCase(java.util.Locale.ROOT);
        String ownStart = own.substring(0, Math.min(3, own.length()));
        List<String> other = wording.words(A4A_OTHER_QUESTIONNAIRES).stream().filter(word -> t.contains(word) && !word.startsWith(ownStart)).toList();
        if (!other.isEmpty()) {
            w.add(wording.line(A4A_OTHER_QUESTIONNAIRE, Prompt2Py.repr(other)));
        }
        if (textIs(a, "amplitude", "middel") && textIs(a, "congruence", "partieel_congruent") && textIs(a, "direction", "ambivalent")) {
            w.add(wording.line(A4A_ALL_MIDDLE));
        }
        return new Prompt2Turns.Check(p, w);
    }

    /** a.get(k, ""): the value, or "" when the field is missing. */
    private static JsonNode get(JsonNode a, String k) {
        return a.has(k) ? a.get(k) : NODES.textNode("");
    }

    private static boolean isEmptyText(JsonNode v) {
        return v.isTextual() && v.textValue().isEmpty();
    }

    private static boolean textIs(JsonNode a, String k, String value) {
        JsonNode v = a.get(k);
        return v != null && v.isTextual() && v.textValue().equals(value);
    }

    /** {@code [str(x) for x in value or []]}: the items of a list, the characters of a text, the keys of an object. */
    private static List<String> items(JsonNode value) {
        List<String> out = new ArrayList<>();
        if (!Prompt2Py.truthy(value)) {
            return out;
        }
        if (value.isArray()) {
            value.forEach(x -> out.add(Prompt2Py.str(x)));
        } else if (value.isTextual()) {
            value.textValue().codePoints().forEach(c -> out.add(new String(Character.toChars(c))));
        } else if (value.isObject()) {
            value.fieldNames().forEachRemaining(k -> out.add(k));
        }
        return out;
    }

    // ---------- output ----------

    /** Schema item: identifier and context from the backend, the axes from the model. */
    static ObjectNode item(Unit unit, JsonNode answer, String doc06) {
        ObjectNode item = NODES.objectNode();
        boolean heta = HETA.equals(unit.submodule());
        item.put(heta ? "heta_json_identifier" : "qest_json_identifier", unit.id());
        ArrayNode context = item.putArray("heta_context");
        if (heta) {
            context.add(hetaLabel(unit, doc06));
        }
        for (String k : MODEL_FIELDS) {
            if (!k.equals("uncertainty_label")) {
                item.set(k, answer.has(k) ? answer.get(k).deepCopy() : k.equals("narrative") ? NODES.arrayNode() : NODES.textNode(""));
            }
        }
        return item;
    }

    // ---------- the module run ----------

    /**
     * Runs A4a over the client's questionnaire files, in their order (Jan's {@code setup_a4a} and the A4a branch of
     * {@code p2_run_modules.main}): one turn per unit (IPAQ-SF by the backend), each with its {@code .answer.json},
     * then {@code A4a.json} with a block per submodule. The module is locked only when every turn is. Without
     * questionnaires the module is not present.
     */
    static Prompt2Turns.ModuleRun run(List<JsonNode> questionnaires, Prompt2Release release, Prompt2Turns turns) {
        Map<String, String> files = new LinkedHashMap<>();
        if (questionnaires.isEmpty()) {
            ObjectNode out = Prompt2Turns.notPresent("A4a");
            files.put("A4a.json", Prompt2Py.dumpsIndent1(out));
            return new Prompt2Turns.ModuleRun(out, out.path("module_lock_status").asText(), files);
        }
        Map<String, String> documents = release.documents();
        Prompt2Texts wording = release.texts();
        String sm = release.parts().get("A4a");
        JsonNode schema = Prompt2Turns.strictSchema(release.answerContracts().get("A4a"));
        Map<String, List<ObjectNode>> items = new LinkedHashMap<>();
        Map<String, List<String>> uncertainty = new LinkedHashMap<>();
        boolean locked = true;
        // all prompts first (in the client's order), then the turns (in parallel when the setting allows), then the
        // answers in the same order: the files and the module come out as when the turns run one after the other
        List<Unit> order = new ArrayList<>();
        List<Prompt2Turns.Turn> list = new ArrayList<>();
        for (JsonNode questionnaire : questionnaires) {
            for (Unit unit : units(questionnaire)) {
                JsonNode backend = "ipaq-sf".equals(unit.id()) ? ipaqAnswer(questionnaire, wording) : null;
                order.add(unit);
                list.add(new Prompt2Turns.Turn("A4a_" + unit.id(), sm,
                        prompt(questionnaire, unit, documents, wording, key -> turns.missing(key)), schema,
                        answer -> check(answer, unit, wording), backend, null));
            }
        }
        List<Prompt2Turns.Outcome> outcomes = turns.runAll(list);
        for (int i = 0; i < order.size(); i++) {
            Unit unit = order.get(i);
            Prompt2Turns.Result result = outcomes.get(i).result();
            files.putAll(outcomes.get(i).files());
            JsonNode answer = Prompt2Py.truthy(result.answer()) ? result.answer() : NODES.objectNode();
            files.put(list.get(i).label() + ".answer.json", Prompt2Py.dumps(answer));
            locked &= Prompt2Turns.LOCKED.equals(result.lock());
            items.computeIfAbsent(unit.submodule(), k -> new ArrayList<>()).add(item(unit, answer, documents.get("06")));
            JsonNode uncertaintyLabel = answer.get("uncertainty_label");
            uncertainty.computeIfAbsent(unit.submodule(), k -> new ArrayList<>())
                    .add(uncertaintyLabel != null && uncertaintyLabel.isTextual() ? uncertaintyLabel.textValue() : "");
        }
        String lock = locked ? Prompt2Turns.LOCKED : Prompt2Turns.NOT_LOCKED;
        ObjectNode out = module(lock, items, uncertainty);
        files.put("A4a.json", Prompt2Py.dumpsIndent1(out));
        return new Prompt2Turns.ModuleRun(out, lock, files);
    }

    /**
     * The A4a output in schema form: a block per submodule (optional_present with its items, or not_present) with the
     * highest uncertainty of its questionnaires, and the highest overall.
     */
    static ObjectNode module(String lock, Map<String, List<ObjectNode>> itemsBySubmodule,
                             Map<String, List<String>> uncertaintyBySubmodule) {
        ObjectNode out = NODES.objectNode();
        out.put("module_id", MODULE_ID);
        out.put("status", "present");
        out.put("module_lock_status", lock);
        for (String[] sub : SUBMODULES) {
            List<ObjectNode> items = itemsBySubmodule.getOrDefault(sub[0], List.of());
            ObjectNode block = out.putObject(sub[0]);
            block.put("module_id", sub[1]);
            block.put("status", items.isEmpty() ? "not_present" : "optional_present");
            ArrayNode list = block.putArray("items");
            items.forEach(item -> list.add(item));
            block.put("uncertainty_label", highest(uncertaintyBySubmodule.getOrDefault(sub[0], List.of())));
        }
        List<String> all = new ArrayList<>();
        uncertaintyBySubmodule.values().forEach(labels -> all.addAll(labels));
        out.put("uncertainty_label", highest(all));
        return out;
    }

    private static String highest(List<String> labels) {
        return labels.stream().filter(label -> UNCERTAINTY.contains(label))
                .max((x, y) -> Integer.compare(UNCERTAINTY.indexOf(x), UNCERTAINTY.indexOf(y)))
                .orElse("");
    }
}
