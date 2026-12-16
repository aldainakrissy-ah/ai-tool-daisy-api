package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The backend rules of the Prompt 2 core run on the Prompt 1 side (Jan's daisy_preload.py v09y, P2 hooks), on made-up rows. */
class Prompt1P2BasisTest {

    private static final String OBS_HEAD = "observation_id\tsource_id\tsource_value\n";

    private static String measurement(String refs) {
        return "{\"bronnen\": \"" + refs + "\", \"observatie\": \"x\"}";
    }

    private static Prompt1P2Basis basis() {
        Map<String, String> files = new HashMap<>();
        files.put("observations.tsv", OBS_HEAD + "OBS_001\tSRC_01\ta\nOBS_002\tSRC_02\tb\n");
        files.put("meanings.tsv", "meaning_id\tobservation_id\tadmission\nM001\tOBS_001\tfunctional_contribution\n"
                + "M002\tOBS_002\tretained_context\n");
        files.put("links.tsv", "link_id\tfrom_meaning_id\tto_meaning_id\nL001\tM001\tM002\n");
        files.put("grouping.tsv", "direction_id\tmeaning_id\tdecision\nFD_001\tM001\tmember\n");
        files.put("directions.tsv", "direction_id\tidentity\tmember_ids\tcontext_ids\nFD_001\tx\tM001\t—\n");
        files.put("cts_admission.tsv", "direction_id\tdecision\nFD_001\tadmitted\n");
        files.put("priority.tsv", "direction_id\tpriority_status\nFD_001\tdominant\n");
        return new Prompt1P2Basis("pg_run01", files, " P2 part \n", null);
    }

    @Test
    void anObservationIsAMeasurementOnlyWhenAllItsSourcesAreA4bA4cOrA4d() {
        assertTrue(Prompt1P2Basis.measured(Map.of("source_value", measurement("BRON_A4b_01, BRON_a4d_02;BRON_A4c_01"))));
        assertFalse(Prompt1P2Basis.measured(Map.of("source_value", measurement("BRON_A4b_01 BRON_A4a_03"))), "one questionnaire source");
        assertFalse(Prompt1P2Basis.measured(Map.of("source_value", measurement(" "))), "no source");
        assertFalse(Prompt1P2Basis.measured(Map.of("source_value", "BRON_A4b_01")), "not a JSON object");
        assertFalse(Prompt1P2Basis.measured(Map.of("source_value", "[\"BRON_A4b_01\"]")), "a JSON list");
        assertFalse(Prompt1P2Basis.measured(Map.of()), "no source_value");
        assertEquals(Set.of("OBS_003"), Prompt1P2Basis.measuredObservations(OBS_HEAD + "OBS_001\tSRC_01\ta\nOBS_003\tSRC_03\t"
                + measurement("BRON_A4d_01") + "\n"));
    }

    @Test
    void theBasisMeaningsAreTakenOverOnlyWhenPersonalDataAndIntakeAreTheSame() {
        Prompt1P2Basis basis = basis();
        String same = OBS_HEAD + "OBS_001\tSRC_01\ta\nOBS_002\tSRC_02\tb\nOBS_003\tSRC_03\tnew\n";
        assertEquals(2, basis.check(same), "the observations of the new source do not count");

        IllegalStateException changed = assertThrows(IllegalStateException.class,
                () -> basis.check(OBS_HEAD + "OBS_001\tSRC_01\tA\nOBS_002\tSRC_02\tb\n"));
        assertTrue(changed.getMessage().contains("(OBS_001)"), changed.getMessage());
        IllegalStateException fewer = assertThrows(IllegalStateException.class, () -> basis.check(OBS_HEAD + "OBS_001\tSRC_01\ta\n"));
        assertTrue(fewer.getMessage().contains("(1 in plaats van 2 observaties)"), fewer.getMessage());
        IllegalStateException none = assertThrows(IllegalStateException.class,
                () -> new Prompt1P2Basis("pg_run02", Map.of(), "", null).check(same));
        assertTrue(none.getMessage().contains("pg_run02"));
    }

    @Test
    void onlyTheObservationsOfTheNewSourceAreSentInA1() {
        var fresh = basis().newSource();
        assertFalse(fresh.test(Map.of("source_id", "SRC_01")));
        assertTrue(fresh.test(Map.of("source_id", "SRC_03")));
    }

    @Test
    void theClosedMeaningsAndLinksComeFirstAndAModelRowForABasisIdIsIgnored() {
        Map<String, String> blocks = new HashMap<>();
        blocks.put("meanings.tsv", "meaning_id\tobservation_id\tadmission\nM001\tOBS_001\tchanged\nM003\tOBS_003\tfunctional_contribution\n");
        blocks.put("links.tsv", "");
        List<String> notes = basis().mergeBasis(blocks);
        assertEquals("meaning_id\tobservation_id\tadmission\nM001\tOBS_001\tfunctional_contribution\nM002\tOBS_002\tretained_context\n"
                + "M003\tOBS_003\tfunctional_contribution", blocks.get("meanings.tsv"));
        assertEquals(List.of("meanings.tsv: 2 regels uit de Prompt 1-basis overgenomen, 1 nieuw (1 regels voor basis-id's genegeerd)"), notes);
        assertEquals("", blocks.get("links.tsv"), "an empty block stays empty");
    }

    @Test
    void aClosedMeaningCannotJoinAnotherDirection() {
        Map<String, String> headers = Map.of("grouping.tsv", "direction_id\tmeaning_id\tdecision",
                "directions.tsv", "direction_id\tidentity\tmember_ids\tcontext_ids", "cts_admission.tsv", "direction_id\tdecision",
                "priority.tsv", "direction_id\tpriority_status");
        Map<String, String> blocks = new HashMap<>();
        blocks.put("grouping.tsv", "direction_id\tmeaning_id\tdecision\nFD_002\tM001\tmember\n");
        blocks.put("directions.tsv", "direction_id\tidentity\tmember_ids\tcontext_ids\n");
        blocks.put("cts_admission.tsv", "direction_id\tdecision\n");
        blocks.put("priority.tsv", "direction_id\tpriority_status\n");
        Prompt1TurnAnswers.RefusedException refused = assertThrows(Prompt1TurnAnswers.RefusedException.class,
                () -> basis().mergeIncremental(headers, blocks));
        assertTrue(refused.getMessage().contains("grouping.tsv: FD_002 M001 member: M001 is a closed Prompt 1 meaning and keeps its grouping"),
                refused.getMessage());
    }

    @Test
    void aMeasurementMeaningHasNoGroupingDirectionOrLink() {
        String observations = OBS_HEAD + "OBS_001\tSRC_01\ta\nOBS_003\tSRC_03\t" + measurement("BRON_A4b_01") + "\n";
        Map<String, String> blocks = new HashMap<>();
        blocks.put("meanings.tsv", "meaning_id\tobservation_id\nM001\tOBS_001\nM003\tOBS_003\n");
        blocks.put("grouping.tsv", "direction_id\tmeaning_id\tdecision\nFD_001\tM003\tmember\n");
        blocks.put("directions.tsv", "direction_id\tmember_ids\tcontext_ids\nFD_001\tM001\tM003\n");
        blocks.put("links.tsv", "link_id\tfrom_meaning_id\tto_meaning_id\nL002\tM003\tM001\n");
        assertEquals(Set.of("M003"), Prompt1P2Basis.measurementMeanings(blocks, observations));
        List<String> problems = Prompt1P2Basis.measurementProblems(blocks, observations);
        assertEquals(List.of("grouping.tsv: FD_001 has measurement meaning M003", "directions.tsv: FD_001 has measurement meaning M003",
                "links.tsv: L002 involves measurement meaning"), problems.subList(0, 3));
        assertTrue(problems.get(3).startsWith("Prompt 2 measurement rule (v08f)"));

        blocks.put("grouping.tsv", "direction_id\tmeaning_id\tdecision\n");
        blocks.put("directions.tsv", "direction_id\tmember_ids\tcontext_ids\nFD_001\tM001\t—\n");
        blocks.put("links.tsv", "link_id\tfrom_meaning_id\tto_meaning_id\n");
        assertEquals(List.of(), Prompt1P2Basis.measurementProblems(blocks, observations), "stored only: no problem");
    }

    @Test
    void theScreeningNamesTheHetasToReassessOrAllGetAFullTurn() {
        List<String> hetas = List.of("22.27", "22.45");
        Prompt1P2Basis.Screened screened = Prompt1P2Basis.screenResult(
                "```c_screen.tsv\nheta_ref\treassess\tbasis\n22.27\tYes\tnew M300\n22.45\tno\t—\n```", hetas);
        assertEquals(Set.of("22.27"), screened.reassess());
        assertEquals("schifting: opnieuw beoordelen 22.27; Prompt 1-oordeel behouden: 22.45", screened.note());

        assertEquals(Set.of("22.27", "22.45"), Prompt1P2Basis.screenResult(
                "```c_screen.tsv\nheta_ref\treassess\tbasis\n22.27\tno\t—\n```", hetas).reassess(), "a missing HETA");
        assertEquals(Set.of("22.27", "22.45"), Prompt1P2Basis.screenResult(
                "```c_screen.tsv\nheta_ref\treassess\tbasis\n22.27\tno\t—\n22.45\tmaybe\t—\n```", hetas).reassess(), "not yes or no");
        assertEquals(Set.of("22.27", "22.45"), Prompt1P2Basis.screenResult(null, hetas).reassess(), "no answer");
        assertEquals("schifting: opnieuw beoordelen —; Prompt 1-oordeel behouden: 22.27, 22.45", Prompt1P2Basis.screenResult(
                "```c_screen.tsv\nheta_ref\treassess\tbasis\n22.27\tno\t—\n22.45\tno\t—\n```", hetas).note());
    }
}
