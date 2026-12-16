package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Jan's Prompt 2 text rules: reading a file, cutting a part of the system message, taking a section by key. */
class Prompt2TextTest {

    private static final String SM = "# SM\nabove\n<!-- DAISY_P2_PART A4a -->\nline 1\n\n  line 2  \n\n"
            + "  <!-- DAISY_P2_PART A4b -->  \nB text\n<!-- DAISY_P2_PART A5 -->\nlast";

    @Test
    void aPartIsTheExactTextUpToTheNextMarker() {
        assertEquals("B text\n", Prompt2Text.part(SM, "A4b"), "an indented marker starts its part (stripped line)");
        assertEquals("last", Prompt2Text.part(SM, "A5"), "the last part runs to the end of the file");
        assertEquals("line 1\n\n  line 2  \n\n  <!-- DAISY_P2_PART A4b -->  \nB text\n", Prompt2Text.part(SM, "A4a"),
                "only a line that starts with the marker ends a part");
        assertEquals(List.of("A4a", "A4b", "A5"), Prompt2Text.partNames(SM));
    }

    @Test
    void anIndentedMarkerDoesNotEndThePartBeforeIt() {
        // p2_client.sm_part: a part starts at the stripped marker line, but ends only at a line starting with the marker
        String sm = "<!-- DAISY_P2_PART A4a -->\na\n <!-- DAISY_P2_PART A4b -->\nb\n";
        assertEquals("a\n <!-- DAISY_P2_PART A4b -->\nb\n", Prompt2Text.part(sm, "A4a"));
    }

    @Test
    void aMissingRepeatedOrEmptyPartIsRefused() {
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Prompt2Text.part(SM, "A4c")).getMessage().contains("missing"));
        String twice = SM + "\n<!-- DAISY_P2_PART A4a -->\nagain\n";
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Prompt2Text.part(twice, "A4a")).getMessage().contains("more than once"));
        String empty = "<!-- DAISY_P2_PART A4a -->\n \n\n<!-- DAISY_P2_PART A4b -->\nb";
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Prompt2Text.part(empty, "A4a")).getMessage().contains("empty"));
    }

    @Test
    void aFileIsReadWithPythonNewlines() {
        assertEquals("a\nb\nc\n", Prompt2Text.read("a\r\nb\rc\n"));
        assertEquals("x\n", Prompt2Text.part(Prompt2Text.read("<!-- DAISY_P2_PART A4a -->\r\nx\r\n"), "A4a"));
    }

    @Test
    void aKeyGivesItsSectionUpToTheNextKeyStripped() {
        String doc = "# 14\nKEY: 14:4.2 | title\n## 4.2 Heading\n\ntext\n\nKEY: 14:4.2A | other\n A text \n"
                + "KEY: 14:9 (x) | last\nend\n";
        assertEquals("## 4.2 Heading\n\ntext", Prompt2Text.docKey(doc, "14:4.2"), "14:4.2 is not 14:4.2A");
        assertEquals("A text", Prompt2Text.docKey(doc, "14:4.2A"), "Unicode spaces are stripped, as in Python");
        assertEquals("end", Prompt2Text.docKey(doc, "14:9 (x)"), "regex characters in a key; the last key runs to the end");
        assertNull(Prompt2Text.docKey(doc, "14:4"));
        assertNull(Prompt2Text.docKey("KEY: 14:1|no space before the bar\n", "14:1"));
        assertEquals("", Prompt2Text.docKey("KEY: 14:1 | empty\nKEY: 14:2 | x\n", "14:1"));
    }

    @Test
    void aDoc07RowIsFoundByAWholeCellAsJanDoes() {
        String doc07 = "intro phq9 text\n| A | phq9 |\n|  **PHQ-9** | **phq9** |  | stemming |\n| x | phq9 | later |\n";
        assertEquals("PHQ-9 | phq9 | stemming", Prompt2Text.doc07Row(doc07, "phq9"),
                "three cells needed, asterisks and empty cells left out, the first row wins");
        assertNull(Prompt2Text.doc07Row(doc07, "phq"), "only a whole cell");
        assertNull(Prompt2Text.doc07Row(doc07, "intro phq9 text"), "a line without bars is one cell");
    }
}
