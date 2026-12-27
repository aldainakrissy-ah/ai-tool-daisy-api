package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Replay of Jan's module runs (p2 v0.47): his client files and his recorded model answers in, and every file his run
 * wrote for the module out (SM part, prompt, backend answers and tables, checks, module JSON) byte for byte. Needs
 * Jan's package (PROMPT2_PACKAGE_DIR) and the shared documents (KNOWLEDGE_MARKDOWN_DIR); skipped otherwise. Only
 * file names and offsets are reported, never client text.
 */
class Prompt2ModulesReplayTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String KLAAS = "KLAAS_TEST_01";
    private static final String ISABELL = "ISABELL_TEST_01";

    @Test
    void a4aOfKlaasRun38GivesJansFiles() throws IOException {
        replayA4a(KLAAS, run(KLAAS, "p2_modules_run38"));
    }

    @Test
    void a4aOfIsabellRun04GivesJansFiles() throws IOException {
        replayA4a(ISABELL, run(ISABELL, "p2_modules_run04"));
    }

    @Test
    void a4bOfIsabellRun04GivesJansFiles() throws IOException {
        replayA4b(ISABELL, run(ISABELL, "p2_modules_run04"));
    }

    @Test
    void a4bOfKlaasRun18GivesJansFiles() throws IOException {
        replayA4b(KLAAS, run(KLAAS, "p2_modules_run18"));
    }

    @Test
    void a4dOfKlaasRun27GivesJansFiles() throws IOException {
        replayA4d(KLAAS, run(KLAAS, "p2_modules_run27"));
    }

    @Test
    void a4dOfIsabellRun04IsNotPresentAsInJansRun() throws IOException {
        replayA4d(ISABELL, run(ISABELL, "p2_modules_run04"));
    }

    @Test
    void a4eOfKlaasRun39GivesJansFiles() throws IOException {
        replayA4e(KLAAS, 39);
    }

    @Test
    void a4eOfIsabellRun05WithItsRepairGivesJansFiles() throws IOException {
        replayA4e(ISABELL, 5);
    }

    @Test
    void a5OfKlaasRun40GivesJansFiles() throws IOException {
        replayA5(KLAAS, 40, "p2_run13", 39);
    }

    @Test
    void a5OfIsabellRun06GivesJansFiles() throws IOException {
        replayA5(ISABELL, 6, "p2_run02", 5);
    }

    @Test
    void finalOfIsabellRun02GivesJansFiles() throws IOException {
        Path runDir = run(ISABELL, "p2_final_run02");
        Prompt2Assemble.Result result = replayFinal(ISABELL, "p2_run02", 5, 6);
        compare(runDir, result.files(), name -> true);
        assertEquals("valid", result.control().path("run_status").asText());
        assertTrue(result.notes().isEmpty());
    }

    /**
     * Klaas's final run is older than the one Prompt 2 SM (v0.7): its transfer names the core SM part by its former file
     * (SM_P2_core_section.md and that file's hash). With that one label as ours, the three files are his.
     */
    @Test
    void finalOfKlaasRun23GivesJansFilesBesidesTheFormerSmPartLabel() throws IOException {
        Path runDir = run(KLAAS, "p2_final_run23");
        Prompt2Assemble.Result result = replayFinal(KLAAS, "p2_run13", 39, 40);
        String ours = result.prompt3().path("closed_meanings").path("provenance").path("prompt2_sm_part").asText();
        String jans = MAPPER.readTree(Files.readString(runDir.resolve("input_prompt3.json")))
                .path("closed_meanings").path("provenance").path("prompt2_sm_part").asText();
        assertTrue(jans.matches("SM_P2_core_section\\.md sha256:[0-9a-f]{12}"), "Jan's former label");
        assertTrue(ours.matches("DAISY_Prompt_2_v\\d+\\.md#P2_core sha256:[0-9a-f]{12}"), "our label");
        Map<String, String> files = new LinkedHashMap<>(result.files());
        files.put("input_prompt3.json", files.get("input_prompt3.json").replace(ours, jans));
        compare(runDir, files, name -> true);
        assertEquals("valid", result.control().path("run_status").asText());
    }

    /**
     * The final step on what Jan's p2_assemble saw: the newest module runs before the A5 run, the A4e and A5 runs, the
     * core run with its working files, and the Prompt 1 basis of the client configuration.
     */
    private static Prompt2Assemble.Result replayFinal(String caseId, String coreRun, int a4eRun, int a5Run) throws IOException {
        Path core = Prompt2TestFiles.janCase(caseId).resolve(coreRun);
        Map<String, String> coreFiles = new LinkedHashMap<>();
        for (String name : List.of("manifest.tsv", "observations.tsv", "meanings.tsv", "links.tsv")) {
            coreFiles.put(name, Files.readString(core.resolve(name)));
        }
        JsonNode basis = MAPPER.readTree(Files.readString(Prompt2TestFiles.janClientDir(caseId).resolve("clients.json"))
                .replace("\uFEFF", "")).path("prompt1_basis");
        Path basisMeanings = Prompt2TestFiles.janCase(caseId).resolve(basis.path("run").asText()).resolve("meanings.tsv");
        String a5 = String.format("p2_modules_run%02d", a5Run);
        return Prompt2Assemble.run(Prompt2TestFiles.janLock(caseId, a5Run + 1), Prompt2TestFiles.janA4e(caseId, a4eRun),
                new Prompt2Assemble.CoreRun(Prompt2TestFiles.janCore(caseId, coreRun, a4eRun), coreFiles, "0.157"),
                new Prompt2Assemble.Basis(basis, Files.exists(basisMeanings) ? Files.readString(basisMeanings) : null),
                new Prompt2A4e.Locked(a5, Prompt2TestFiles.janModule(run(caseId, a5), "A5")), release());
    }

    /** A5 on what Jan's setup_a5 saw: the lock, the A4e run, the core run and the client's intake and personal data. */
    private static void replayA5(String caseId, int runNumber, String coreRun, int a4eRun) throws IOException {
        Path runDir = run(caseId, String.format("p2_modules_run%02d", runNumber));
        Prompt2Turns.ModuleRun result = Prompt2A5.run(Prompt2TestFiles.janLock(caseId, runNumber), Prompt2TestFiles.janA4e(caseId, a4eRun),
                Prompt2TestFiles.janCore(caseId, coreRun, a4eRun), Prompt2TestFiles.janClientFile(caseId, coreRun, "intake_questionnaire"),
                Prompt2TestFiles.janClientFile(caseId, coreRun, "personal_data"), false, release(), fake(runDir, release()));
        compare(runDir, result, name -> name.startsWith("A5") || name.startsWith("antwoord_A5"));
        assertEquals(Prompt2Turns.LOCKED, result.lock());
    }

    private static void replayA4a(String client, Path runDir) throws IOException {
        Prompt2Turns.ModuleRun result = Prompt2A4a.run(clientFiles(client, "A4a"), release(), fake(runDir, release()));
        compare(runDir, result, name -> name.startsWith("A4a") || name.startsWith("antwoord_A4a"));
        assertEquals(Prompt2Turns.LOCKED, result.lock());
    }

    private static void replayA4b(String client, Path runDir) throws IOException {
        Prompt2Turns.ModuleRun result = Prompt2A4b.run(clientFiles(client, "A4b").get(0), release(), fake(runDir, release()));
        compare(runDir, result, name -> name.startsWith("A4b") || name.startsWith("antwoord_A4b") || name.startsWith("hma_"));
        assertEquals(Prompt2Turns.LOCKED, result.lock());
    }

    private static void replayA4d(String client, Path runDir) throws IOException {
        List<Prompt2A4d.Report> reports = new ArrayList<>();
        clientEntries(client, "A4d").forEach((id, lab) -> reports.add(new Prompt2A4d.Report(id, lab)));
        Prompt2Turns.ModuleRun result = Prompt2A4d.run(reports, release(), fake(runDir, release()));
        compare(runDir, result, name -> name.startsWith("A4d") || name.startsWith("antwoord_A4d"));
    }

    /** A4e on the lock Jan's find_lock saw. */
    private static void replayA4e(String caseId, int runNumber) throws IOException {
        Path runDir = run(caseId, String.format("p2_modules_run%02d", runNumber));
        Prompt2Turns.ModuleRun result = Prompt2A4e.run(Prompt2TestFiles.janLock(caseId, runNumber), caseId, release(), fake(runDir, release()));
        compare(runDir, result, name -> name.startsWith("A4e") || name.startsWith("antwoord_A4e"));
        assertEquals(Prompt2Turns.LOCKED, result.lock());
    }

    private static Prompt2Release release() throws IOException {
        return Prompt2TestFiles.janRelease();
    }

    private static Path run(String caseId, String run) {
        return Prompt2TestFiles.janModuleRun(caseId, run);
    }

    /** The client's files of a module (module name starts with it), in the order of his clients.json. */
    private static List<JsonNode> clientFiles(String client, String module) throws IOException {
        return new ArrayList<>(clientEntries(client, module).values());
    }

    /** client_file_id → file of a module (module name starts with it), in the order of his clients.json. */
    private static Map<String, JsonNode> clientEntries(String client, String module) throws IOException {
        Path clientDir = Prompt2TestFiles.janClientDir(client);
        Map<String, JsonNode> files = new LinkedHashMap<>();
        JsonNode clients = MAPPER.readTree(Files.readString(clientDir.resolve("clients.json")).replace("\uFEFF", ""));
        for (JsonNode file : clients.path("files")) {
            if (file.path("module").asText("").startsWith(module)) {
                files.put(file.path("client_file_id").asText(),
                        MAPPER.readTree(Files.readString(clientDir.resolve(file.path("file").asText()))));
            }
        }
        return files;
    }

    /** Answers from Jan's recorded antwoord_&lt;label&gt;.txt. */
    private static Prompt2Turns fake(Path runDir, Prompt2Release release) {
        return new Prompt2Turns((label, instructions, input, previous, schema) -> {
            try {
                return new Prompt2Turns.Reply(Prompt2Text.read(Files.readString(runDir.resolve("antwoord_" + label + ".txt"))),
                        null, null);
            } catch (IOException e) {
                throw new AssertionError("no recorded answer for " + label);
            }
        }, release.texts(), 6);  // A4a's turns 6 at once, the server default
    }

    /** Jan's files of the module (those {@code ofModule} names) are exactly ours, byte for byte. */
    private static void compare(Path runDir, Prompt2Turns.ModuleRun result, Predicate<String> ofModule) throws IOException {
        compare(runDir, result.files(), ofModule);
    }

    private static void compare(Path runDir, Map<String, String> files, Predicate<String> ofModule) throws IOException {
        TreeSet<String> jans = new TreeSet<>();
        try (Stream<Path> listing = Files.list(runDir)) {
            listing.map(path -> path.getFileName().toString()).filter(ofModule).forEach(name -> jans.add(name));
        }
        assertEquals(jans, new TreeSet<>(files.keySet()), "the files of the run");
        List<String> different = new ArrayList<>();
        for (Map.Entry<String, String> file : files.entrySet()) {
            String expected = Prompt2Text.read(Files.readString(runDir.resolve(file.getKey())));
            if (!expected.equals(file.getValue())) {
                different.add(file.getKey() + " from offset " + firstDifference(expected, file.getValue())
                        + " (length " + expected.length() + " vs " + file.getValue().length() + ")");
            }
        }
        assertTrue(different.isEmpty(), "different from Jan's run:\n" + String.join("\n", different));
    }

    private static int firstDifference(String a, String b) {
        int i = 0;
        while (i < a.length() && i < b.length() && a.charAt(i) == b.charAt(i)) {
            i++;
        }
        return i;
    }
}
