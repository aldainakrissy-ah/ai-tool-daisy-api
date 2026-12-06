package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnAnswers.RefusedException;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** SM Step 5 by the backend (Jan's v09l–v09t: 7.2A object coverage, 7.2E grounds, 7.3), with made-up rows. */
class Prompt1SelectionTest {

    private static final List<String> IES = IntStream.rangeClosed(2, 21).mapToObj(i -> "22." + i).toList();
    private static final Map<String, String> HEADERS = Map.of("a1_selection.tsv", "step\tie_ref\tfinding\tbasis",
            "a1_object.tsv", "ftf_id\tie_ref\trole\tbasis");
    private static final String CANDIDATES = "ie_ref\trepresented_ftf_ids\trepresented_dominant_ftf_ids\tprimary_eligible\n";
    private static final String MEMBERSHIP = "ie_ref\tftf_id\talt_id\tdominant\tmembership_basis\n";
    private static final String GROUNDS = "direction_id\tG1\tG2\tG3\tG4\tseverity\tduration\timpact\twish\tnote\n";

    private static Map<String, String> blocks(String selection, String objects) {
        Map<String, String> blocks = new HashMap<>();
        blocks.put("a1_selection.tsv", HEADERS.get("a1_selection.tsv") + "\n" + selection);
        blocks.put("a1_object.tsv", HEADERS.get("a1_object.tsv") + "\n" + objects);
        return blocks;
    }

    private static List<String> run(Map<String, String> blocks, Map<String, String> files) {
        List<String> notes = new ArrayList<>(Prompt1Selection.backendPrimary(blocks, files, IES));
        notes.addAll(Prompt1Selection.backendSecondary(blocks, files, IES, HEADERS));
        return notes;
    }

    @Test
    void anOccasionCandidateLosesThePrimaryAndBecomesRedundant() {
        // 7.2A (v09r): 22.7 represents the one dominant FTF only as occasion, 22.3 as object → 22.3 is primary;
        // 7.3: 22.7 and 22.12 are occasion where 22.3 is object → redundant
        Map<String, String> files = Map.of(
                "a1_ie_candidates.tsv", CANDIDATES + "22.3\tFTF_001,FTF_002\tFTF_001\tyes\n22.7\tFTF_001\tFTF_001\tyes\n22.12\tFTF_002\t—\tno\n",
                "ie_membership.tsv", MEMBERSHIP + "22.3\tFTF_001\tA1\tyes\tb\n22.3\tFTF_002\tA2\tno\tb\n22.7\tFTF_001\tA1\tyes\tb\n"
                        + "22.12\tFTF_002\tA1\tno\tb\n",
                "priority_grounds.tsv", GROUNDS);
        Map<String, String> blocks = blocks("7.1\t—\tprimary_eligible\tb\n7.2B\t22.7\tchosen\tb\n7.2D\t22.7\tprimary\tb\n",
                "FTF_001\t22.3\tobject\tneemt het als object\nFTF_001\t22.7\toccasion\taanleiding\n"
                        + "FTF_002\t22.12\toccasion\taanleiding\nFTF_002\t22.3\tobject\tobject\n");
        List<String> notes = run(blocks, files);

        assertEquals("step\tie_ref\tfinding\tbasis\n7.1\t—\tprimary_eligible\tb\n"
                + "7.2A\t22.3\tobject_coverage\tobject-dekking kern-FTF: FTF_001\n"
                + "7.2A\t22.7\tstrict_subset\tobject-dekking kern-FTF: geen; alleen aanleiding bij FTF_001\n"
                + "7.2D\t22.3\tprimary\t7.2A/E door de backend (SM v0.156): 22.3 heeft de sterkste object-dekking van de kern-FTF('s) "
                + "(FTF_001); de keuze van het model (22.7) is gecorrigeerd.\n"
                + "7.3\t22.7\tredundant\tFTF_001: object bij 22.3; bij 22.7 alleen aanleiding\n"
                + "7.3\t22.12\tredundant\tFTF_002: object bij 22.3; bij 22.12 alleen aanleiding", blocks.get("a1_selection.tsv"));
        assertEquals("ftf_id\tie_ref\trole\tbasis\nFTF_001\t22.3\tobject\tneemt het als object\nFTF_001\t22.7\toccasion\taanleiding\n"
                + "FTF_002\t22.3\tobject\tobject\nFTF_002\t22.12\toccasion\taanleiding", blocks.get("a1_object.tsv"), "in the order of the pairs");
        assertEquals(List.of("7.2A/E door de backend: primair 22.3 in plaats van 22.7", "7.3 door de backend: 22.7 redundant, 22.12 redundant"),
                notes);
    }

    @Test
    void differentCoreFtfsAreComparedByTheirGrounds() {
        // three equally strong dominant FTFs (all core); 22.3 covers FTF_001 + FTF_002 (G1, G2, G4), 22.7 FTF_003 (G1, G4):
        // 7.2E, step 1 → 22.3; 22.7 keeps an own FTF → secondary
        Map<String, String> files = Map.of(
                "a1_ie_candidates.tsv", CANDIDATES + "22.3\tFTF_001,FTF_002\tFTF_001,FTF_002\tyes\n22.7\tFTF_003\tFTF_003\tyes\n",
                "ie_membership.tsv", MEMBERSHIP + "22.3\tFTF_001\tA1\tyes\tb\n22.3\tFTF_002\tA1\tyes\tb\n22.7\tFTF_003\tA1\tyes\tb\n",
                "priority_grounds.tsv", GROUNDS + "FD_001\tM1\t—\t—\tM1\tmatig\t—\t—\t—\t—\nFD_002\t—\tM2\t—\tM2\tmatig\t—\t—\t—\t—\n"
                        + "FD_003\tM3\t—\t—\tM3\tmatig\t—\t—\t—\t—\n");
        Map<String, String> blocks = blocks("7.2D\t22.7\tprimary\tb\n", "");
        List<String> notes = run(blocks, files);

        assertEquals("step\tie_ref\tfinding\tbasis\n"
                + "7.2A\t22.3\tobject_coverage\tobject-dekking kern-FTF: FTF_001, FTF_002\n"
                + "7.2A\t22.7\tobject_coverage\tobject-dekking kern-FTF: FTF_003\n"
                + "7.2E\t22.3\tstronger_grounds\tFTF_001, FTF_002: G1, G2, G4; stap 1: ernst matig, duur geen, impact geen (cluster 0:FD_001+0:FD_002)\n"
                + "7.2E\t22.7\tweaker_grounds\tFTF_003: G1, G4; stap 1: ernst matig, duur geen, impact geen\n"
                + "7.2D\t22.3\tprimary\t7.2A/E door de backend (SM v0.156): 22.3 heeft de sterkste object-dekking van de kern-FTF('s) "
                + "(FTF_001, FTF_002); de keuze van het model (22.7) is gecorrigeerd.\n"
                + "7.3\t22.7\tsecondary\teigen verbinding: FTF_003 (geen andere kandidaat)", blocks.get("a1_selection.tsv"));
        assertEquals("7.2A/E door de backend: primair 22.3 in plaats van 22.7", notes.get(0));
    }

    @Test
    void theCoreIsTheDominantFtfWithTheStrongestOwnGrounds() {
        // v09t: FTF_002 has G3 + G4 against FTF_001's G4 alone → core FTF_002; FTF_001 is a consequence (context only)
        Prompt1Selection.Core core = Prompt1Selection.dominantCore(Map.of("22.3", List.of("FTF_001"), "22.7", List.of("FTF_002")),
                GROUNDS + "FD_001\t—\t—\t—\tM1\tbehoorlijk\t—\t—\t—\t—\nFD_002\t—\t—\tM2\tM2\tmatig\tlang\t—\t—\t—\n");
        assertEquals(List.of("FTF_001", "FTF_002"), core.all());
        assertEquals(List.of("FTF_002"), core.core());
        Map<String, String> files = Map.of(
                "a1_ie_candidates.tsv", CANDIDATES + "22.3\tFTF_001\tFTF_001\tyes\n22.7\tFTF_002\tFTF_002\tyes\n",
                "ie_membership.tsv", MEMBERSHIP + "22.3\tFTF_001\tA1\tyes\tb\n22.7\tFTF_002\tA1\tyes\tb\n",
                "priority_grounds.tsv", GROUNDS + "FD_001\t—\t—\t—\tM1\tbehoorlijk\t—\t—\t—\t—\nFD_002\t—\t—\tM2\tM2\tmatig\tlang\t—\t—\t—\n");
        Map<String, String> blocks = blocks("7.2D\t22.3\tprimary\tb\n", "");
        run(blocks, files);
        assertTrue(blocks.get("a1_selection.tsv").contains("7.2A\t22.3\tstrict_subset\tobject-dekking kern-FTF: geen (kern: FTF_002)\n"),
                blocks.get("a1_selection.tsv"));
        assertTrue(blocks.get("a1_selection.tsv").contains("7.2D\t22.7\tprimary\t"), blocks.get("a1_selection.tsv"));
    }

    @Test
    void theModelsChoiceStandsAmongEqualCandidatesAndIsRefusedOutsideThem() {
        Map<String, String> files = Map.of(
                "a1_ie_candidates.tsv", CANDIDATES + "22.3\tFTF_001\tFTF_001\tyes\n22.7\tFTF_001\tFTF_001\tyes\n",
                "ie_membership.tsv", MEMBERSHIP + "22.3\tFTF_001\tA1\tyes\tb\n22.7\tFTF_001\tA1\tyes\tb\n",
                "priority_grounds.tsv", GROUNDS);
        String objects = "FTF_001\t22.3\tobject\ta\nFTF_001\t22.7\tobject\tb\n";
        Map<String, String> blocks = blocks("7.1\t—\tx\tb\n7.2B\t22.7\tchosen\tb\n7.2D\t22.7\tprimary\tb\n", objects);
        List<String> notes = run(blocks, files);
        assertEquals("step\tie_ref\tfinding\tbasis\n7.1\t—\tx\tb\n"
                + "7.2A\t22.3\tobject_coverage\tobject-dekking kern-FTF: FTF_001\n7.2A\t22.7\tobject_coverage\tobject-dekking kern-FTF: FTF_001\n"
                + "7.2B\t22.7\tchosen\tb\n7.2D\t22.7\tprimary\tb\n7.3\t22.3\tsecondary\tFTF_001: object (a)", blocks.get("a1_selection.tsv"));
        assertEquals(List.of("7.2A/E door de backend: 22.7 blijft primair (gelijk met 22.3; 7.2B van het model)",
                "7.3 door de backend: 22.3 secondary"), notes);

        RefusedException e = assertThrows(RefusedException.class,
                () -> run(blocks("7.2D\t22.9\tprimary\tb\n", objects), files));
        assertEquals("a1_selection.tsv (SM v0.156, 7.2A/E): the primary must be one of 22.3, 22.7 (object coverage: "
                + "22.3: FTF_001; 22.7: FTF_001). Choose among them by 7.2B and write the 7.2D row again.", e.getMessage());
    }

    @Test
    void everySharedPairNeedsOneObjectOrOccasionRow() {
        Map<String, String> files = Map.of(
                "a1_ie_candidates.tsv", CANDIDATES + "22.3\tFTF_001\tFTF_001\tyes\n22.7\tFTF_001\t—\tno\n",
                "ie_membership.tsv", MEMBERSHIP + "22.3\tFTF_001\tA1\tyes\tb\n22.7\tFTF_001\tA1\tyes\tb\n",
                "priority_grounds.tsv", GROUNDS);
        RefusedException e = assertThrows(RefusedException.class, () -> run(blocks("7.2D\t22.3\tprimary\tb\n",
                "FTF_001\t22.3\tsubject\tx\nFTF_009\t22.3\tobject\tx\n"), files));
        // a row with an invalid role counts as no row for its pair too (Jan's lost list)
        assertEquals("a1_object.tsv (SM 7.3): FTF_001 × 22.3: role 'subject' (use object or occasion); "
                + "no row for FTF_001 × 22.3, FTF_001 × 22.7. "
                + "Write one row per shared FTF × candidate IE: role = object or occasion.", e.getMessage());
    }

    @Test
    void theChangingPartIsTheClosedTensionBasisWithItsExcerpts() {
        Map<String, String> files = Map.of(
                "cts_admission.tsv", "direction_id\tdecision\ttension_type\ttension_basis\nFD_001\tadmitted\tbelemmering\tM001,L001\n",
                "meanings.tsv", "meaning_id\tobservation_id\tsource_excerpt\nM001\tOBS_001\tja\n",
                "links.tsv", "link_id\tsource_excerpt\nL001\tdoor het werk\n",
                "observations.tsv", "observation_id\trecord_type\tsource_value\n"
                        + "OBS_001\tquestion_response\t{\"question\": \"Bent u vaak moe?\", \"answer\": \"ja\"}\n");
        Map<String, List<String>> pairs = new LinkedHashMap<>();
        pairs.put("FTF_001", List.of("22.3", "22.7"));
        pairs.put("FTF_002", List.of("22.3", "22.7"));
        assertEquals(List.of("FTF_001 (belemmering): M001 \"ja\" (vraag: Bent u vaak moe?); L001 \"door het werk\"",
                "FTF_002 (—): —"), Prompt1Selection.changingParts(pairs, files));
        assertEquals(Map.of("FTF_001", List.of("22.3", "22.7")), Prompt1Selection.sharedPairs(
                MEMBERSHIP + "22.7\tFTF_001\tA1\tyes\tb\n22.3\tFTF_001\tA1\tyes\tb\n22.3\tFTF_002\tA1\tyes\tb\n22.12\tFTF_002\tA1\tno\tb\n",
                List.of("22.3", "22.7"), IES), "IE order; 22.12 is no candidate, so FTF_002 is not shared");
    }
}
