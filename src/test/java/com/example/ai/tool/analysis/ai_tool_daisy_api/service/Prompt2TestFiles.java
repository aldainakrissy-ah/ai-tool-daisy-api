package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/**
 * Prompt 2 release files for tests: a small made-up package (no text of Jan's), and Jan's own package (p2 v0.47)
 * when PROMPT2_PACKAGE_DIR names it and KNOWLEDGE_MARKDOWN_DIR holds the documents shared with Prompt 1.
 */
final class Prompt2TestFiles {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    static final String SM = "DAISY_Prompt_2_v01.md";
    static final String PRODUCTION = "Structured_JSON_Prompt_2_production_v1.json";
    static final String DEBUG = "Structured_JSON_Prompt_2_debug_v1.json";
    static final String PROMPT3 = "Structured_JSON_Prompt_2_to_3_v2.json";
    /** Our file with the texts of his scripts (PROMPT2_TEXTS), or the made-up one. */
    static final String TEXTS = "prompt2_texts_p0.47.json";
    static final String CONTRACT = "{\"type\":\"object\",\"required\":[\"answer\"],\"properties\":{\"answer\":{\"type\":\"string\"}}}";
    /** The made-up documents: file name → code. */
    static final Map<String, String> DOCUMENTS = new LinkedHashMap<>();

    static {
        DOCUMENTS.put("05_Test_modules_v6.md", "05");
        DOCUMENTS.put("06_Test lijst_V12.md", "06");
        DOCUMENTS.put("07_Test vragenlijsten_v9.md", "07");
        DOCUMENTS.put("R3_Test_Mirror_v07.md", "R3");
        DOCUMENTS.put("14_Test_HMA_v3.11.md", "14");
        DOCUMENTS.put("15_Test_HRV_v2.6.md", "15");
        DOCUMENTS.put("17_Test_lab_v4.md", "17");
        DOCUMENTS.put("23_Test_LAB_v1.8.md", "23");
    }

    private Prompt2TestFiles() {
    }

    /** A system message with every part: a header, then per part its marker and one line of text. */
    static String systemMessage(List<String> parts) {
        StringBuilder text = new StringBuilder("# Test SM\n\nText above the first marker.\n\n");
        parts.forEach(part -> text.append(Prompt2Text.PART_MARK).append(part).append(" -->\n")
                .append("Instructions of ").append(part).append(".\n\n"));
        return text.toString();
    }

    /** A made-up document: every key Prompt 2 looks up for its code, doc 17 with one lab analysis. */
    static String document(String code) {
        if (code.equals("17")) {
            return "# 17 Test\nKEY: 17:LAB_INDEX | lab index\n| Nr | Naam | Type | Module |\n|---|---|---|---|\n"
                    + "| 1 | Test analyse | blood | A4d |\n";
        }
        StringBuilder text = new StringBuilder("# " + code + " Test\n");
        Prompt2Release.LOOKED_UP_KEYS.getOrDefault(code, List.of(code + ":1"))
                .forEach(key -> text.append("KEY: ").append(key).append(" | section\n## ").append(key)
                        .append("\nText of ").append(key).append(".\n\n"));
        return text.toString();
    }

    /** The made-up package: file name → [role, text]. */
    static Map<String, String[]> files() {
        Map<String, String[]> files = new LinkedHashMap<>();
        files.put(SM, new String[]{Prompt2Release.SYSTEM_MESSAGE, systemMessage(Prompt2Release.PARTS)});
        Prompt2Release.STEPS.forEach(step -> files.put(step + "_answer_contract.json",
                new String[]{Prompt2Release.ANSWER_CONTRACT, CONTRACT}));
        files.put(PRODUCTION, new String[]{Prompt2Release.SCHEMA, CONTRACT});
        files.put(DEBUG, new String[]{Prompt2Release.SCHEMA_DEBUG, CONTRACT});
        files.put(PROMPT3, new String[]{Prompt2Release.SCHEMA_PROMPT3, CONTRACT});
        files.put(TEXTS, new String[]{Prompt2Release.TEXTS, Prompt2TestTexts.JSON});
        DOCUMENTS.forEach((file, code) -> files.put(file, new String[]{Prompt2Release.DOCUMENT, document(code)}));
        return files;
    }

    static List<Prompt2Release.FileText> texts(Map<String, String[]> files) {
        return files.entrySet().stream()
                .map(file -> new Prompt2Release.FileText(file.getValue()[0], file.getKey(), file.getValue()[1])).toList();
    }

    /** The zip entries of a package: manifest.json plus the files. */
    static Map<String, byte[]> zipEntries(String release, Map<String, String[]> files) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        StringBuilder manifest = new StringBuilder("{\"prompt\":\"P2\",\"release\":\"" + release + "\",\"changes\":\"test\",\"files\":[");
        List<String> listed = new ArrayList<>();
        files.forEach((file, roleAndText) -> {
            listed.add("{\"file\":\"" + file + "\",\"role\":\"" + roleAndText[0] + "\"}");
            entries.put(file, roleAndText[1].getBytes(StandardCharsets.UTF_8));
        });
        manifest.append(String.join(",", listed)).append("]}");
        entries.put("manifest.json", manifest.toString().getBytes(StandardCharsets.UTF_8));
        return entries;
    }

    /** Jan's package folder (PROMPT2_PACKAGE_DIR); the test is skipped when it is not set. */
    static Path janPackage() {
        return Prompt1TestFiles.dir("PROMPT2_PACKAGE_DIR");
    }

    /** The file with the texts of Jan's scripts (PROMPT2_TEXTS); the test is skipped when it is not set. */
    private static Path textsFile() {
        String file = System.getenv("PROMPT2_TEXTS");
        org.junit.jupiter.api.Assumptions.assumeTrue(file != null && Files.isRegularFile(Path.of(file)), "PROMPT2_TEXTS is not set");
        return Path.of(file);
    }

    /** Jan's Prompt 2 files as a release: his Prompt 2 folder and documents, 05/06/07/R3 from KNOWLEDGE_MARKDOWN_DIR. */
    static Map<String, String[]> janFiles() throws IOException {
        Path root = janPackage();
        Path shared = Prompt1TestFiles.dir("KNOWLEDGE_MARKDOWN_DIR");
        Path p2 = root.resolve("Prompt 2").resolve("input").resolve("actueel");
        Map<String, String[]> files = new LinkedHashMap<>();
        files.put(SM, new String[]{Prompt2Release.SYSTEM_MESSAGE, Files.readString(p2.resolve(SM))});
        for (String step : Prompt2Release.STEPS) {
            String name = step + "_answer_contract.json";
            files.put(name, new String[]{Prompt2Release.ANSWER_CONTRACT, Files.readString(p2.resolve(name))});
        }
        files.put(PRODUCTION, new String[]{Prompt2Release.SCHEMA, Files.readString(p2.resolve(PRODUCTION))});
        files.put(DEBUG, new String[]{Prompt2Release.SCHEMA_DEBUG, Files.readString(p2.resolve(DEBUG))});
        files.put(PROMPT3, new String[]{Prompt2Release.SCHEMA_PROMPT3, Files.readString(p2.resolve(PROMPT3))});
        files.put(TEXTS, new String[]{Prompt2Release.TEXTS, Files.readString(textsFile())});
        for (Path document : documents(root.resolve("documents"), List.of("14", "15", "17", "23"))) {
            files.put(document.getFileName().toString(), new String[]{Prompt2Release.DOCUMENT, Files.readString(document)});
        }
        for (Path document : documents(shared, Prompt2Release.SHARED_CODES)) {
            files.put(document.getFileName().toString(), new String[]{Prompt2Release.DOCUMENT, Files.readString(document)});
        }
        return files;
    }

    /** The made-up package as a release. */
    static Prompt2Release release() {
        return Prompt2Release.of(null, "test", texts(files()));
    }

    /** Jan's Prompt 2 files as a release. */
    static Prompt2Release janRelease() throws IOException {
        return Prompt2Release.of(null, "jan", texts(janFiles()));
    }

    /** A case folder of Jan's examples (KLAAS_TEST_01, ISABELL_TEST_01): its Prompt 1 runs, core runs and Prompt 2 output. */
    static Path janCase(String caseId) {
        return janPackage().resolve("voorbeelden").resolve("OpenAI MCP server").resolve("werkbestanden").resolve(caseId);
    }

    /** The client folder of a case in Jan's "client input data": the one whose clients.json names the case. */
    static Path janClientDir(String caseId) throws IOException {
        try (Stream<Path> listing = Files.list(janPackage().resolve("voorbeelden").resolve("client input data"))) {
            for (Path dir : listing.filter(path -> Files.isRegularFile(path.resolve("clients.json"))).sorted().toList()) {
                String clients = Files.readString(dir.resolve("clients.json")).replace("\uFEFF", "");
                if (caseId.equals(MAPPER.readTree(clients).path("case_id").asText())) {
                    return dir;
                }
            }
        }
        throw new IllegalStateException("no client folder for " + caseId);
    }

    /** One of Jan's module runs (p2_modules_runNN) of a case. */
    static Path janModuleRun(String caseId, String run) {
        return janCase(caseId).resolve("Prompt 2 output").resolve(run);
    }

    /** The lock Jan's find_lock saw for A4e run NN: per module the newest earlier module run that has its JSON. */
    static Map<String, Prompt2A4e.Locked> janLock(String caseId, int runNumber) throws IOException {
        Map<String, Prompt2A4e.Locked> lock = new LinkedHashMap<>();
        for (String module : Prompt2A4e.MODULES) {
            for (int n = runNumber - 1; n > 0 && !lock.containsKey(module); n--) {
                Path dir = janModuleRun(caseId, String.format("p2_modules_run%02d", n));
                if (Files.exists(dir.resolve(module + ".json"))) {
                    lock.put(module, new Prompt2A4e.Locked(dir.getFileName().toString(), janModule(dir, module)));
                }
            }
        }
        return lock;
    }

    /** Jan's A4e module run NN of a case. */
    static Prompt2A4e.Locked janA4e(String caseId, int runNumber) throws IOException {
        String run = String.format("p2_modules_run%02d", runNumber);
        return new Prompt2A4e.Locked(run, janModule(janModuleRun(caseId, run), "A4e"));
    }

    /** Jan's core run (p2_runNN) of a case, made on A4e run NN: its name, output.json and output_controle.json. */
    static Prompt2A5.Core janCore(String caseId, String coreRun, int a4eRun) throws IOException {
        Path dir = janCase(caseId).resolve(coreRun);
        return new Prompt2A5.Core(coreRun, MAPPER.readTree(Files.readString(dir.resolve("output.json"))),
                MAPPER.readTree(Files.readString(dir.resolve("output_controle.json"))), String.format("p2_modules_run%02d", a4eRun));
    }

    /** The client file of a source type (personal_data, intake_questionnaire) of a run, by its manifest name. */
    static com.fasterxml.jackson.databind.JsonNode janClientFile(String caseId, String run, String sourceType) throws IOException {
        for (Map<String, String> m : Prompt1Tsv.rows(Files.readString(janCase(caseId).resolve(run).resolve("manifest.tsv")))) {
            if (sourceType.equals(m.get("source_type"))) {
                return MAPPER.readTree(Files.readString(janClientDir(caseId).resolve(m.get("source_name"))).replace("\uFEFF", ""));
            }
        }
        throw new IllegalStateException(run + " has no " + sourceType);
    }

    /**
     * A module of one of Jan's runs: its JSON, the answers of its turns (A4a) and, for A4e, the files the core run
     * reads (A4e_bronnen_controle.tsv, A4e_prompt1_bron.json).
     */
    static Prompt2Turns.ModuleRun janModule(Path dir, String module) throws IOException {
        Map<String, String> files = new LinkedHashMap<>();
        try (Stream<Path> listing = Files.list(dir)) {
            for (Path path : listing.filter(path -> path.getFileName().toString().endsWith(".answer.json")).toList()) {
                files.put(path.getFileName().toString(), Prompt2Text.read(Files.readString(path)));
            }
        }
        for (String name : List.of(module + "_bronnen_controle.tsv", module + "_prompt1_bron.json")) {
            if (Files.exists(dir.resolve(name))) {
                files.put(name, Files.readString(dir.resolve(name)));
            }
        }
        ObjectNode output = (ObjectNode) MAPPER.readTree(Files.readString(dir.resolve(module + ".json")));
        return new Prompt2Turns.ModuleRun(output, output.path("module_lock_status").asText(), files);
    }

    /** The working files of one of Jan's Prompt 1 runs of a case (pg_runNN), name → text, without its prompts. */
    static Map<String, String> janBasisFiles(String caseId, String basisRun) throws IOException {
        Map<String, String> files = new LinkedHashMap<>();
        try (Stream<Path> list = Files.list(janCase(caseId).resolve(basisRun))) {
            for (Path file : list.filter(path -> Files.isRegularFile(path)).sorted().toList()) {
                files.put(file.getFileName().toString(), Files.readString(file));
            }
        }
        return files;
    }

    /** A Prompt 1 run's two client files by their manifest names (Jan's client_folder takes the basis run's own files). */
    static List<Prompt1ExperimentService.IntakeFile> janIntake(String caseId, String basisRun) throws IOException {
        Path clientDir = janClientDir(caseId);
        List<Prompt1ExperimentService.IntakeFile> files = new ArrayList<>();
        for (Map<String, String> m : Prompt1Tsv.rows(Files.readString(janCase(caseId).resolve(basisRun).resolve("manifest.tsv")))) {
            files.add(new Prompt1ExperimentService.IntakeFile(m.get("source_name"), Files.readAllBytes(clientDir.resolve(m.get("source_name")))));
        }
        return files;
    }

    /** The client's module files in the order of his clients.json (personal data and intake have no module; a PDF gets a stub). */
    static Prompt2ClientInput janClientInput(String caseId) throws IOException {
        Path clientDir = janClientDir(caseId);
        List<Prompt2ClientInput.ClientFile> files = new ArrayList<>();
        JsonNode clients = MAPPER.readTree(Files.readString(clientDir.resolve("clients.json")).replace("\uFEFF", ""));
        for (JsonNode file : clients.path("files")) {
            if (file.hasNonNull("module")) {
                String name = file.path("file").asText();
                ObjectNode document = name.endsWith(".json") ? (ObjectNode) MAPPER.readTree(Files.readString(clientDir.resolve(name)))
                        : MAPPER.createObjectNode().put("document_type", "pdf");  // the HRV PDF: A4c is not ported yet
                files.add(new Prompt2ClientInput.ClientFile(file.path("client_file_id").asText(), file.path("module").asText(), document));
            }
        }
        return Prompt2ClientInput.of("Test", files);
    }

    /**
     * The Prompt 1 runner on the v0.157 sources for a replay of one of Jan's core runs: his run date, his efforts, and
     * the given caller (null when the test passes its own model).
     */
    static Prompt1TurnRunService turnRunService(Prompt1OpenAiCaller caller, Path sources, Prompt1RunFiles runFiles, Path janCoreRun)
            throws Exception {
        Map<String, Prompt1SourcePackageService.DocumentSections> documents = new TreeMap<>(Prompt1SourcePackageService.selectVersions(
                Prompt1SourcePackageServiceTest.readLikeTheLoader(sources), Map.of()));
        Prompt1SourcePackageService packages = org.mockito.Mockito.mock(Prompt1SourcePackageService.class);
        org.mockito.Mockito.when(packages.readKeys(org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> Prompt1SourcePackageService.readKeys(documents, call.getArgument(0)));
        org.mockito.Mockito.when(packages.documents(org.mockito.ArgumentMatchers.any())).thenReturn(documents);
        Prompt1TurnRunService service = new Prompt1TurnRunService(caller, packages, runFiles);
        String runDate = MAPPER.readTree(Files.readString(janCoreRun.resolve("output_controle.json"))).path("current_run_date").asText();
        org.springframework.test.util.ReflectionTestUtils.setField(service, "clock", java.time.Clock.fixed(
                java.time.LocalDate.parse(runDate).atStartOfDay(java.time.ZoneOffset.UTC).toInstant(), java.time.ZoneOffset.UTC));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "effort", "A1=high,A2=high,rest=medium");
        org.springframework.test.util.ReflectionTestUtils.setField(service, "cConcurrency", 5);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "maxTries", 3);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "model", "replay");
        return service;
    }

    /** The one document per code in a folder (the folder holds one version of each). */
    private static List<Path> documents(Path folder, List<String> codes) throws IOException {
        try (Stream<Path> listing = Files.list(folder)) {
            List<Path> found = listing.filter(path -> Prompt2Release.documentName(path.getFileName().toString())
                    .filter(name -> codes.contains(name.code())).isPresent()).sorted().toList();
            if (found.size() != codes.size()) {
                throw new IllegalStateException(folder + " should hold one version of each of " + codes + ", found " + found.size());
            }
            return found;
        }
    }
}
