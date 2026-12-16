package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt1RunFileEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.Prompt1RunFileRepository;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1ExperimentService.IntakeFile;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireDto;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Jan's release files for the tests. They are confidential, so they are not in the repository: the tests read the
 * turn configuration from PROMPT1_TURNS_CONFIG (a local copy of e.g. turns-v0157.json) and the other release files
 * from KNOWLEDGE_MARKDOWN_DIR, and are skipped when these are not set, like the replay tests.
 */
final class Prompt1TestFiles {

    /** The files of the current release (P1-v0.157, backend v09w). */
    static final String RELEASE = "P1-v0.157";
    static final String SYSTEM_MESSAGE = "DAISY_Prompt_1_v0.157_compact.md";
    static final String DOC18 = "18_werkbestanden_format.md";
    static final String SCHEMA = "Structured_JSON_Prompt_1_production_v1.json";
    static final String B2_MATRIX = "07_B2_matrix.tsv";

    private Prompt1TestFiles() {
    }

    /** A folder named by an environment variable; the test is skipped when it is not set. */
    static Path dir(String variable) {
        String value = System.getenv(variable);
        Assumptions.assumeTrue(value != null && Files.isDirectory(Path.of(value)), variable + " not set");
        return Path.of(value);
    }

    static Path turnConfigFile() {
        String path = System.getenv("PROMPT1_TURNS_CONFIG");
        Assumptions.assumeTrue(path != null && !path.isBlank() && Files.isRegularFile(Path.of(path)),
                "PROMPT1_TURNS_CONFIG not set: Jan's turn configuration is not in the repository");
        return Path.of(path);
    }

    static Prompt1TurnConfig turnConfig() throws IOException {
        return Prompt1TurnConfig.load(turnConfigFile().toString());
    }

    /** The current release from the local files, as a run uses it (document versions as given). */
    static Prompt1Release release(Path sources, Map<String, String> documentVersions) throws IOException {
        return Prompt1Release.of(null, RELEASE, Files.readAllBytes(turnConfigFile()),
                Files.readString(sources.resolve(SYSTEM_MESSAGE)), SYSTEM_MESSAGE,
                Files.readString(sources.resolve(DOC18)), Files.readString(sources.resolve(SCHEMA)),
                Files.readString(sources.resolve(B2_MATRIX)), documentVersions);
    }

    /** The SM version of an SM text or an SM cut: its "VERSION: 0.157 — …" line up to the dash ("" when absent). */
    static String smVersion(String sm) {
        return sm.lines().filter(line -> line.startsWith("VERSION:")).findFirst()
                .map(line -> line.substring("VERSION:".length()).split("—")[0].strip()).orElse("");
    }

    /**
     * Whether the replay run used the SM version of our release. Jan's example runs can be one SM version older
     * (pg_run45: v0.156) than the release (v0.157): then the SM cut cannot be identical, and the replays compare every
     * file and message except the SM text.
     */
    static boolean sameSmAsRun(Path replay, String releaseSm) throws IOException {
        return smVersion(Files.readString(replay.resolve("prompts/A1.sm.txt"))).equals(smVersion(releaseSm));
    }

    /**
     * The client files of a replay in Jan's order: the personal data ("…persoonlijke_gegevens…json"), then the intake
     * questionnaire ("…intake_vragenlijst.json"), found by name in the intake folder (Klaas, Isabell, …).
     */
    static List<IntakeFile> intakeFiles(Path dir) throws IOException {
        List<IntakeFile> files = new ArrayList<>();
        for (String part : List.of("persoonlijke_gegevens", "intake_vragenlijst")) {
            try (var listing = Files.list(dir)) {
                Path file = listing.filter(p -> p.getFileName().toString().contains(part) && p.toString().endsWith(".json"))
                        .findFirst().orElseThrow(() -> new IllegalStateException("no *" + part + "*.json in PROMPT1_INTAKE_DIR"));
                files.add(new IntakeFile(file.getFileName().toString(), Files.readAllBytes(file)));
            }
        }
        return files;
    }

    /** A working-file repository that keeps the files in a map (run ID + "/" + name → file). */
    static Prompt1RunFileRepository repository(Map<String, Prompt1RunFileEntity> stored) {
        Prompt1RunFileRepository repository = org.mockito.Mockito.mock(Prompt1RunFileRepository.class);
        org.mockito.Mockito.when(repository.findByRunIdAndName(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> Optional.ofNullable(stored.get(call.getArgument(0) + "/" + call.getArgument(1))));
        org.mockito.Mockito.when(repository.upsert(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
            stored.put(call.getArgument(0) + "/" + call.getArgument(1), Prompt1RunFileEntity.builder()
                    .runId(call.getArgument(0)).name(call.getArgument(1)).content(call.getArgument(2))
                    .updatedAt(call.getArgument(3)).build());
            return 1;
        });
        org.mockito.Mockito.when(repository.findNamesOfRun(org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> stored.values().stream()
                .filter(file -> file.getRunId().equals(call.getArgument(0))).map(file -> file.getName()).sorted().toList());
        org.mockito.Mockito.when(repository.findByRunIdOrderByNameAsc(org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> stored.values().stream()
                .filter(file -> file.getRunId().equals(call.getArgument(0)))
                .sorted(Comparator.comparing(file -> file.getName())).toList());
        org.mockito.Mockito.when(repository.findByRunIdAndNameNotLikeOrderByNameAsc(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> stored.values().stream()
                .filter(file -> file.getRunId().equals(call.getArgument(0))
                        && !file.getName().startsWith(call.<String>getArgument(1).replace("%", "")))
                .sorted(Comparator.comparing(file -> file.getName())).toList());
        return repository;
    }

    /** A mapper that ignores unknown fields, as the questionnaire definition has more than its DTOs. */
    static final ObjectMapper LENIENT = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    /** The repo's MyHealth Intake (Adult) definition (in the repository: it holds no client data). */
    static QuestionnaireDto intakeQuestionnaire() throws IOException {
        try (InputStream in = Prompt1TestFiles.class.getResourceAsStream("/questionnaires/my-health-intake-adult.json")) {
            return LENIENT.readValue(in, QuestionnaireDto.class);
        }
    }

    /** The JSON Schema of the production output.json. */
    static JsonNode productionSchema(Path sources) throws IOException {
        return Prompt1ProductionJson.schema(Files.readString(sources.resolve(SCHEMA)));
    }
}
