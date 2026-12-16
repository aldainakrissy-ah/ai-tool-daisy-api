package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Texts.Line;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2TestTexts.TEXTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The texts file of a Prompt 2 release: complete or refused, and no message that quotes a (confidential) text. */
class Prompt2TextsTest {

    private static ObjectNode file() throws IOException {
        return (ObjectNode) new ObjectMapper().readTree(Prompt2TestTexts.JSON);
    }

    private static String problem(String json) {
        return assertThrows(IllegalArgumentException.class, () -> Prompt2Texts.parse(json)).getMessage();
    }

    @Test
    void theValuesAreFilledInOnceAndLiterally() {
        assertEquals("REPAIR (a {1} $1 \\ | b)", TEXTS.line(Line.REPAIR, "a {1} $1 \\", "b"));
        assertEquals("anchor R1 (matig)", TEXTS.anchorDescription("R1", "matig"));
        assertEquals("Text REPAIR takes 2 value(s), not 1",
                assertThrows(IllegalArgumentException.class, () -> TEXTS.line(Line.REPAIR, "a")).getMessage());
    }

    @Test
    void everyMissingOrWrongTextIsNamed() throws IOException {
        ObjectNode file = file();
        ((ObjectNode) file.get("lines")).put("REPAIR", "secret {0}").put("A4E_TITLE", " ").put("A5_ALIAS_PATTERN", "(secret").remove("NO_JSON");
        ((ObjectNode) file.get("words")).putArray("A4B_CAUTION");
        ((ObjectNode) file.get("anchors")).remove("M1");
        ((ObjectNode) file.get("anchors").get("R1")).put("description", "secret");
        ((ObjectNode) file.get("analyses").get("23:5.1")).putArray("words");

        assertEquals("text REPAIR must have the values [0, 1], no text NO_JSON, no text A4E_TITLE, "
                + "text A5_ALIAS_PATTERN must be a pattern with two groups, no words A4B_CAUTION, no anchor M1, "
                + "anchor R1 must have the values [0], no analysis 23:5.1", problem(file.toString()));
    }

    @Test
    void aFileThatCannotBeReadIsNotQuoted() throws IOException {
        ObjectNode file = file();
        ((ObjectNode) file.get("lines")).put("SECRET_NAME", "secret");

        for (String json : new String[]{"{\"lines\": secret", file.toString()}) {
            assertFalse(problem(json).toLowerCase().contains("secret"));
        }
        assertEquals("needs lines, words, anchors and analyses", problem("{}"));
    }
}
