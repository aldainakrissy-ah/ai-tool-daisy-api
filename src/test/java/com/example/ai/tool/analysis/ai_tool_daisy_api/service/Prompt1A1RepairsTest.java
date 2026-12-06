package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Jan's fixed A1 rules of backend v08a–v09q (no judgement), with made-up rows (no client data). */
class Prompt1A1RepairsTest {

    private static final String LINKS = "link_id\tfrom_meaning_id\tto_meaning_id\trelation_type\tobservation_id\tsource_excerpt\tscope";

    @Test
    void aLinkFromSeveralMeaningsIsSplitAndADutchScopeIsRead() {
        // v09y: the two link-format slips of our live run 47522c07 (L008 from "M069,M070"; L007 scope "Vraagstructuur")
        Map<String, String> blocks = new HashMap<>();
        blocks.put("meanings.tsv", "meaning_id\tobservation_id\nM067\tOBS_059\nM068\tOBS_060\nM069\tOBS_061\nM070\tOBS_061\n"
                + "M071\tOBS_062\n");
        blocks.put("links.tsv", LINKS + "\n"
                + "L007\tM068\tM067\tqualifies\tOBS_060\tZo ja, in welke mate?\tVraagstructuur: mate.\n"
                + "L008\tM069, M070\tM067\tqualifies\tOBS_061\timpact\tquestion_structure: impact.\n"
                + "L009\tM069,M071\tM067\tqualifies\tOBS_061\tx\tquestion_structure: verloop.\n"
                + "L012\tM071\tM067\tqualifies\tOBS_062\ty\tlocal\n");
        List<String> notes = Prompt1A1Repairs.repairLinkFormat(blocks, LINKS);
        assertEquals(LINKS + "\n"
                + "L007\tM068\tM067\tqualifies\tOBS_060\tZo ja, in welke mate?\tquestion_structure: mate.\n"
                + "L008\tM069\tM067\tqualifies\tOBS_061\timpact\tquestion_structure: impact.\n"
                + "L013\tM070\tM067\tqualifies\tOBS_061\timpact\tquestion_structure: impact.\n"
                + "L009\tM069,M071\tM067\tqualifies\tOBS_061\tx\tquestion_structure: verloop.\n"
                + "L012\tM071\tM067\tqualifies\tOBS_062\ty\tlocal\n", blocks.get("links.tsv"),
                "the first part keeps its ID, the next gets the next free number; L009 (M071 belongs to another observation) "
                        + "stays for the check to refuse");
        assertEquals(List.of("link met meerdere from_meaning_id's gesplitst in één link per betekenis (backend): L008 (2 betekenissen)",
                "scope 'vraagstructuur' gelezen als question_structure (backend): L007"), notes);

        Map<String, String> clean = new HashMap<>(Map.of("meanings.tsv", "meaning_id\tobservation_id\nM001\tOBS_001\n",
                "links.tsv", LINKS + "\nL001\tM001\tM001\tqualifies\tOBS_001\tx\tquestion_structure\n"));
        assertEquals(List.of(), Prompt1A1Repairs.repairLinkFormat(clean, LINKS));
        assertEquals(LINKS + "\nL001\tM001\tM001\tqualifies\tOBS_001\tx\tquestion_structure\n", clean.get("links.tsv"), "unchanged");
    }

    @Test
    void aDuplicateGroupingRowIsDroppedAndTheMemberRowKept() {
        Map<String, String> blocks = new HashMap<>();
        blocks.put("grouping.tsv", "direction_id\tmeaning_id\tdecision\tground\tlink_ids\tbasis\n"
                + "FD_001\tM001\tcontext\t—\t—\tx\nFD_001\tM002\tmember\tsame_functioning\t—\ty\n"
                + "FD_001\tM001\tmember\tsame_functioning\t—\tz\nFD_001\tM002\tcontext\t—\t—\tw\n");
        List<String> notes = Prompt1A1Repairs.dedupeGrouping(blocks);
        assertEquals("direction_id\tmeaning_id\tdecision\tground\tlink_ids\tbasis\n"
                + "FD_001\tM001\tmember\tsame_functioning\t—\tz\nFD_001\tM002\tmember\tsame_functioning\t—\ty\n",
                blocks.get("grouping.tsv"), "the member row takes the first row's place; a later non-member duplicate goes");
        assertEquals(List.of("grouping.tsv: dubbele regel per richting × betekenis samengevoegd (member blijft): "
                + "FD_001×M001, FD_001×M002"), notes);

        Map<String, String> clean = new HashMap<>(Map.of("grouping.tsv", "direction_id\tmeaning_id\tdecision\nFD_001\tM001\tmember\n"));
        assertEquals(List.of(), Prompt1A1Repairs.dedupeGrouping(clean));
        assertEquals("direction_id\tmeaning_id\tdecision\nFD_001\tM001\tmember\n", clean.get("grouping.tsv"), "unchanged");
    }

    @Test
    void theFixedA1ColumnsAreWrittenByTheBackend() {
        Map<String, String> blocks = new HashMap<>();
        blocks.put("directions.tsv", "direction_id\tidentity\tbasis_type\tmember_ids\n"
                + "FD_001\ta\tsame_functioning\tM001\nFD_002\tb\t—\tM002,M003\nFD_003\tc\tsource_continuity\tM004,M005\n");
        blocks.put("grouping.tsv", "direction_id\tmeaning_id\tdecision\tground\n"
                + "FD_001\tM001\tmember\tsingle_contribution\n"
                + "FD_002\tM002\tmember\tsame_functioning\nFD_002\tM003\tmember\tsingle_contribution\n"
                + "FD_003\tM004\tmember\tsame_functioning\nFD_003\tM005\tmember\tsource_continuity\n");
        blocks.put("cts_admission.tsv", "direction_id\tdecision\tfunction_basis\nFD_001\tadmitted\t—\nFD_002\tadmitted\tM009\n");
        blocks.put("priority.tsv", "direction_id\tpriority_status\tcanon_locators\nFD_001\tdominant\t—\n");
        List<String> notes = Prompt1A1Repairs.fillA1Fixed(blocks);

        assertEquals("direction_id\tdecision\tfunction_basis\nFD_001\tadmitted\tM001\nFD_002\tadmitted\tM002,M003",
                blocks.get("cts_admission.tsv"), "function_basis = the member_ids");
        assertEquals("direction_id\tpriority_status\tcanon_locators\nFD_001\tdominant\t02:B.55.1,02:B.55.2,03:1.138,03:1.338",
                blocks.get("priority.tsv"), "canon_locators = the Step 2 keys");
        assertEquals("direction_id\tidentity\tbasis_type\tmember_ids\n"
                + "FD_001\ta\tsingle_contribution\tM001\nFD_002\tb\tsame_functioning\tM002,M003\n"
                + "FD_003\tc\tsource_continuity\tM004,M005", blocks.get("directions.tsv"),
                "one member → single_contribution; one other ground → that ground; two grounds → left as written");
        // a "—" that is filled gives no note (so none for canon_locators here); a filled-in value that is replaced does
        assertEquals(List.of("function_basis gelijkgemaakt aan de leden: FD_002", "basis_type afgeleid uit de groepering: FD_001"),
                notes);
    }

    @Test
    void theComplaintThreadLinksAreCompleted() {
        String observations = "observation_id\trecord_type\tsource_value\n"
                + "OBS_001\tquestion_response\t{\"question\": \"Welke klacht?\", \"answer\": \"Hoofdpijn in de ochtend\"}\n"
                + "OBS_002\tquestion_response\t{\"question\": \"Sinds wanneer heeft u deze klachten?\", \"answer\": \"sinds 2019\"}\n"
                + "OBS_003\tquestion_response\t{\"question\": \"Hoe ernstig?\", \"answer\": \"de hoofdpijnaanvallen zijn fors\"}\n"
                + "OBS_004\tquestion_response\t{\"question\": \"Anders?\", \"answer\": \"mijn klachten nemen toe\"}\n";
        Map<String, String> blocks = new HashMap<>();
        blocks.put("complaint_thread.tsv", "anchor_meaning_id\tname_quote\tanchor_quote\tobservation_ids\n"
                + "M001\thoofdpijn\tHoofdpijn in de ochtend\tOBS_002,OBS_003,OBS_004\n");
        blocks.put("meanings.tsv", "meaning_id\tobservation_id\tsource_excerpt\n"
                + "M001\tOBS_001\tHoofdpijn in de ochtend\nM002\tOBS_002\tsinds 2019\n"
                + "M003\tOBS_003\tde hoofdpijnaanvallen zijn fors\nM004\tOBS_004\tmijn klachten nemen toe\n");
        blocks.put("links.tsv", LINKS + "\nL007\tM004\tM001\tqualifies\tOBS_004\tmijn klachten\tcomplaint_thread\n");
        List<String> notes = Prompt1A1Repairs.completeThreadLinks(blocks, observations, LINKS);

        // M002 ("sinds 2019") does not speak of the complaint; M003 does by the complaint's own name (hoofdpijn…);
        // M004 already has its thread link
        assertEquals(LINKS + "\nL007\tM004\tM001\tqualifies\tOBS_004\tmijn klachten\tcomplaint_thread\n"
                + "L008\tM003\tM001\tqualifies\tOBS_003\tde hoofdpijnaanvallen zijn fors\tcomplaint_thread\n", blocks.get("links.tsv"));
        assertEquals(List.of("klachtdraad: ontbrekende link(s) door de backend aangevuld: L008 M003→M001"), notes);
    }

    @Test
    void aThreadLinkQuotesDeKlachtenFromTheObservation() {
        String observations = "observation_id\trecord_type\tsource_value\n"
                + "OBS_002\tquestion_response\t{\"question\": \"Wat doet u als de klachten opkomen?\", \"answer\": \"rusten, de last is groot\"}\n";
        Map<String, String> blocks = new HashMap<>();
        blocks.put("complaint_thread.tsv", "anchor_meaning_id\tname_quote\tanchor_quote\tobservation_ids\nM001\tmoeheid\tmoe\tOBS_002\n");
        blocks.put("meanings.tsv", "meaning_id\tobservation_id\tsource_excerpt\nM002\tOBS_002\tde last is groot\n");
        blocks.put("links.tsv", LINKS + "\n");
        Prompt1A1Repairs.completeThreadLinks(blocks, observations, LINKS);
        assertTrue(blocks.get("links.tsv").contains("L001\tM002\tM001\tqualifies\tOBS_002\tde klachten\tcomplaint_thread"),
                blocks.get("links.tsv"));
        // no thread rows: nothing changes
        Map<String, String> none = new HashMap<>(Map.of("complaint_thread.tsv", "anchor_meaning_id\tname_quote\tanchor_quote\tobservation_ids\n",
                "links.tsv", LINKS + "\n"));
        assertEquals(List.of(), Prompt1A1Repairs.completeThreadLinks(none, observations, LINKS));
    }

    @Test
    void contextOfADominantDirectionNeedsAConnectionAlsoThroughAChain() {
        Map<String, String> blocks = new HashMap<>();
        blocks.put("meanings.tsv", "meaning_id\tobservation_id\nM001\tOBS_001\nM002\tOBS_001\nM003\tOBS_002\nM004\tOBS_003\n"
                + "M005\tOBS_004\nM006\tOBS_002\nM007\tOBS_005\n");
        blocks.put("directions.tsv", "direction_id\tmember_ids\tcontext_ids\nFD_001\tM001\tM002,M003,M004,M006,M007\nFD_002\tM005\tM003\n");
        blocks.put("priority.tsv", "direction_id\tpriority_status\tcontext_meaning_ids\nFD_001\tdominant\tM005\nFD_002\tnon_dominant\t—\n");
        blocks.put("links.tsv", "link_id\tfrom_meaning_id\tto_meaning_id\nL001\tM003\tM001\nL002\tM007\tM006\nL003\tM004\tM004\n");
        // M002 shares the member's observation, M003 links to the member; v09g: M006 shares M003's observation and M007
        // links to M006 (a chain); M004 (only a link to itself) and M005 are not connected. FD_002 is not dominant.
        assertEquals(List.of("FD_001: M004", "FD_001: M005"), Prompt1A1Repairs.unconnectedDominantContext(blocks));

        List<String> notes = Prompt1A1Repairs.dropUnconnectedDominantContext(blocks);
        assertEquals("direction_id\tmember_ids\tcontext_ids\nFD_001\tM001\tM002,M003,M006,M007\nFD_002\tM005\tM003\n",
                blocks.get("directions.tsv"));
        assertEquals("direction_id\tpriority_status\tcontext_meaning_ids\nFD_001\tdominant\t—\nFD_002\tnon_dominant\t—\n",
                blocks.get("priority.tsv"));
        assertEquals(List.of("context zonder vastgestelde verbinding uit een dominante richting gehaald: FD_001: M004; FD_001: M005"), notes);
        assertEquals(List.of(), Prompt1A1Repairs.unconnectedDominantContext(blocks));
        assertTrue(blocks.get("meanings.tsv").contains("M004"), "the meaning itself stays");
    }

    @Test
    void oneGarbledWordIsRestoredFromTheSource() {
        // Jan's p2_run03: 'matieve' for 'matige'
        List<String> texts = List.of("Ik heb matige klachten, vooral 's avonds.");
        assertEquals("matige klachten", Prompt1A1Repairs.fixGarbled("matieve klachten", texts));
        assertEquals("matige klachten", Prompt1A1Repairs.fixGarbled("matige klachten", texts), "already literal");
        assertEquals("heftige klachten", Prompt1A1Repairs.fixGarbled("heftige klachten", texts), "differing beginning");
        assertEquals("matieve pijn", Prompt1A1Repairs.fixGarbled("matieve pijn", texts), "two differing words");
        assertEquals("matige klachten", Prompt1A1Repairs.fixGarbled("matieve klachten",
                List.of("matige klachten en matige klachten")), "the same span twice counts once");
        assertEquals("matieve klachten", Prompt1A1Repairs.fixGarbled("matieve klachten",
                List.of("matige klachten", "matigde klachten")), "two different spans qualify: unchanged");
    }

    @Test
    void similarityIsDifflibsRatio() {
        // values of Python's difflib.SequenceMatcher(None, a, b).ratio()
        assertEquals(0.75, Prompt1A1Repairs.similarity("abcd", "bcde"), 1e-9);
        assertEquals(10.0 / 13, Prompt1A1Repairs.similarity("matige", "matieve"), 1e-9);
        assertEquals(0.0, Prompt1A1Repairs.similarity("abc", "xyz"), 1e-9);
        assertEquals(1.0, Prompt1A1Repairs.similarity("", ""), 1e-9);
    }

    @Test
    void theFullTextOfAnObservationIsQuestionAndAnswer() {
        assertEquals("Sinds wanneer? 2019", Prompt1TurnInventory.fullText(Map.of("source_value", "{\"question\": \"Sinds wanneer?\", \"answer\": \"2019\"}")));
        assertEquals("Score? 4", Prompt1TurnInventory.fullText(Map.of("source_value", "{\"question\": \"Score?\", \"answer\": 4}")));
        assertEquals("Leeg?", Prompt1TurnInventory.fullText(Map.of("source_value", "{\"question\": \"Leeg?\", \"answer\": \"\"}")));
        assertEquals("Klaas", Prompt1TurnInventory.fullText(Map.of("source_value", "Klaas")));
        assertEquals("12", Prompt1TurnInventory.fullText(Map.of("source_value", "12")), "JSON but not an object");
    }
}
