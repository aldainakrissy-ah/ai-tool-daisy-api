package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.PromptReleaseEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.PromptReleaseEntity.Status;
import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.PromptReleaseFileEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.ReleaseReport;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.PromptReleaseFileRepository;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.PromptReleaseRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * The release store: package checks, nothing stored for a refused package, activation and rollback, and
 * Jan's v0.157 files as a release that a run reads back unchanged (when KNOWLEDGE_MARKDOWN_DIR and
 * PROMPT1_TURNS_CONFIG are set). No file content is printed.
 */
class ReleaseStoreServiceTest {

    private static final String SM = Prompt1TestFiles.SYSTEM_MESSAGE;
    private static final String DOC18 = Prompt1TestFiles.DOC18;
    private static final String SCHEMA = Prompt1TestFiles.SCHEMA;
    private static final String MATRIX = Prompt1TestFiles.B2_MATRIX;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<String, PromptReleaseEntity> releases = new LinkedHashMap<>();
    private final List<PromptReleaseFileEntity> files = new ArrayList<>();
    private KnowledgeLoaderService knowledgeLoader;
    private Prompt1SourcePackageService sourcePackageService;
    private PromptReleaseRepository releaseRepository;
    private PromptReleaseFileRepository fileRepository;
    private ReleaseStoreService store;

    @BeforeEach
    void setUp() {
        releaseRepository = mock(PromptReleaseRepository.class);
        when(releaseRepository.save(any())).thenAnswer(call -> {
            PromptReleaseEntity release = call.getArgument(0);
            releases.put(release.getId(), release);
            return release;
        });
        when(releaseRepository.findById(anyString())).thenAnswer(call -> Optional.ofNullable(releases.get(call.<String>getArgument(0))));
        when(releaseRepository.findByPromptAndName(anyString(), anyString())).thenAnswer(call -> releases.values().stream()
                .filter(r -> r.getPrompt().equals(call.getArgument(0)) && r.getName().equals(call.getArgument(1))).findFirst());
        when(releaseRepository.findByPromptAndStatus(anyString(), any())).thenAnswer(call -> releases.values().stream()
                .filter(r -> r.getPrompt().equals(call.getArgument(0)) && r.getStatus() == call.getArgument(1)).toList());
        when(releaseRepository.findFirstByPromptAndStatus(anyString(), any())).thenAnswer(call -> releases.values().stream()
                .filter(r -> r.getPrompt().equals(call.getArgument(0)) && r.getStatus() == call.getArgument(1)).findFirst());
        fileRepository = mock(PromptReleaseFileRepository.class);
        when(fileRepository.save(any())).thenAnswer(call -> {
            files.add(call.getArgument(0));
            return call.getArgument(0);
        });
        when(fileRepository.findByReleaseIdOrderByFileNameAsc(anyString())).thenAnswer(call -> files.stream()
                .filter(f -> f.getReleaseId().equals(call.getArgument(0)))
                .sorted(Comparator.comparing(f -> f.getFileName())).toList());
        knowledgeLoader = mock(KnowledgeLoaderService.class);
        when(knowledgeLoader.conflicts(anyList())).thenReturn(List.of());
        sourcePackageService = mock(Prompt1SourcePackageService.class);
        store = new ReleaseStoreService(releaseRepository, fileRepository, knowledgeLoader, new MarkdownSourceReader(),
                new KnowledgeSectionSplitter(), sourcePackageService, objectMapper);
    }

    static byte[] zip(Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** A stored release, as an earlier upload left it. */
    private String stored(String name, Status status) {
        PromptReleaseEntity release = PromptReleaseEntity.builder().id(UUID.randomUUID().toString()).prompt("P1")
                .name(name).status(status).manifest("{}").createdAt(java.time.LocalDateTime.now()).build();
        releases.put(release.getId(), release);
        return release.getId();
    }

    @Test
    void anUploadThatIsNotAReleasePackageIsRefused() throws Exception {
        assertThrows(ReleaseStoreService.BadPackageException.class, () -> store.upload(utf8("not a zip")));
        assertThrows(ReleaseStoreService.BadPackageException.class,
                () -> store.upload(zip(Map.of("readme.txt", utf8("no manifest")))));
        assertThrows(ReleaseStoreService.BadPackageException.class,
                () -> store.upload(zip(Map.of("manifest.json", utf8("{not json")))));
        assertThrows(ReleaseStoreService.BadPackageException.class,
                () -> store.upload(zip(Map.of("a/x.md", utf8("1"), "b/x.md", utf8("2"), "manifest.json", utf8("{}")))),
                "two files with one name in different folders");
        assertTrue(releases.isEmpty());
    }

    @Test
    void folderNamesInsideTheZipAreIgnored() throws Exception {
        Map<String, byte[]> entries = ReleaseStoreService.unzip(zip(Map.of("P1-v0.136/manifest.json", utf8("{}"),
                "__MACOSX/._manifest.json", utf8("x"), "P1-v0.136/.DS_Store", utf8("x"))));
        assertEquals(Set.of("manifest.json"), entries.keySet());
    }

    @Test
    void onlyPrompt1AndPrompt2ReleasesAreStored() throws Exception {
        ReleaseReport other = store.upload(zip(Map.of("manifest.json",
                utf8("{\"prompt\":\"P3\",\"release\":\"P3-v1\",\"files\":[]}"))));

        assertFalse(other.passed());
        assertEquals("REJECTED", other.status());
        assertTrue(other.checks().stream().anyMatch(c -> !c.ok() && c.name().equals("supported prompt")));
        assertTrue(releases.isEmpty());
    }

    /** The shared documents of a Prompt 2 package, as a Prompt 1 release loaded them into the knowledge tables. */
    private void sharedDocumentsLoaded(Map<String, byte[]> entries) {
        entries.forEach((file, bytes) -> Prompt2Release.documentName(file)
                .filter(name -> Prompt2Release.SHARED_CODES.contains(name.code()))
                .ifPresent(name -> when(knowledgeLoader.loadedSourceHash(name.code(), name.version()))
                        .thenReturn(Optional.of(Hashes.sha256(bytes)))));
    }

    @Test
    void aPrompt2ReleaseIsStoredWithItsDocumentsWholeAndRunsReadItBack() throws Exception {
        String activeP1 = stored("P1-v0.157", Status.ACTIVE);
        Map<String, byte[]> entries = Prompt2TestFiles.zipEntries("P2-test", Prompt2TestFiles.files());
        sharedDocumentsLoaded(entries);

        ReleaseReport report = store.upload(zip(entries));

        assertTrue(report.passed(), () -> report.checks().stream().filter(c -> !c.ok()).toList().toString());
        assertEquals("DRAFT", report.status());
        assertEquals(Map.of("05", "v6", "06", "v12", "07", "v9", "14", "v3.11", "15", "v2.6", "17", "v4",
                "23", "v1.8", "R3", "v07"), report.documentVersions());
        assertEquals(1 + 6 + 3 + 1 + 8, report.files().size());
        assertTrue(report.files().stream().filter(f -> f.role().equals("document")).allMatch(f -> f.documentCode() != null));
        assertTrue(files.stream().allMatch(f -> f.getContent() != null), "Prompt 2 keeps every file whole, documents too");
        verify(knowledgeLoader, never()).loadReleaseDocuments(anyString(), anyList());
        verify(sourcePackageService, never()).clearSnapshot();

        Prompt2ReleaseService releaseService = new Prompt2ReleaseService(releaseRepository, fileRepository);
        assertThrows(Prompt2NotReadyException.class, () -> releaseService.current(), "a draft is not active");
        store.activate(report.id());
        assertEquals(Status.ACTIVE, releases.get(activeP1).getStatus(), "activating Prompt 2 leaves Prompt 1 active");
        Prompt2Release release = releaseService.current();
        assertEquals("P2-test", release.name());
        assertEquals(Prompt2Release.of(null, "P2-test", Prompt2TestFiles.texts(Prompt2TestFiles.files())).parts(), release.parts());
        assertEquals(report.documentVersions(), release.documentVersions());
        assertSame(release, releaseService.byId(report.id()), "a stored release is read once");
        assertThrows(IllegalArgumentException.class, () -> releaseService.byId(activeP1), "a Prompt 1 release is not one");
    }

    @Test
    void aPrompt2ReleaseWhoseSharedDocumentsAreNotPrompt1sIsRefused() throws Exception {
        Map<String, byte[]> entries = Prompt2TestFiles.zipEntries("P2-test", Prompt2TestFiles.files());
        sharedDocumentsLoaded(entries);
        when(knowledgeLoader.loadedSourceHash("07", "v9")).thenReturn(Optional.of("another hash"));
        when(knowledgeLoader.loadedSourceHash("R3", "v07")).thenReturn(Optional.empty());

        ReleaseReport report = store.upload(zip(entries));

        assertFalse(report.passed());
        String detail = report.checks().stream().filter(c -> c.name().equals("shared documents are the ones Prompt 1 uses"))
                .findFirst().orElseThrow().detail();
        assertTrue(detail.contains("07 v9 has other content") && detail.contains("R3 v07 is not loaded"), detail);
        assertTrue(releases.isEmpty());
        assertTrue(files.isEmpty());
    }

    @Test
    void aPrompt2PackageThatCannotBeReadIsRefused() throws Exception {
        Map<String, String[]> packageFiles = Prompt2TestFiles.files();
        packageFiles.put(Prompt2TestFiles.SM, new String[]{"system_message",
                Prompt2TestFiles.systemMessage(Prompt2Release.PARTS.subList(0, 6))});
        packageFiles.put("turns.json", new String[]{"turn_config", "{}"});
        Map<String, byte[]> entries = Prompt2TestFiles.zipEntries("P2-test", packageFiles);
        sharedDocumentsLoaded(entries);

        ReleaseReport report = store.upload(zip(entries));

        assertFalse(report.passed());
        String failed = report.checks().stream().filter(c -> !c.ok()).map(c -> c.detail()).toList().toString();
        assertTrue(failed.contains("part A5 is missing"), failed);
        assertTrue(failed.contains("turns.json: unknown role 'turn_config'"), "a Prompt 1 role is not a Prompt 2 role: " + failed);
        assertTrue(releases.isEmpty());
    }

    @Test
    void aManifestThatGivesAnotherDocumentVersionThanTheFileNameIsRefused() throws Exception {
        Map<String, byte[]> entries = Prompt2TestFiles.zipEntries("P2-test", Prompt2TestFiles.files());
        sharedDocumentsLoaded(entries);
        entries.put("manifest.json", utf8(new String(entries.get("manifest.json"), StandardCharsets.UTF_8).replace(
                "{\"file\":\"14_Test_HMA_v3.11.md\",\"role\":\"document\"}",
                "{\"file\":\"14_Test_HMA_v3.11.md\",\"role\":\"document\",\"version\":\"v3.10\"}")));

        ReleaseReport report = store.upload(zip(entries));

        assertFalse(report.passed());
        assertTrue(report.checks().stream().anyMatch(c -> !c.ok() && c.detail().contains("manifest says null v3.10")),
                () -> report.checks().toString());
    }

    /** Jan's Prompt 2 package (p2 v0.47) with the shared documents of P1-v0.157 passes every check. */
    @Test
    void jansPrompt2ReleasePassesEveryCheck() throws Exception {
        Map<String, byte[]> entries = Prompt2TestFiles.zipEntries("P2-v01-p0.47", Prompt2TestFiles.janFiles());
        sharedDocumentsLoaded(entries);

        ReleaseReport report = store.upload(zip(entries));

        assertTrue(report.passed(), () -> report.checks().stream().filter(c -> !c.ok()).toList().toString());
        assertEquals(19, report.files().size());
    }

    @Test
    void aPackageThatFailsACheckStoresNothing() throws Exception {
        ReleaseReport incomplete = store.upload(zip(Map.of(
                "manifest.json", utf8("{\"prompt\":\"P1\",\"release\":\"P1-test\",\"files\":["
                        + "{\"file\":\"sm.md\",\"role\":\"system_message\"},{\"file\":\"extra.md\",\"role\":\"notes\"}]}"),
                "sm.md", utf8("text"), "unlisted.md", utf8("x"), "extra.md", utf8("x"))));
        assertFalse(incomplete.passed());
        String failed = incomplete.checks().stream().filter(check -> !check.ok()).map(check -> check.detail()).toList().toString();
        assertTrue(failed.contains("unknown role 'notes'"), failed);
        assertTrue(failed.contains("unlisted.md"), failed);
        assertTrue(failed.contains("no doc18 file"), failed);
        assertTrue(failed.contains("no reference document R3"), failed);

        assertTrue(releases.isEmpty(), "a refused package stores nothing");
        assertTrue(files.isEmpty());
        verify(knowledgeLoader, never()).loadReleaseDocuments(anyString(), anyList());
    }

    @Test
    void aReleaseNameIsUsedOnce() throws Exception {
        stored("P1-v0.136", Status.ACTIVE);

        ReleaseReport again = store.upload(zip(Map.of("manifest.json",
                utf8("{\"prompt\":\"P1\",\"release\":\"P1-v0.136\",\"files\":[]}"))));

        assertFalse(again.checks().stream().filter(c -> c.name().equals("release name is new")).findFirst().orElseThrow().ok());
        assertEquals(1, releases.size());
    }

    @Test
    void activatingRetiresTheActiveReleaseAndRollingBackActivatesAnOlderOne() {
        String v136 = stored("P1-v0.136", Status.DRAFT);
        String v137 = stored("P1-v0.137", Status.DRAFT);

        store.activate(v136);
        assertEquals(Status.ACTIVE, releases.get(v136).getStatus());
        store.activate(v137);
        assertEquals(Status.RETIRED, releases.get(v136).getStatus());
        assertEquals(Status.ACTIVE, releases.get(v137).getStatus());

        store.activate(v136);  // rollback
        assertEquals(Status.ACTIVE, releases.get(v136).getStatus());
        assertEquals(Status.RETIRED, releases.get(v137).getStatus());
        assertNotNull(releases.get(v136).getActivatedAt());
        assertTrue(store.activate("unknown").isEmpty());
    }

    /** Jan's v0.157 files as one package, as the manifest in sourceData/releases lists them. */
    private static Map<String, byte[]> janPackage(Path sources) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        StringBuilder manifest = new StringBuilder("{\"prompt\":\"P1\",\"release\":\"" + Prompt1TestFiles.RELEASE + "\",\"changes\":\"test\",\"files\":[");
        Map<String, String> roles = new LinkedHashMap<>();
        roles.put(SM, "system_message");
        roles.put(DOC18, "doc18");
        roles.put(SCHEMA, "schema");
        roles.put(MATRIX, "b2_matrix");
        try (var listing = Files.list(sources)) {
            listing.map(path -> path.getFileName().toString()).filter(name -> MarkdownSourceReader.isReferenceDocument(name))
                    .sorted().forEach(name -> roles.put(name, "reference"));
        }
        for (Map.Entry<String, String> role : roles.entrySet()) {
            entries.put(role.getKey(), Files.readAllBytes(sources.resolve(role.getKey())));
            manifest.append("{\"file\":\"").append(role.getKey()).append("\",\"role\":\"").append(role.getValue()).append("\"},");
        }
        entries.put("turns-v0157.json", Files.readAllBytes(Prompt1TestFiles.turnConfigFile()));
        manifest.append("{\"file\":\"turns-v0157.json\",\"role\":\"turn_config\"}]}");
        entries.put("manifest.json", utf8(manifest.toString()));
        return entries;
    }

    private static Path sources() {
        String dir = System.getenv("KNOWLEDGE_MARKDOWN_DIR");
        Assumptions.assumeTrue(dir != null && Files.isDirectory(Path.of(dir)), "KNOWLEDGE_MARKDOWN_DIR not set");
        return Path.of(dir);
    }

    @Test
    void jansReleasePassesEveryCheckAndARunReadsItBackUnchanged() throws Exception {
        Path sources = sources();
        ReleaseReport report = store.upload(zip(janPackage(sources)));

        assertTrue(report.passed(), () -> report.checks().stream().filter(c -> !c.ok()).toList().toString());
        assertEquals("DRAFT", report.status());
        assertEquals(Map.of("01", "v4", "02", "v04", "03", "v05", "05", "v6", "06", "v12", "07", "v9",
                "R3", "v07", "R4", "v6", "R5", "v5"), report.documentVersions());
        assertEquals(14, report.files().size());
        assertTrue(files.stream().filter(f -> f.getRole().equals("reference")).allMatch(f -> f.getContent() == null),
                "reference documents go to the knowledge tables, not into the release files");
        verify(knowledgeLoader).loadReleaseDocuments(eq(Prompt1TestFiles.RELEASE), argThat(documents -> documents.size() == 9));
        verify(sourcePackageService).clearSnapshot();

        store.activate(report.id());
        Prompt1Release release = new Prompt1ReleaseService(releaseRepository, fileRepository, sourcePackageService,
                objectMapper).current();
        assertEquals(Prompt1TestFiles.RELEASE, release.name());
        assertEquals(Files.readString(sources.resolve(SM)), release.systemMessage(), "the system message is unchanged");
        assertEquals(Files.readString(sources.resolve(DOC18)), release.doc18());
        assertEquals(Files.readString(sources.resolve(SCHEMA)), release.schemaText());
        assertEquals(Prompt1TestFiles.turnConfig(), release.config());
        assertEquals(report.documentVersions(), release.documentVersions());
    }

    @Test
    void aSystemMessageThatNoLongerMatchesTheTurnConfigurationIsRefused() throws Exception {
        Map<String, byte[]> entries = janPackage(sources());
        String firstDroppedLine = Prompt1TestFiles.turnConfig().s0Drop().get(0);
        String systemMessage = new String(entries.get(SM), StandardCharsets.UTF_8);
        entries.put(SM, utf8(systemMessage.replace("\n" + firstDroppedLine, "\nCHANGED " + firstDroppedLine)));

        ReleaseReport report = store.upload(zip(entries));

        assertFalse(report.passed());
        assertFalse(report.checks().stream().filter(c -> c.name().equals("system message cut per turn")).findFirst()
                .orElseThrow().ok());
        assertTrue(releases.isEmpty());
    }

    @Test
    void aChangedDocumentUnderAnExistingVersionIsRefused() throws Exception {
        when(knowledgeLoader.conflicts(anyList())).thenReturn(List.of("R3 v06"));

        ReleaseReport report = store.upload(zip(janPackage(sources())));

        assertFalse(report.passed());
        assertTrue(report.checks().stream().anyMatch(c -> !c.ok() && c.detail().contains("R3 v06")));
        assertTrue(releases.isEmpty());
    }
}
