package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1Priority.Comparison;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1Priority.Grounds;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1TurnAnswers.RefusedException;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** SM Step 2 by the backend (Jan's v09h–v09o), with made-up rows; needs none of Jan's files. */
class Prompt1PriorityTest {

    private static final String PRIORITY = "direction_id\tpriority_status\tbasis_meaning_ids\tcontext_meaning_ids\tcanon_locators\tsupporting\tcounter\tbasis";
    private static final String GROUNDS = "direction_id\tG1\tG2\tG3\tG4\tseverity\tduration\timpact\twish\tnote";
    private static final int YEAR = 2026;

    @Test
    void theOnsetAnswerGivesTheDurationLevelFromFixedWords() {
        // levels: 0 geen, 1 recent, 2 terugkerend (never from the answer), 3 meerdere jaren, 4 lang
        assertEquals(3, Prompt1Priority.onsetDuration("sinds 2019", YEAR), "v09o: 7 elapsed years");
        assertEquals(4, Prompt1Priority.onsetDuration("Vanaf ongeveer 2010.", YEAR), "16 years, one word between");
        assertEquals(1, Prompt1Priority.onsetDuration("sinds 2026", YEAR), "this year → recent");
        assertNull(Prompt1Priority.onsetDuration("sinds 2030", YEAR), "a future year counts for nothing");
        assertEquals(3, Prompt1Priority.onsetDuration("al jaren", YEAR));
        assertEquals(3, Prompt1Priority.onsetDuration("vijf jaar of zo", YEAR));
        assertEquals(4, Prompt1Priority.onsetDuration("al heel lang", YEAR));
        assertEquals(4, Prompt1Priority.onsetDuration("sinds mijn kindertijd", YEAR));
        assertEquals(1, Prompt1Priority.onsetDuration("twee maanden", YEAR));
        assertEquals(4, Prompt1Priority.onsetDuration("een paar weken, eigenlijk al twintig jaar", YEAR), "the highest level counts");
        assertNull(Prompt1Priority.onsetDuration("niet lang", YEAR), "negated");
        assertNull(Prompt1Priority.onsetDuration("weet ik niet", YEAR));
        // Jan's pattern has no word boundary before a number word: "zestien jaar" reads as "tien jaar" (kept 1:1)
        assertEquals(4, Prompt1Priority.onsetDuration("zestien jaar", YEAR));
    }

    @Test
    void theDegreeAnswerAndTheScaleWordsGiveLevels() {
        assertEquals(2, Prompt1Priority.degreeSeverity("Matig"));
        assertEquals(4, Prompt1Priority.degreeSeverity(" zeer   ernstig! "));
        assertEquals(3, Prompt1Priority.degreeSeverity("fors"));
        assertNull(Prompt1Priority.degreeSeverity("best wel"));

        assertEquals(0, Prompt1Priority.level("—", Prompt1Priority.SEV_NAMES, Prompt1Priority.SEV_WORDS));
        assertEquals(3, Prompt1Priority.level("Fors", Prompt1Priority.SEV_NAMES, Prompt1Priority.SEV_WORDS));
        assertEquals(3, Prompt1Priority.level("meerdere jaren", Prompt1Priority.DUR_NAMES, null));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Prompt1Priority.level("fors", Prompt1Priority.IMP_NAMES, null));
        assertEquals("fors", e.getMessage());
    }

    @Test
    void clustersFollowLinksBetweenMembersExceptUncertainOnes() {
        List<String> admitted = List.of("FD_001", "FD_002", "FD_003", "FD_004");
        Map<String, List<String>> members = Map.of("FD_001", List.of("M001"), "FD_002", List.of("M002"),
                "FD_003", List.of("M003"), "FD_004", List.of("M004"));
        List<Map<String, String>> links = List.of(
                Map.of("from_meaning_id", "M003", "to_meaning_id", "M001", "relation_type", "qualifies", "scope", "x"),
                Map.of("from_meaning_id", "M002", "to_meaning_id", "M004", "relation_type", "steers", "scope", "onzeker verband"),
                Map.of("from_meaning_id", "M002", "to_meaning_id", "M009", "relation_type", "steers", "scope", "x"));
        assertEquals(List.of(List.of("FD_001", "FD_003"), List.of("FD_002"), List.of("FD_004")),
                Prompt1Priority.clusters(admitted, members, links));
    }

    private static Grounds grounds(String carriers, int severity, int duration, int impact, boolean wish) {
        Grounds g = new Grounds();
        for (String k : List.of("G1", "G2", "G3", "G4")) {
            g.carriers.put(k, carriers.contains(k) ? List.of("M001") : List.of());
        }
        g.severity = severity;
        g.duration = duration;
        g.impact = impact;
        g.wish = wish ? List.of("M001") : List.of();
        return g;
    }

    @Test
    void theComparisonFollowsTheFixedOrder() {
        List<List<String>> clusters = List.of(List.of("FD_001"), List.of("FD_002"), List.of("FD_003"));
        // step 1: more grounds
        Map<String, Grounds> rows = new HashMap<>();
        rows.put("FD_001", grounds("G2,G3,G4", 2, 3, 0, false));
        rows.put("FD_002", grounds("G3,G4", 4, 4, 2, false));
        rows.put("FD_003", grounds("", 0, 0, 0, false));
        Comparison c = Prompt1Priority.compare(rows, clusters);
        assertEquals(Map.of("FD_001", "dominant", "FD_002", "non_dominant", "FD_003", "non_dominant"), c.status());
        assertEquals(List.of("G2, G3, G4: stap 1: ernst matig, duur meerdere jaren, impact geen",
                "G3, G4: stap 1: ernst ernstig, duur lang, impact genoemde beperking",
                "geen grond: stap 1: ernst geen, duur geen, impact geen"), c.basis());

        // step 2: equal grounds, FD_002 weaker on the scales; step 2b (Jan's client A): the scales cross, severity decides
        rows.put("FD_001", grounds("G3,G4", 3, 2, 1, false));
        rows.put("FD_002", grounds("G3,G4", 2, 2, 1, false));
        rows.put("FD_003", grounds("G3,G4", 2, 4, 1, false));
        c = Prompt1Priority.compare(rows, clusters);
        assertEquals("dominant", c.status().get("FD_001"));
        assertEquals("G3, G4: stap 2b (ernst, impact, duur): ernst behoorlijk, duur terugkerend, impact algemeen", c.basis().get(0));
        assertEquals("G3, G4: stap 2: ernst matig, duur terugkerend, impact algemeen", c.basis().get(1));
        assertEquals("G3, G4: stap 2b (ernst, impact, duur): ernst matig, duur lang, impact algemeen", c.basis().get(2));

        // step 3: still equal, the change wish decides
        rows.put("FD_001", grounds("G4", 2, 0, 1, false));
        rows.put("FD_002", grounds("G4", 2, 0, 1, true));
        rows.put("FD_003", grounds("G4", 2, 0, 1, false));
        c = Prompt1Priority.compare(rows, clusters);
        assertEquals(Map.of("FD_001", "non_dominant", "FD_002", "dominant", "FD_003", "non_dominant"), c.status());
        assertEquals("G4, veranderwens: stap 3: ernst matig, duur geen, impact algemeen", c.basis().get(1));
        assertEquals("G4: stap 3: ernst matig, duur geen, impact algemeen", c.basis().get(0));

        // no difference after step 3: all dominant
        rows.put("FD_002", grounds("G4", 2, 0, 1, false));
        c = Prompt1Priority.compare(rows, clusters);
        assertEquals(Set.of("dominant"), new HashSet<>(c.status().values()));
        assertEquals("G4: geen onderscheid na stap 3: ernst matig, duur geen, impact algemeen", c.basis().get(0));

        // one cluster of two directions: the levels count only with their ground (duration needs G3)
        c = Prompt1Priority.compare(Map.of("FD_001", grounds("G4", 2, 4, 0, false), "FD_002", grounds("G2", 0, 0, 0, false)),
                List.of(List.of("FD_001", "FD_002")));
        assertEquals(List.of("G2, G4: enige cluster: ernst matig, duur geen, impact geen (cluster FD_001+FD_002)"), c.basis());
    }

    /** The blocks of an A1 answer with three admitted directions; FD_002 and FD_003 form one cluster by link L001. */
    private static Map<String, String> blocks(String groundsRows) {
        Map<String, String> blocks = new HashMap<>();
        blocks.put("cts_admission.tsv", "direction_id\tdecision\nFD_001\tadmitted\nFD_002\tadmitted\nFD_003\tadmitted\nFD_004\tnot_admitted\n");
        blocks.put("directions.tsv", "direction_id\tmember_ids\tcontext_ids\nFD_001\tM001\tM002,M003\nFD_002\tM004\t—\n"
                + "FD_003\tM005\t—\nFD_004\tM006\t—\n");
        blocks.put("meanings.tsv", "meaning_id\tobservation_id\tcarrier_observation_ids\nM001\tOBS_001\tOBS_001\n"
                + "M002\tOBS_002\tOBS_002\nM003\tOBS_003\tOBS_003\nM004\tOBS_004\tOBS_004\nM005\tOBS_005\tOBS_005\n"
                + "M006\tOBS_006\tOBS_006\nM007\tOBS_004\tOBS_004\n");
        blocks.put("links.tsv", "link_id\tfrom_meaning_id\tto_meaning_id\trelation_type\tscope\nL001\tM004\tM005\tsteers\tx\n"
                + "L002\tM001\tM004\tsteers\tonzeker\n");
        blocks.put("priority_grounds.tsv", GROUNDS + "\n" + groundsRows);
        blocks.put("priority.tsv", PRIORITY + "\nFD_001\tnon_dominant\tM001\t—\tK\t—\t—\tmodel\nFD_004\tdominant\tM006\t—\tK\t—\t—\tx\n");
        return blocks;
    }

    private static final String OBSERVATIONS = "observation_id\trecord_type\tsource_value\n"
            + "OBS_001\tquestion_response\t{\"question\": \"Heb je klachten?\", \"answer\": \"ja\"}\n"
            + "OBS_002\tquestion_response\t{\"question\": \"Zo ja, in welke mate?\", \"answer\": \"Ernstig\"}\n"
            + "OBS_003\tquestion_response\t{\"question\": \"Sinds wanneer heeft u deze klachten?\", \"answer\": \"sinds 2019\"}\n"
            + "OBS_004\tstructured_field\tx\nOBS_005\tstructured_field\ty\n";

    @Test
    void stepTwoIsComputedFromTheGroundsAndTheClientsOwnAnswers() {
        // FD_001: the model wrote severity licht and no G3/G4; the degree answer (M002) gives G4 ernstig, the onset answer
        // (M003) G3 meerdere jaren. FD_002: its G1 link L001 stays inside its own cluster (client D, v09o) and drops;
        // M007 shares FD_002's observation but is no member, so FD_003's G1 M007 is inside the cluster too.
        Map<String, String> blocks = blocks("FD_001\t—\tM001\t—\t—\tlicht\t—\talgemeen\t—\t—\n"
                + "FD_002\tL001\tM004\t—\tM004\tmatig\t—\t—\t—\t—\nFD_003\tM007\tM005\t—\t—\t—\t—\t—\tM005\t—\n");
        List<String> notes = Prompt1Priority.backendPriority(blocks, OBSERVATIONS, PRIORITY, YEAR);

        assertEquals(PRIORITY + "\n"
                + "FD_001\tdominant\tM001\t—\tK\t—\t—\tG2, G3, G4: stap 1: ernst ernstig, duur meerdere jaren, impact algemeen\n"
                + "FD_002\tnon_dominant\t—\t—\t—\t—\t—\tG2, G4: stap 1: ernst matig, duur geen, impact geen (cluster FD_002+FD_003)\n"
                + "FD_003\tnon_dominant\t—\t—\t—\t—\t—\tG2, G4: stap 1: ernst matig, duur geen, impact geen (cluster FD_002+FD_003)",
                blocks.get("priority.tsv"), "one row per admitted direction; the model's other columns kept; FD_004 not admitted");
        assertEquals(List.of("FD_001: ernst ernstig uit het mate-antwoord (model: licht)", "FD_001: G4 uit het mate-antwoord (M002)",
                "FD_001: G3 uit het duurantwoord (M003)", "FD_001: duur meerdere jaren uit het duurantwoord (model: geen)",
                "FD_002: G1 L001 vervallen (binnen de eigen cluster)", "FD_003: G1 M007 vervallen (binnen de eigen cluster)",
                "prioriteit door de backend vergeleken: 2 cluster(s), dominant FD_001"), notes);
    }

    @Test
    void aG1CarrierThatReachesAnotherClusterStays() {
        // FD_001's G1 M004 is a member of FD_002 (another cluster); FD_002's G1 link L002 is uncertain, so it joins no
        // clusters, but its end M001 belongs to FD_001, outside FD_002's cluster: it stays too
        Map<String, String> blocks = blocks("FD_001\tM004\t—\t—\t—\t—\t—\t—\t—\t—\n"
                + "FD_002\tL002\t—\t—\t—\t—\t—\t—\t—\t—\nFD_003\t—\t—\t—\t—\t—\t—\t—\t—\t—\n");
        List<String> notes = Prompt1Priority.backendPriority(blocks, OBSERVATIONS, PRIORITY, YEAR);
        assertTrue(notes.stream().noneMatch(note -> note.contains("vervallen")), notes.toString());
        // FD_001 also gets G3 and G4 from the client's own answers: G1, G3, G4 against FD_002's G1 alone
        assertTrue(blocks.get("priority.tsv").contains("FD_001\tdominant\tM001\t—\tK\t—\t—\tG1, G3, G4: stap 1:"), blocks.get("priority.tsv"));
        assertTrue(blocks.get("priority.tsv").contains("FD_002\tnon_dominant\t—\t—\t—\t—\t—\tG1: stap 1:"), blocks.get("priority.tsv"));
    }

    @Test
    void unusableGroundsAreRefused() {
        RefusedException e = assertThrows(RefusedException.class, () -> Prompt1Priority.backendPriority(
                blocks("FD_001\tM999\t—\t—\t—\terg\t—\t—\t—\t—\nFD_002\t—\t—\t—\t—\t—\t—\t—\t—\t—\n"), OBSERVATIONS, PRIORITY, YEAR));
        assertTrue(e.getMessage().startsWith("priority_grounds.tsv (SM Step 2): FD_001 G1: unknown carrier(s) M999; "
                + "FD_001: level 'erg' is not on the scale"), e.getMessage());
        assertTrue(e.getMessage().contains("FD_003: no row in priority_grounds.tsv"), e.getMessage());

        Map<String, String> none = blocks("");
        none.put("cts_admission.tsv", "direction_id\tdecision\nFD_001\tnot_admitted\n");
        assertEquals(List.of(), Prompt1Priority.backendPriority(none, OBSERVATIONS, PRIORITY, YEAR), "no admitted direction");
    }
}
