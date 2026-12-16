package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Words;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Made-up release texts for the unit tests: every text is its own name with its values ("A4D_ROLE (x)"), so a test
 * checks which text is given with which values and no wording of Jan's is in the repository. The replay tests use his
 * own texts (PROMPT2_TEXTS).
 */
final class Prompt2TestTexts {

    /** Texts the code searches for or reads documents with: those need a usable value. */
    private static final Map<Line, String> MEANINGFUL = Map.of(
            Line.NOT_DETERMINABLE, "geen oordeel",
            Line.A5_ALIAS_PATTERN, "Nr (\\d+) heet ook ([^.\\n]+)",
            Line.A5_COLUMN_PRESENT_WITH, "telt mee bij",
            Line.A5_COLUMN_MEASURES, "meting van",
            Line.A5_HMA_NAME, "Haartest",
            Line.A5_HRV_NAME, "Harttest");

    private static final Map<Words, List<String>> WORDS = new EnumMap<>(Words.class);
    private static final Map<String, List<String>> ANALYSIS_WORDS = Map.of("23:5.3", List.of("stress"), "23:5.2", List.of("cortisol"),
            "23:5.4", List.of("combi"), "23:5.5", List.of("maagzuur"), "23:5.8", List.of("jodium"));

    static {
        WORDS.put(Words.A4A_FORBIDDEN, List.of("rood", "geel", "heta"));
        WORDS.put(Words.A4A_SCORE_WORDS, List.of("puntental"));
        WORDS.put(Words.A4A_OTHER_QUESTIONNAIRES, List.of("psqi", "fss"));
        WORDS.put(Words.A4A_NOT_DETERMINABLE_REASONS, List.of("omdat"));
        WORDS.put(Words.A4B_FORBIDDEN, List.of("rood"));
        WORDS.put(Words.A4B_CAUTION, List.of("geel"));
        WORDS.put(Words.A4D_FORBIDDEN, List.of("rood"));
        WORDS.put(Words.A4D_CAUTION, List.of("geel"));
        WORDS.put(Words.A4E_MODULE_TERMS, List.of("geremd", "overdrive", "rap", "index", "a4d"));
        WORDS.put(Words.A4E_FORBIDDEN, List.of("rood"));
        WORDS.put(Words.A5_FORBIDDEN, List.of("rood"));
        WORDS.put(Words.A5_FORBIDDEN_WHOLE, List.of("geel"));
        WORDS.put(Words.A5_METHOD_TERMS, List.of("hip"));
        WORDS.put(Words.A5_LAB_WORDS, List.of("laboratorium"));
        WORDS.put(Words.A5_CONFIRMING_WORDS, List.of("blauw"));
    }

    static final String JSON = json();
    static final Prompt2Texts TEXTS = Prompt2Texts.parse(JSON);

    private Prompt2TestTexts() {
    }

    private static String json() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode root = mapper.createObjectNode();
        ObjectNode lines = root.putObject("lines");
        for (Line line : Line.values()) {
            lines.put(line.name(), MEANINGFUL.getOrDefault(line, line.name() + values(line.values)));
        }
        root.set("words", mapper.valueToTree(WORDS));
        ObjectNode anchors = root.putObject("anchors");
        Prompt2HmaAnchors.IDS.forEach(id -> anchors.putObject(id)
                .put("description", "anchor " + id + (Prompt2HmaAnchors.WITH_DEGREE.contains(id) ? values(1) : ""))
                .put("source", "pattern " + id));
        ObjectNode analyses = root.putObject("analyses");
        Prompt2A4d.MODULES.forEach((key, module) -> analyses.putObject(key).put("name", "Analysis " + key)
                .set("words", mapper.valueToTree(ANALYSIS_WORDS.getOrDefault(key, List.of("word of " + key)))));
        try {
            return mapper.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** " ({0} | {1})" for two values. */
    private static String values(int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append(i == 0 ? " ({" : " | {").append(i).append('}');
        }
        return count == 0 ? "" : text.append(')').toString();
    }
}
