package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The checks of Jan's validate_run.py added after v0.139 (v08n, v09p, v09a) and the output rules v08m and v08l/v08t, with
 * made-up rows. Needs the turn configuration (PROMPT1_TURNS_CONFIG).
 */
class Prompt1RunCheckV0157Test {

    private static Prompt1RunCheck.Result check(Map<String, String> files, int stop) throws Exception {
        return Prompt1RunCheck.check(Prompt1TestFiles.turnConfig(), files, stop, List.of(), null, key -> null);
    }

    private static Map<String, String> stepOneFiles() {
        Map<String, String> files = new HashMap<>();
        files.put("observations.tsv", "observation_id\trecord_type\tsource_context\tsource_value\n"
                + "OBS_001\tquestion_response\t2.1\t{\"question\": \"Welke klacht?\", \"answer\": \"hoofdpijn in de ochtend\"}\n"
                + "OBS_002\tquestion_response\t2.1\t{\"question\": \"Sinds wanneer heeft u de klachten?\", \"answer\": \"de klachten zijn erger\"}\n"
                + "OBS_003\tquestion_response\t3.1\t{\"question\": \"Sport u?\", \"answer\": \"ja\"}\n");
        files.put("meanings.tsv", "meaning_id\tobservation_id\tcarrier_observation_ids\tsource_excerpt\tadmission\tadmission_basis\n"
                + "M001\tOBS_001\tOBS_001\thoofdpijn in de ochtend\tfunctional_contribution\tb\n"
                + "M002\tOBS_002\tOBS_002\tde klachten zijn erger\tretained_context\tb\n");
        files.put("links.tsv", "link_id\tfrom_meaning_id\tto_meaning_id\trelation_type\tobservation_id\tsource_excerpt\tscope\n"
                + "L009\tM001\tM002\tqualifies\tOBS_003\tja\tcomplaint_thread\n");
        files.put("complaint_thread.tsv", "anchor_meaning_id\tname_quote\tanchor_quote\tobservation_ids\n"
                + "M001\thoofdpijn\thoofdpijn in de ochtend\tOBS_002\n");
        return files;
    }

    /** v08f (Prompt 2): a measurement meaning is only stored: no link, no place in a direction, and no constitutive group needed. */
    @Test
    void aMeasurementMeaningIsOnlyStored() throws Exception {
        Map<String, String> files = stepOneFiles();
        files.put("observations.tsv", files.get("observations.tsv")
                + "OBS_004\tother_client_source\tA4e\t{\"bronnen\": \"BRON_A4b_01\", \"observatie\": \"ratio laag\"}\n");
        files.put("meanings.tsv", files.get("meanings.tsv") + "M003\tOBS_004\tOBS_004\tratio laag\tfunctional_contribution\tb\n");
        files.put("links.tsv", files.get("links.tsv") + "L010\tM003\tM001\tqualifies\tOBS_004\tratio laag\t—\n");
        files.put("grouping.tsv", "direction_id\tmeaning_id\tdecision\tbasis\nFD_001\tM001\tmember\tb\n");
        files.put("directions.tsv", "direction_id\tidentity\tbasis_type\tmember_ids\tcontext_ids\toverlap_resolutions\n"
                + "FD_001\tx\tsingle_contribution\tM001\tM003\t—\n");
        List<String> problems = check(files, 1).problems();
        assertTrue(problems.contains("L010: link van/naar meetbetekenis (alleen opslaan)"), problems.toString());
        assertTrue(problems.contains("FD_001: meetbetekenis M003 in een richting (alleen opslaan)"), problems.toString());
        assertFalse(problems.stream().anyMatch(p -> p.startsWith("3.5: M003")), "no constitutive group for a measurement meaning");
        assertFalse(problems.stream().anyMatch(p -> p.contains("functionele bijdrage M003")), problems.toString());
    }

    @Test
    void everyObservationNeedsAMeaningAndTheComplaintThreadIsChecked() throws Exception {
        List<String> problems = check(stepOneFiles(), 1).problems();
        // v08n: OBS_003 has no meaning
        assertTrue(problems.contains("stap 1: 1 observaties zonder betekenis, vanaf OBS_003: OBS_003 (geef elke observatie minstens "
                + "één betekenis, SM 3.1)"), problems.toString());
        // v09p: the name quote is not in the listed answer, M002 speaks of "de klachten" without its thread link,
        // and L009 is a thread link at an observation outside the thread
        assertTrue(problems.contains("klachtdraad M001: name_quote staat niet in een genoemd antwoord"), problems.toString());
        assertTrue(problems.contains("klachtdraad M001: M002 (OBS_002) mist de link naar het anker (relation qualifies, scope complaint_thread)"),
                problems.toString());
        assertTrue(problems.contains("L009: complaint_thread-link bij OBS_003, dat niet in complaint_thread.tsv staat"), problems.toString());
        assertFalse(problems.stream().anyMatch(p -> p.contains("anchor_quote")), "the anchor quote is in its subsection");

        Map<String, String> noThread = stepOneFiles();
        noThread.remove("complaint_thread.tsv");
        assertTrue(check(noThread, 1).problems().contains("ontbrekend werkbestand: complaint_thread.tsv (SM v0.154; alleen de "
                + "kopregel als er geen klachtdraad is)"));
    }

    @Test
    void aDirectionWithMoreGroundsThanADominantOneCannotBeNonDominant() throws Exception {
        Map<String, String> files = stepOneFiles();
        files.put("directions.tsv", "direction_id\tmember_ids\tcontext_ids\tbasis_type\nFD_001\tM001\t—\tsingle_contribution\n"
                + "FD_002\tM009\t—\tgedeelde werking\n");
        files.put("grouping.tsv", "direction_id\tmeaning_id\tdecision\tground\tbasis\nFD_001\tM001\tmember\tsingle_contribution\tb\n");
        files.put("cts_admission.tsv", "direction_id\tdecision\tfunction_basis\ttension_type\ttension_basis\tmissing\n"
                + "FD_001\tadmitted\tM001\tbelemmering\tM001\t—\nFD_002\tadmitted\t—\tbelemmering\tM001\t—\n");
        files.put("priority.tsv", "direction_id\tpriority_status\tbasis_meaning_ids\tcontext_meaning_ids\tcanon_locators\tbasis\n"
                + "FD_001\tdominant\tM001\t—\tK\tG4: stap 1: ernst matig\nFD_002\tnon_dominant\t—\t—\tK\tG2, G3, G4: stap 1: x\n");
        Prompt1RunCheck.Result result = check(files, 2);
        assertTrue(result.problems().contains("stap 2: FD_002 heeft 3 gronden, meer dan een dominante richting (1), maar is "
                + "non_dominant (SM stap 2, stap 1 van de vergelijking)"), result.problems().toString());
        assertTrue(result.problems().contains("stap 2: priority_grounds.tsv ontbreekt (SM v0.150)"), result.problems().toString());
        assertTrue(result.problems().contains("3.5: FD_002 basis_type 'gedeelde werking' is geen vaste waarde "
                + "(single_contribution, same_functioning, source_continuity)"), result.problems().toString());

        files.put("priority.tsv", files.get("priority.tsv").replace("non_dominant\t—\t—\tK\tG2, G3, G4: stap 1: x", "dominant\t—\t—\tK\tvrije tekst"));
        result = check(files, 2);
        assertTrue(result.problems().contains("stap 2: basis van FD_002 begint niet met de eigen gronden ('G3, G4: …' of 'geen grond: …')"),
                result.problems().toString());
        assertTrue(result.warnings().contains("stap 2: alle 2 opgenomen richtingen dominant (geen onderscheid na stap 3)"),
                "all dominant is a warning since SM v0.150: " + result.warnings());
    }

    @Test
    void theYsqScoreIsTheOneNumberInTheAnswer() {
        assertEquals(4.0, Prompt1TurnOutput.ysqScore("score = 4"));
        assertEquals(2.5, Prompt1TurnOutput.ysqScore("2,5 punten"));
        assertNull(Prompt1TurnOutput.ysqScore("4 of 5"), "two numbers");
        assertNull(Prompt1TurnOutput.ysqScore("weet ik niet"));
        assertNull(Prompt1TurnOutput.ysqScore(null));
        assertTrue(Prompt1TurnOutput.ysqTrigger(3.0, 0.0, 0.0));
        assertTrue(Prompt1TurnOutput.ysqTrigger(2.0, 2.0, 2.0));
        assertFalse(Prompt1TurnOutput.ysqTrigger(2.0, 2.0, 1.0));
        assertFalse(Prompt1TurnOutput.ysqTrigger(4.0, null, 0.0), "a missing score gives no trigger");
    }

    @Test
    void withoutClientNameTheProductionNameIsFirstAndFamilyName() {
        String head = "observation_id\tsource_label\tsource_value\n";
        assertEquals("Jan Jansen", nameOf(head + "OBS_001\tfirst_name\tJan\nOBS_002\tfamily_name\tJansen\n"), "v08l");
        assertEquals("Piet de Vries", nameOf(head + "OBS_001\tfirst_name\tPiet\nOBS_002\tlast_name\tde Vries\n"), "v08t: last_name");
        assertEquals("Klaas K.", nameOf(head + "OBS_001\tclient_name\t\"Klaas K.\"\nOBS_002\tfirst_name\tX\n"), "client_name first");
        assertThrows(IllegalStateException.class, () -> nameOf(head + "OBS_001\tbio\tx\n"));
    }

    /** The client name as the production JSON writes it. */
    private static String nameOf(String observations) {
        return Prompt1ProductionJson.production(JsonNodeFactory.instance.objectNode(), observations).path("client-name").asText();
    }
}
