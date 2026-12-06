package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class Prompt1TurnSystemMessageTest {

    private static final String SM_FILE = Prompt1TestFiles.SYSTEM_MESSAGE;
    private static final String DOC18_FILE = Prompt1TestFiles.DOC18;

    @Test
    void turnConfigurationLoadsFromTheClasspath() throws Exception {
        Prompt1TurnConfig config = Prompt1TestFiles.turnConfig();
        assertEquals(20, config.ies().size(), "22.2–22.21 (v09f: IE 22.21 Energy Management)");
        assertEquals(List.of(), config.turns().get("B").files(), "turn B has no model call (v04z)");
        assertEquals(List.of("ie_cell_check.tsv"), config.turns().get("A2v").files(), "the cell check turn (v09i)");
        assertEquals(List.of(0, 6), config.smSections().get("A2v"));
        assertEquals(List.of("a1_selection.tsv", "a1_object.tsv"), config.turns().get("A3").files(), "7.3 by the backend (v09l)");
        assertEquals(List.of("b2_needs.tsv", "b2_coverage.tsv"), config.turns().get("D").files());
        assertEquals(19, config.b2Order().size());
        assertEquals(config.b2Order().size(), config.qScope().size());
        assertEquals(List.of("heta_ref", "canonical_id", "route", "state", "meaning_ids", "link_ids", "gap", "basis"),
                config.headerColumns("heta_cells.tsv"));
        assertTrue(config.commonText().endsWith("No other text.\n"));
        assertTrue(config.cInstructionText().endsWith("RUN DATA\n"));
        assertEquals("C", Prompt1TurnConfig.tableKey("C_22.27"));
    }

    @Test
    void section0LinesThatNoLongerMatchStopTheCut() throws Exception {
        Prompt1TurnConfig config = Prompt1TestFiles.turnConfig();
        String sm = "HEADER\n====\n0. GLOBAL\n====\n- something else\n====\n1. CLIENT\n====\ntext\n";
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Prompt1TurnSystemMessage.forTurn(sm, "A1", config));
        assertTrue(e.getMessage().contains("found 0 times"));
    }

    /**
     * Our SM cut per turn equals the .sm.txt files Jan's backend sent in his run (pg_run31), and every
     * turn prompt ends with our doc 18 part. Runs when KNOWLEDGE_MARKDOWN_DIR (Jan's files) and
     * PROMPT1_REPLAY_DIR (pg_run31) are set; skipped otherwise.
     */
    @Test
    void cutMatchesJansRun() throws Exception {
        Path sources = Prompt1TestFiles.dir("KNOWLEDGE_MARKDOWN_DIR");
        Path replay = Prompt1TestFiles.dir("PROMPT1_REPLAY_DIR");
        Prompt1TurnConfig config = Prompt1TestFiles.turnConfig();
        String sm = Files.readString(sources.resolve(SM_FILE));
        String doc18 = Files.readString(sources.resolve(DOC18_FILE));

        boolean sameSm = Prompt1TestFiles.sameSmAsRun(replay, sm);
        for (String turn : List.of("A1", "A2", "A2v", "A3", "C_22.27", "C_22.65")) {
            Path file = replay.resolve("prompts/" + turn + ".sm.txt");
            if (!Files.exists(file)) {
                continue;  // a run made before the turn existed (A2v: SM v0.151)
            }
            String expected = Files.readString(file);
            String actual = Prompt1TurnSystemMessage.forTurn(sm, turn, config);
            if (sameSm) {
                assertEquals(expected, actual, "SM cut of turn " + turn);
            } else {  // another SM version: the cut must hold the same top-level sections
                assertEquals(sectionTitles(expected), sectionTitles(actual), "SM sections of turn " + turn);
            }
            System.out.printf("SM cut %s: %,d characters (full SM %,d)%s%n", turn, actual.length(), sm.length(),
                    sameSm ? "" : ", sections only (run SM " + Prompt1TestFiles.smVersion(expected) + ")");
        }
        for (String turn : List.of("A1", "A2", "A3")) {
            String prompt = Files.readString(replay.resolve("prompts/" + turn + ".txt"));
            String part = String.join("\n", Prompt1TurnSystemMessage.doc18Part(doc18, turn, config));
            assertTrue(prompt.endsWith(part + "\n"), "doc 18 part of turn " + turn);
        }
    }

    /** The top-level section titles of an SM cut ("0. GLOBAL RULES …", "6. STEP 4 …"): the lines framed by "=====" lines. */
    private static List<String> sectionTitles(String cut) {
        List<String> lines = cut.lines().toList();
        List<String> titles = new java.util.ArrayList<>();
        for (int i = 1; i + 1 < lines.size(); i++) {
            if (lines.get(i - 1).matches("=+") && lines.get(i + 1).matches("=+") && lines.get(i).matches("\\d+\\. .*")) {
                titles.add(lines.get(i));
            }
        }
        return titles;
    }

}
