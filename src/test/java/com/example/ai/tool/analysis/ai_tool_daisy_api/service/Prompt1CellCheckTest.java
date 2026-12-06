package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1CellCheck.Cell;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnAnswers.Ingested;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnAnswers.RefusedException;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Turn A2v, the Step 4 cell check (Jan's v09i–v09u), and the v08y Q-row membership, with made-up R5 rows and made-up
 * client lines (no client data). The ingest test needs the turn configuration (PROMPT1_TURNS_CONFIG).
 */
class Prompt1CellCheckTest {

    /** A made-up R5:ELEM block in the mirror's layout: 22.7 A1 = E1 + Q1; A2 = E1 + Q1 + C1. */
    private static final String ELEM_22_7 = "KEY: R5:ELEM:22.7 | IE 22.7 Test | Elements\n"
            + "- 22.7-A1-E1 | element | required | \"starting\" | R4; R7\n"
            + "- 22.7-A1-Q1 | qualifier | required | \"effort\" | R4; R8\n"
            + "- 22.7-A2-E1 | element | required | \"holding\" | R4; R7\n"
            + "- 22.7-A2-Q1 | qualifier | required | \"effort\" | R4; R8\n"
            + "- 22.7-A2-C1 | connection | required | \"through the day\" | R4\n"
            + "- 22.7-M1 | mechanism | not required | \"a field\" | R4\n";
    private static final String ELEM_22_8 = ELEM_22_7.replace("22.7", "22.8");
    private static final String CORE = "ie_ref\tftf_id\tpasses\telement_ids\tmeaning_ids\tbasis";
    private static final String CELLS = "seq\tie_ref\tftf_id\telement_id\tstatus\tmeaning_ids\tlink_ids\tmissing\tbasis\tcounterclaims";
    private static final String PRIORITY = "direction_id\tpriority_status\nFD_001\tdominant\nFD_002\tnon_dominant\nFD_003\tnon_dominant\nFD_004\tnon_dominant\n";

    private Prompt1TurnConfig config;

    @Test
    void theElementRowsGiveRequiredRowsRolesAndPhrases() {
        Prompt1CellCheck.Elements e = Prompt1CellCheck.r5Required(ELEM_22_7, "22.7");
        assertEquals(Map.of("1", List.of("22.7-A1-E1", "22.7-A1-Q1"), "2", List.of("22.7-A2-E1", "22.7-A2-Q1", "22.7-A2-C1")),
                e.required());
        assertArrayEquals(new String[]{"qualifier", "effort"}, e.rows().get("22.7-A1-Q1"));
        assertArrayEquals(new String[]{"connection", "through the day"}, e.rows().get("22.7-A2-C1"));
        assertTrue(Prompt1CellCheck.r5Required(ELEM_22_7, "22.8").rows().isEmpty(), "rows of another IE are left out");
    }

    @Test
    void theDecisiveCellsFollowTheLenientAndStrictRules() {
        String core = CORE + "\n"
                + "22.7\tFTF_001\tyes\t22.7-A1-E1\t—\t—\n"   // dominant, full membership without a connection: strict, both cells
                + "22.7\tFTF_002\tyes\t22.7-A1-E1\t—\t—\n"   // one open cell, but 22.7 is already a candidate (v09j): left out
                + "22.8\tFTF_002\tyes\t22.8-A1-Q1\t—\t—\n"   // one open cell of a non-candidate IE (a Q row names the alternative)
                + "22.7\tFTF_003\tyes\t22.7-A2-E1\t—\t—\n"   // full membership with a connection: lenient, nothing to check
                + "22.8\tFTF_004\tyes\t22.8-A1-E1\t—\t—\n"   // two open cells: no single decisive cell
                + "22.8\tFTF_001\tno\t—\t—\t—\n";
        String cells = CELLS + "\n"
                + "1\t22.7\tFTF_001\t22.7-A1-E1\tS\tM1\t—\t—\tb\t—\n2\t22.7\tFTF_001\t22.7-A1-Q1\tS\tM1\t—\t—\tb\t—\n"
                + "3\t22.7\tFTF_002\t22.7-A1-E1\tS\tM2\t—\t—\tb\t—\n4\t22.7\tFTF_002\t22.7-A1-Q1\tNE\t—\t—\tm\t—\t—\n"
                + "5\t22.8\tFTF_002\t22.8-A1-E1\tS\tM2\t—\t—\tb\t—\n6\t22.8\tFTF_002\t22.8-A1-Q1\tNE\t—\t—\tm\t—\t—\n"
                + "7\t22.7\tFTF_003\t22.7-A2-E1\tS\tM3\t—\t—\tb\t—\n8\t22.7\tFTF_003\t22.7-A2-Q1\tS\tM3\t—\t—\tb\t—\n"
                + "9\t22.7\tFTF_003\t22.7-A2-C1\tS\tM3\t—\t—\tb\t—\n"
                + "10\t22.8\tFTF_004\t22.8-A1-E1\tNE\t—\t—\tm\t—\t—\n11\t22.8\tFTF_004\t22.8-A1-Q1\tNE\t—\t—\tm\t—\t—\n";
        Map<String, String> files = new HashMap<>(Map.of("ie_core_filter.tsv", core, "ie_ftf_cells.tsv", cells, "priority.tsv", PRIORITY));
        List<Cell> targets = Prompt1CellCheck.targets(List.of("22.2", "22.7", "22.8"), files, Map.of("22.7", ELEM_22_7, "22.8", ELEM_22_8));
        assertEquals(List.of(new Cell("22.7", "FTF_001", "22.7-A1-E1"), new Cell("22.7", "FTF_001", "22.7-A1-Q1"),
                new Cell("22.8", "FTF_002", "22.8-A1-Q1")), targets);

        // a repeated ingest keeps the cell set of the ie_cell_check.tsv already written
        files.put("ie_cell_check.tsv", "ie_ref\tftf_id\telement_id\tstatus\n22.8\tFTF_004\t22.8-A1-E1\tNE\n");
        assertEquals(List.of(new Cell("22.8", "FTF_004", "22.8-A1-E1")),
                Prompt1CellCheck.targets(List.of("22.7", "22.8"), files, Map.of()));
    }

    @Test
    void aQRowInTheCoreFilterNamesItsAlternative() {
        // v08y: the core filter may pass on a Q row; before, the server refused it as no element ID
        Prompt1TurnRules.Membership m = Prompt1TurnRules.deriveIeCandidates(List.of("22.7"), Map.of("22.7", ELEM_22_7),
                CORE + "\n22.7\tFTF_001\tyes\t22.7-A1-Q1\t—\t—\n",
                CELLS + "\n1\t22.7\tFTF_001\t22.7-A1-E1\tS\tM1\t—\t—\tb\t—\n2\t22.7\tFTF_001\t22.7-A1-Q1\tS\tM1\t—\t—\tc\t—\n",
                "direction_id\tdecision\nFD_001\tadmitted\n", PRIORITY);
        assertTrue(m.complete(), m.missing().toString());
        assertEquals(List.of(new Prompt1TurnRules.IeCandidate("22.7", List.of("FTF_001"), List.of("FTF_001"), true)), m.candidates());
    }

    @Test
    void theScopeOfAnFtfIsItsMeaningsTheirLinksAndTheOtherEnds() {
        Map<String, Map<String, String>> directions = Prompt1Tsv.byId(
                "direction_id\tmember_ids\tcontext_ids\nFD_001\tM001\tM002\nFD_002\tM009\t—\n", "direction_id");
        List<Map<String, String>> links = Prompt1Tsv.rows("link_id\tfrom_meaning_id\tto_meaning_id\n"
                + "L001\tM003\tM001\nL002\tM002\tM004\nL003\tM005\tM006\n");
        Prompt1CellCheck.Scope scope = Prompt1CellCheck.ftfScope(directions, links, "FTF_001");
        assertEquals(Set.of("M001", "M002", "M003", "M004"), scope.meanings());
        assertEquals(Set.of("L001", "L002"), scope.links());
    }

    @Test
    void aQuoteIsFoundIgnoringCapitalsSpacesAndPunctuation() {
        List<String> texts = List.of("Hoe voelt u zich? Ik ben 's avonds erg moe, vooral na het werk.");
        assertTrue(Prompt1CellCheck.quoteFound("ik ben ‘s avonds ERG moe", texts));
        assertTrue(Prompt1CellCheck.quoteFound("erg moe … na het werk", texts), "parts split at an ellipsis");
        assertTrue(Prompt1CellCheck.quoteFound("erg moe ... na het werk", texts));
        assertFalse(Prompt1CellCheck.quoteFound("erg moe … na het sporten", texts));
        assertFalse(Prompt1CellCheck.quoteFound("—", texts), "a part shorter than three characters counts for nothing");
        assertFalse(Prompt1CellCheck.quoteFound("", texts));

        assertTrue(Prompt1CellCheck.shortAnswer(Map.of("record_type", "question_response", "source_value",
                "{\"question\": \"Heb je klachten?\", \"answer\": \"ja\"}")));
        assertFalse(Prompt1CellCheck.shortAnswer(Map.of("record_type", "question_response", "source_value",
                "{\"question\": \"Wat?\", \"answer\": \"een heel lang antwoord van de cliënt\"}")));
        assertFalse(Prompt1CellCheck.shortAnswer(Map.of("record_type", "structured_field", "source_value", "ja")));
    }

    private Map<String, String> runFiles() {
        Map<String, String> files = new HashMap<>();
        files.put("directions.tsv", "direction_id\tmember_ids\tcontext_ids\nFD_001\tM001\t—\n");
        files.put("meanings.tsv", "meaning_id\tobservation_id\tcarrier_observation_ids\tsource_excerpt\n"
                + "M001\tOBS_001\tOBS_001\terg moe na het sporten\nM009\tOBS_009\tOBS_009\tlopen\n");
        files.put("links.tsv", "link_id\tfrom_meaning_id\tto_meaning_id\tsource_excerpt\n");
        files.put("observations.tsv", "observation_id\trecord_type\tsource_value\n"
                + "OBS_001\tquestion_response\t{\"question\": \"Kunt u zich inspannen?\", \"answer\": \"erg moe na het sporten\"}\n");
        files.put("ie_ftf_cells.tsv", CELLS + "\n1\t22.7\tFTF_001\t22.7-A1-E1\tS\tM001\t—\t—\tsteunt\t—\n"
                + "2\t22.7\tFTF_001\t22.7-A1-Q1\tS\tM001\t—\t—\tinspanning\t—\n3\t22.7\tFTF_002\t22.7-A1-E1\tNE\t—\t—\tx\t—\t—\n");
        return files;
    }

    private static final List<Cell> EXPECTED = List.of(new Cell("22.7", "FTF_001", "22.7-A1-E1"), new Cell("22.7", "FTF_001", "22.7-A1-Q1"));

    @Test
    void theCheckedStatusGoesIntoTheCellsAndAnUnverifiableQuoteBecomesNe() throws Exception {
        config = Prompt1TestFiles.turnConfig();
        String header = config.headers().get("ie_cell_check.tsv");
        String answer = "```ie_cell_check.tsv\n" + header + "\n"
                + "22.7\tFTF_001\t22.7-A1-E1\tS\tM001\t—\tMoe na het sporten\t—\tde cliënt noemt het\t—\n"
                + "22.7\tFTF_001\t22.7-A1-Q1\tS\tM001,M009\t—\tna het hardlopen\t—\tinspanning\n"   // result column left out
                + "22.9\tFTF_001\t22.9-A1-E1\tS\tM001\t—\tx\t—\tx\t—\n```";
        Ingested ingested = Prompt1CellCheck.ingest(config, answer, runFiles(), EXPECTED);

        assertEquals("4", ingested.closeSteps());
        assertEquals(CELLS + "\n1\t22.7\tFTF_001\t22.7-A1-E1\tS\tM001\t—\t—\tde cliënt noemt het\t—\n"
                + "2\t22.7\tFTF_001\t22.7-A1-Q1\tNE\t—\t—\tgeen controleerbare cliënttegenhanger (citaat niet in de genoemde fragmenten)\t—\t—\n"
                + "3\t22.7\tFTF_002\t22.7-A1-E1\tNE\t—\t—\tx\t—\t—\n", ingested.files().get(0).content());
        assertEquals(header + "\n22.7\tFTF_001\t22.7-A1-E1\tS\tM001\t—\tMoe na het sporten\t—\tde cliënt noemt het\tbevestigd\n"
                + "22.7\tFTF_001\t22.7-A1-Q1\tNE\tM001,M009\t—\tna het hardlopen\tgeen controleerbare cliënttegenhanger "
                + "(citaat niet in de genoemde fragmenten)\tinspanning\tgewijzigd S→NE (citaat: citaat niet in de genoemde fragmenten)\n",
                ingested.files().get(1).content());
        assertEquals(List.of("celtoets: 2 beslissende cel(len) getoetst, 1 gewijzigd: 22.7 × FTF_001 × 22.7-A1-Q1 S→NE",
                "citaat niet gevonden, NE: 22.7 × FTF_001 × 22.7-A1-Q1 (citaat niet in de genoemde fragmenten)",
                "regels buiten de lijst genegeerd: 22.9×FTF_001×22.9-A1-E1"), ingested.notes());
    }

    @Test
    void aMeaningOutsideTheFtfOrAMissingQuoteMakesTheCellNe() throws Exception {
        config = Prompt1TestFiles.turnConfig();
        String header = config.headers().get("ie_cell_check.tsv");
        String answer = "```ie_cell_check.tsv\n" + header + "\n"
                + "22.7\tFTF_001\t22.7-A1-E1\tS\tM009\t—\tlopen\t—\tb\t—\n"
                + "22.7\tFTF_001\t22.7-A1-Q1\tC\tM001\t—\t—\t—\tb\t—\n```";
        Ingested ingested = Prompt1CellCheck.ingest(config, answer, runFiles(), EXPECTED);
        assertTrue(ingested.notes().get(1).contains("22.7-A1-E1 (geen betekenis van deze FTF genoemd)"), ingested.notes().toString());
        assertTrue(ingested.notes().get(1).contains("22.7-A1-Q1 (geen citaat)"), ingested.notes().toString());
    }

    @Test
    void anAnswerWithoutAllCellsOrWithAWrongStatusIsRefused() throws Exception {
        config = Prompt1TestFiles.turnConfig();
        String header = config.headers().get("ie_cell_check.tsv");
        RefusedException lost = assertThrows(RefusedException.class, () -> Prompt1CellCheck.ingest(config,
                "```ie_cell_check.tsv\n" + header + "\n22.7\tFTF_001\t22.7-A1-E1\tS\tM001\t—\tmoe\t—\tb\t—\n```", runFiles(), EXPECTED));
        assertTrue(lost.getMessage().startsWith("ie_cell_check.tsv: no row for the cell(s) 22.7 × FTF_001 × 22.7-A1-Q1"), lost.getMessage());
        RefusedException status = assertThrows(RefusedException.class, () -> Prompt1CellCheck.ingest(config,
                "```ie_cell_check.tsv\n" + header + "\n22.7\tFTF_001\t22.7-A1-E1\tPART\tM001\t—\tmoe\t—\tb\t—\n```", runFiles(), EXPECTED));
        assertTrue(status.getMessage().contains("status 'PART' (use S, NE or C)"), status.getMessage());
        assertThrows(RefusedException.class, () -> Prompt1CellCheck.ingest(config, "no block", runFiles(), EXPECTED));
    }

    @Test
    void withoutDecisiveCellsTheBackendAnswersAndNothingChanges() throws Exception {
        config = Prompt1TestFiles.turnConfig();
        Map<String, String> files = runFiles();
        Ingested ingested = Prompt1CellCheck.ingest(config, Prompt1CellCheck.backendAnswer(config), files, List.of());
        assertEquals(files.get("ie_ftf_cells.tsv"), ingested.files().get(0).content());
        assertEquals(config.headers().get("ie_cell_check.tsv") + "\n", ingested.files().get(1).content());
        assertEquals(List.of("celtoets: 0 beslissende cel(len) getoetst, 0 gewijzigd"), ingested.notes());
    }
}
