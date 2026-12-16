package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

/**
 * Jan's fixed Prompt 2 wording for one release: the headings and labels of the prompts, the messages of the backend
 * checks (sent back to the model in a repair request), the fixed texts of the results, the word lists of the language
 * checks, the descriptions of the HMA anchors and the names of the laboratory analyses. They are confidential, so they
 * are a file of the release (role {@code texts}), never part of the code; the code only has their names.
 *
 * @param lines    the texts; {0}, {1} … mark the values filled in at run time
 * @param words    the word lists
 * @param anchors  HMA anchor ID → its neutral description and the laboratory's pattern name
 * @param analyses doc 23 module key → the analysis name and the words that recognise it
 */
record Prompt2Texts(Map<Prompt2Texts.Line, String> lines, Map<Prompt2Texts.Words, List<String>> words,
                    Map<String, Prompt2Texts.AnchorText> anchors, Map<String, Prompt2Texts.Analysis> analyses) {

    /** The texts by name, with the number of values each takes. */
    enum Line {
        // every step
        CONTRACT_NOTE, REPAIR(2), CONTROL_FILE(3), NO_JSON(1), ANSWER_CONTRACT, NOT_FOUND, FIELDS_MISSING(1),
        NOT_DETERMINABLE, UNCERTAINTY_LABEL, FORBIDDEN_CHARACTERS, NOT_A_LIST(1), ITEM_NO_OBJECT(1),
        ITEM_FIELDS_MISSING(2), ITEM_FIELDS_EXTRA(2), ITEM_FORBIDDEN_CHARACTERS(1), FIELDS_EXTRA(1),
        // A4a, questionnaires
        A4A_AT_MOST, A4A_AT_LEAST, A4A_LESS_THAN, A4A_MORE_THAN, A4A_IPAQ_MODERATE, A4A_IPAQ_VIGOROUS,
        A4A_HEAD_CONTEXT, A4A_HEAD_SOURCE, A4A_CONTEXT_HETA(3), A4A_CONTEXT_QUESTIONNAIRE(1), A4A_NOT_FILLED_IN,
        A4A_PERSONS(1), A4A_IPAQ_NOTE, A4A_IPAQ_INCOMPLETE(1), A4A_IPAQ_SCORE(5), A4A_IPAQ_SITTING(1), A4A_IPAQ_NONE,
        A4A_IPAQ_DAYS(2), A4A_IPAQ_UNDER_10, A4A_IPAQ_OVER_180, A4A_EMPTY_WITH_ANSWERS(3), A4A_FIELDS_EXTRA(1),
        A4A_AXIS_VALUE(3), A4A_EMPTY_WITHOUT_REASON(1), A4A_NOTE_TOO_SHORT(2), A4A_NARRATIVE,
        A4A_FORBIDDEN_LANGUAGE(1), A4A_SCORE_LANGUAGE(1), A4A_OTHER_QUESTIONNAIRE(1), A4A_ALL_MIDDLE,
        A4A_IPAQ_WALKING,
        // A4b, hair mineral analysis
        A4B_LAYER_COMBINED, A4B_ANCHOR(3), A4B_NO_ANCHOR, A4B_LAYER_DIRECTION(2), A4B_BUFFER(1), A4B_TEMPO(1),
        A4B_HEAD_SM, A4B_SEE_INSTRUCTIONS, A4B_HEAD_KEYS, A4B_HEAD_SOURCE, A4B_HEAD_POSITIONS, A4B_HEAD_ANCHORS,
        A4B_ANSWER_CONTRACT, A4B_SECTIONS_DIFFER(2), A4B_VALUE(2), A4B_CLUSTER_TYPE(1), A4B_DIRECTION_SUPPORTED(1),
        A4B_BASIS_MISSING(1), A4B_MARKERS_WITHOUT_VALUE(2), A4B_NO_REASON(1), A4B_BACKGROUND_DIRECTION,
        A4B_TOO_FEW_CLUSTERS(1), A4B_CONFLICT(1), A4B_DIRECTION_DIFFERS, A4B_INTENSITY, A4B_BUFFER_VALUE,
        A4B_INDEX(2), A4B_STATUS_EAP, A4B_EMPTY_WITHOUT_EAP, A4B_STATUS_NO_EAP, A4B_FOLLOWUP_FLAG(1),
        A4B_SECTION_EMPTY(1), A4B_FORBIDDEN_TERMS_FOUND(1), A4B_CAUTION_FOUND(1), A4B_SECTION_SHORT(2),
        A4B_DIRECTION_NOT_IN_TEXT, A4B_LAYER_DIFFERS(4), A4B_BUFFER_DIRECTION, A4B_EAP_DIFFERS(2),
        A4B_BUFFER_DIFFERS(2),
        // the HMA direction anchors
        HMA_ABOVE_RANGE(3), HMA_BELOW_RANGE(3), HMA_RANGE(1), HMA_LAYER_DECIDED(3), HMA_LAYER_NO_ANCHOR,
        HMA_LAYER_ONE_ANCHOR(1), HMA_LAYER_CONFLICT(1),
        // A4d, laboratory reports
        A4D_NO_TIMEFRAME, A4D_ANALYSIS(1), A4D_MATERIAL(2), A4D_EXTRACTION(2), A4D_RESULTS, A4D_SOURCE_LABELS,
        A4D_CALCULATED, A4D_LAB_TEXT, A4D_RAW_PAGE(1), A4D_CONVERSION_NOTES, A4D_HEAD_GENERIC, A4D_HEAD_MODULE,
        A4D_HEAD_CLASSES, A4D_HEAD_FIXED, A4D_HEAD_SOURCE, A4D_KEY_NOT_FOUND(1), A4D_LOADING_MISSING,
        A4D_LOADING_LOW(1), A4D_LOADING_SUFFICIENT(1), A4D_SPOT_DEFICIENT, A4D_SPOT_HIGH, A4D_SPOT(2),
        A4D_RELATION_SHIFT(2), A4D_RELATION_COHERENT(2), A4D_RELATION_NOT_ASSESSABLE, A4D_HALOGEN_NOT_ASSESSABLE(2),
        A4D_HALOGEN_RELEVANT(3), A4D_HALOGEN_NOT_PROMINENT(5), A4D_HALOGEN_ONE_VALUE(2), A4D_CHLORIDE_NOT_ASSESSABLE,
        A4D_CHLORIDE(7), A4D_PANEL(1), A4D_NOT_ASSESSABLE, A4D_FIELDS_EXTRA(1), A4D_INTERPRETATION_LISTS, A4D_ROLE(1),
        A4D_NO_CRITERIA(1), A4D_ONE_PRIMARY, A4D_NO_UNCERTAINTY_BASIS, A4D_TEXT_TOO_LONG, A4D_FORBIDDEN_LANGUAGE(1),
        A4D_NAMES_IES, A4D_CAUTION_FOUND(1), A4D_HOMA, A4D_NUMBERS_IN_PATTERNS, A4D_UNKNOWN_NUMBERS(1),
        A4D_CLASS_MISSING(2), A4D_CLASS_ROLE(2), A4D_CLASS_UNKNOWN(1), A4D_NO_VALUES_UNCERTAINTY,
        A4D_NO_VALUES_NOT_ASSESSABLE, A4D_OCR_UNCERTAINTY, A4D_EMPTY_OUTCOME,
        // A4e, observation integration
        A4E_MODULE_NOT_LOCKED(3), A4E_AREA_HETA, A4E_AREA_QUESTIONS(1), A4E_CONTENT_A4A(3), A4E_CONTENT_A4B(5),
        A4E_AREA_HMA, A4E_CONTENT_A4C(3), A4E_AREA_HRV, A4E_CONTENT_A4D(3), A4E_AREA_LAB(2), A4E_HEAD_UNITS,
        A4E_UNIT(3), A4E_NO_OBSERVATIONS, A4E_OBSERVATION(1), A4E_SOURCE_REFS(2), A4E_RELATION(3),
        A4E_RELATION_SINGLE(1), A4E_OBSERVATION_UNCERTAINTY(1), A4E_UNCERTAINTY_LOWERED(3), A4E_NOTE_MISSING(1),
        A4E_TEXT_TOO_SHORT(1), A4E_MODULE_LANGUAGE(2), A4E_FORBIDDEN_LANGUAGE(2), A4E_NAMES_QUESTIONNAIRE(2),
        A4E_NAMES_HETA(2), A4E_MEASURED_VALUE(2), A4E_NAMES_SOURCE(1), A4E_UNUSED_SOURCES(1), A4E_OVERALL_UNCERTAINTY,
        A4E_TITLE, A4E_NO_MODULES, A4E_STOPPED(1), A4E_AREA_OTHER,
        // the core run
        CORE_NO_A4E, CORE_A4E_NOT_LOCKED, CORE_NOTE(1), CORE_MODULE_NOT_FOUND(3), CORE_HMA(2), CORE_DOMAINS(1),
        CORE_REPORT_NOT_FOUND(3), CORE_ANALYSIS(3), CORE_CLASSIFICATION(2), CORE_NOT_ASSESSABLE(1), CORE_PATTERN(1),
        CORE_COHERENCE(1),
        // A5, points for the professional
        A5_HMA_NAME, A5_HRV_NAME, A5_ALIAS_PATTERN, A5_NO_A4E, A5_CORE_OLDER(2), A5_CORE_NOT_VALID(2),
        A5_COLUMN_PRESENT_WITH, A5_COLUMN_MEASURES, A5_REPORT_NOT_IN_INDEX(2), A5_PERSONAL, A5_HEAD_A1, A5_BASIS(1),
        A5_HEAD_A3, A5_HEAD_OBSERVATIONS, A5_OBSERVATION(5), A5_UNCERTAINTY_NOTE(1), A5_HEAD_INTAKE, A5_HEAD_PRESENT,
        A5_HEAD_CANDIDATES, A5_NO_CANDIDATES, A5_CANDIDATE(3), A5_MEASURES(1), A5_CATEGORY(2), A5_BASIS_REFS(2),
        A5_FLAG_IS_QUESTION(1), A5_FLAG_TOO_LONG(1), A5_FLAG_SAME_ANALYSIS(3), A5_ALREADY_PRESENT(2),
        A5_NOT_A_CANDIDATE(2), A5_LAB_TYPE(3), A5_DUPLICATE_ANALYSIS, A5_UNCERTAINTY_LOWERED(2), A5_TEXT_TOO_SHORT(1),
        A5_FORBIDDEN_LANGUAGE(2), A5_METHOD_LANGUAGE(2), A5_PRONOUN(1), A5_PRONOUN_ZIJ(1), A5_MORE_QUESTIONS(1),
        A5_INTERNAL_REF(1), A5_NAMES_ANALYSIS(2), A5_LAB_QUESTION(1), A5_CONFIRMATION(2), A5_SAME_CONTENT(2),
        A5_STOPPED(1),
        // the final result
        EAP_EXPLANATION, RAP_EXPLANATION, NO_RAP, HMA_TITLE, HRV_TITLE, DOMAIN_LOAD_RECOVERY, DOMAIN_NIGHT,
        DOMAIN_DAY, A5_LABEL, MODULES_NOT_LOCKED(1), A5_OTHER_RUN(5), RUN_BECOMES_INVALID(1);

        final int values;

        Line() {
            this(0);
        }

        Line(int values) {
            this.values = values;
        }
    }

    /** The word lists of the language checks. */
    enum Words {
        A4A_FORBIDDEN, A4A_NOT_DETERMINABLE_REASONS, A4A_OTHER_QUESTIONNAIRES, A4A_SCORE_WORDS, A4B_CAUTION,
        A4B_FORBIDDEN, A4D_CAUTION, A4D_FORBIDDEN, A4E_FORBIDDEN, A4E_MODULE_TERMS, A5_CONFIRMING_WORDS, A5_FORBIDDEN,
        A5_FORBIDDEN_WHOLE, A5_LAB_WORDS, A5_METHOD_TERMS
    }

    /** An HMA anchor's description for the model and the laboratory's pattern name, which stays in the control files. */
    record AnchorText(String description, String source) {
    }

    /** A laboratory analysis: its canonical name and the words that recognise it in a report. */
    record Analysis(String name, List<String> words) {
    }

    private static final Pattern VALUE = Pattern.compile("\\{(\\d)}");
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);

    /**
     * Reads the texts of a release and checks that they are complete: a missing text, or one with other values than the
     * code fills in, would otherwise show only partway through a run.
     *
     * @throws IllegalArgumentException naming what is missing or wrong, never the texts themselves
     */
    static Prompt2Texts parse(String json) {
        Prompt2Texts texts;
        try {
            texts = MAPPER.readValue(json, Prompt2Texts.class);
        } catch (IOException e) {
            // the parser's own message can quote the file, and the texts are confidential
            throw new IllegalArgumentException("cannot be read: it is no JSON, or has a name this server does not know");
        }
        List<String> problems = new ArrayList<>();
        if (texts.lines() == null || texts.words() == null || texts.anchors() == null || texts.analyses() == null) {
            throw new IllegalArgumentException("needs lines, words, anchors and analyses");
        }
        for (Line line : Line.values()) {
            String text = texts.lines().get(line);
            if (text == null || text.isBlank()) {
                problems.add("no text " + line);
            } else if (!valuesOf(text).equals(expectedValues(line.values))) {
                problems.add("text " + line + " must have the values " + expectedValues(line.values));
            }
        }
        if (!isAliasPattern(texts.lines().get(Line.A5_ALIAS_PATTERN))) {
            problems.add("text " + Line.A5_ALIAS_PATTERN + " must be a pattern with two groups");
        }
        Arrays.stream(Words.values()).filter(list -> texts.words().get(list) == null || texts.words().get(list).isEmpty())
                .forEach(list -> problems.add("no words " + list));
        for (String id : Prompt2HmaAnchors.IDS) {
            AnchorText anchor = texts.anchors().get(id);
            int count = Prompt2HmaAnchors.WITH_DEGREE.contains(id) ? 1 : 0;
            if (incomplete(anchor)) {
                problems.add("no anchor " + id);
            } else if (!valuesOf(anchor.description()).equals(expectedValues(count))) {
                problems.add("anchor " + id + " must have the values " + expectedValues(count));
            }
        }
        Prompt2A4d.MODULES.keySet().stream().filter(key -> incomplete(texts.analyses().get(key)))
                .forEach(key -> problems.add("no analysis " + key));
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join(", ", problems));
        }
        return texts;
    }

    /** The number and the other names of an analysis; checked here because A5 is the last step of a run. */
    private static boolean isAliasPattern(String text) {
        try {
            return text != null && Pattern.compile(text).matcher("").groupCount() == 2;
        } catch (PatternSyntaxException e) {
            return false;
        }
    }

    private static boolean incomplete(AnchorText anchor) {
        return anchor == null || anchor.description() == null || anchor.source() == null;
    }

    private static boolean incomplete(Analysis analysis) {
        return analysis == null || analysis.name() == null || analysis.words() == null || analysis.words().isEmpty();
    }

    private static Set<Integer> valuesOf(String text) {
        return VALUE.matcher(text).results().map(m -> Integer.parseInt(m.group(1))).collect(Collectors.toCollection(() -> new TreeSet<>()));
    }

    private static Set<Integer> expectedValues(int count) {
        Set<Integer> values = new TreeSet<>();
        for (int i = 0; i < count; i++) {
            values.add(i);
        }
        return values;
    }

    /** A text with its values filled in. */
    String line(Line name, Object... values) {
        if (values.length != name.values) {
            throw new IllegalArgumentException("Text " + name + " takes " + name.values + " value(s), not " + values.length);
        }
        return fill(lines.get(name), values);
    }

    /** One pass, so that a value with "{0}" in it (client or model text) is not filled in again. */
    private static String fill(String text, Object... values) {
        return VALUE.matcher(text).replaceAll(m -> Matcher.quoteReplacement(String.valueOf(values[Integer.parseInt(m.group(1))])));
    }

    List<String> words(Words list) {
        return words.get(list);
    }

    String anchorDescription(String id, Object... values) {
        return fill(anchors.get(id).description(), values);
    }

    String anchorSource(String id) {
        return anchors.get(id).source();
    }

    Analysis analysis(String docKey) {
        return analyses.get(docKey);
    }
}
