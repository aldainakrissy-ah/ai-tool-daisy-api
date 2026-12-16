package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.ReleaseReport.Check;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A Prompt 2 release: which files it needs, how they are read and checked, and (with Jan's package) that the parts
 * and document sections are exactly the texts his recorded runs sent. No file content is printed.
 */
class Prompt2ReleaseTest {

    private static Prompt2Release release(Map<String, String[]> files) {
        return Prompt2Release.of(null, "P2-test", Prompt2TestFiles.texts(files));
    }

    private static String problem(Map<String, String[]> files) {
        return assertThrows(IllegalArgumentException.class, () -> release(files)).getMessage();
    }

    private static Check check(Prompt2Release release, String name) {
        return Prompt2Release.checks(release).stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void aCompleteReleaseIsReadAndPassesItsChecks() {
        Prompt2Release release = release(Prompt2TestFiles.files());

        assertEquals(Prompt2Release.PARTS, List.copyOf(release.parts().keySet()));
        assertEquals("Instructions of P2_core.\n\n", release.parts().get("P2_core"));
        assertEquals(Prompt2Release.STEPS, List.copyOf(release.answerContracts().keySet()));
        assertEquals(Map.of("05", "v6", "06", "v12", "07", "v9", "14", "v3.11", "15", "v2.6", "17", "v4",
                "23", "v1.8", "R3", "v07"), release.documentVersions());
        assertEquals("## 14:BIJLAGE_A\nText of 14:BIJLAGE_A.", release.documentKey("14", "14:BIJLAGE_A"));
        assertNull(release.documentKey("99", "99:1"));
        List<Check> checks = Prompt2Release.checks(release);
        assertTrue(checks.stream().allMatch(c -> c.ok()), () -> checks.toString());
    }

    @Test
    void missingAndUnexpectedFilesAreNamed() {
        Map<String, String[]> files = Prompt2TestFiles.files();
        files.remove(Prompt2TestFiles.SM);
        files.remove("A5_answer_contract.json");
        files.remove(Prompt2TestFiles.TEXTS);
        files.remove("14_Test_HMA_v3.11.md");
        files.put("08_Extra_v1.md", new String[]{Prompt2Release.DOCUMENT, "x"});
        files.put("notes.md", new String[]{Prompt2Release.DOCUMENT, "x"});
        files.put("A6_answer_contract.json", new String[]{Prompt2Release.ANSWER_CONTRACT, "{}"});
        files.put("second.json", new String[]{Prompt2Release.SCHEMA, "{}"});
        files.put("15_Other_v2.7.md", new String[]{Prompt2Release.DOCUMENT, "x"});

        String problem = problem(files);

        for (String expected : List.of("no system_message file", "no texts file", "more than one schema file", "no answer contract A5",
                "A6_answer_contract.json: not named like", "no document 14", "08_Extra_v1.md: document 08 is not read",
                "notes.md: not named like", "more than one document 15")) {
            assertTrue(problem.contains(expected), expected + " in: " + problem);
        }
    }

    @Test
    void aSystemMessageMustHaveEveryPartOnce() {
        Map<String, String[]> files = Prompt2TestFiles.files();
        List<String> parts = new ArrayList<>(Prompt2Release.PARTS);
        parts.remove("A5");
        parts.add("A4b");
        parts.add("A6");
        files.put(Prompt2TestFiles.SM, new String[]{Prompt2Release.SYSTEM_MESSAGE, Prompt2TestFiles.systemMessage(parts)});

        String problem = problem(files);

        assertTrue(problem.contains("part A5 is missing"), problem);
        assertTrue(problem.contains("part A4b appears more than once"), problem);
        assertTrue(problem.contains("unknown part A6"), problem);
    }

    @Test
    void aJsonFileMustBeAnObject() {
        Map<String, String[]> files = Prompt2TestFiles.files();
        files.put("A4c_answer_contract.json", new String[]{Prompt2Release.ANSWER_CONTRACT, "{not json"});
        files.put(Prompt2TestFiles.DEBUG, new String[]{Prompt2Release.SCHEMA_DEBUG, "[]"});

        String problem = problem(files);

        assertTrue(problem.contains("A4c_answer_contract.json cannot be read as JSON"), problem);
        assertTrue(problem.contains(Prompt2TestFiles.DEBUG + " is not a JSON object"), problem);
    }

    @Test
    void theChecksNameAnAcceptingSchemaAMissingKeyAndAnEmptyLabList() {
        Map<String, String[]> files = Prompt2TestFiles.files();
        files.put("A4e_answer_contract.json", new String[]{Prompt2Release.ANSWER_CONTRACT, "{\"type\":\"object\"}"});
        files.put("15_Test_HRV_v2.6.md", new String[]{Prompt2Release.DOCUMENT,
                Prompt2TestFiles.document("15").replace("KEY: 15:8.7 |", "KEY: 15:8.7x |")});
        files.put("17_Test_lab_v4.md", new String[]{Prompt2Release.DOCUMENT, "# 17\n| Nr | Naam | Type | Module |\n"});

        Prompt2Release release = release(files);

        Check formats = check(release, "answer contracts and schemas refuse an empty answer");
        assertFalse(formats.ok());
        assertTrue(formats.detail().contains("A4e answer contract"), formats.detail());
        Check keys = check(release, "documents have the keys Prompt 2 looks up");
        assertFalse(keys.ok());
        assertTrue(keys.detail().contains("1 not found: [15:8.7]"), keys.detail());
        assertFalse(check(release, "doc 17 lists lab analyses").ok());
    }

    /** Jan's package with the shared documents of P1-v0.157: every check passes. */
    @Test
    void jansPackageIsReadAndPassesItsChecks() throws Exception {
        Prompt2Release release = release(Prompt2TestFiles.janFiles());

        List<Check> checks = Prompt2Release.checks(release);
        assertTrue(checks.stream().allMatch(c -> c.ok()), () -> checks.stream().filter(c -> !c.ok()).toList().toString());
        assertEquals(Map.of("05", "v6", "06", "v12", "07", "v9", "14", "v3.11", "15", "v2.6", "17", "v4",
                "23", "v1.8", "R3", "v07"), release.documentVersions());
    }

    /**
     * The runs Jan's two final results rest on (README_setup_Prompt2.md): every system message part they recorded
     * ({@code <turn>.sm.txt}) is the part as we cut it. Run 18's A4a and A4d turns are older than the current SM
     * (Klaas's final uses A4a from run 38 and A4d from run 27), so only its A4b and A4c turns are compared.
     */
    @Test
    void thePartsAreTheTextsJansRunsSent() throws Exception {
        Prompt2Release release = release(Prompt2TestFiles.janFiles());
        Path output = Prompt2TestFiles.janPackage().resolve("voorbeelden").resolve("OpenAI MCP server").resolve("werkbestanden");
        Map<String, List<String>> runs = Map.of(
                "KLAAS_TEST_01/Prompt 2 output/p2_modules_run18", List.of("A4b", "A4c"),
                "KLAAS_TEST_01/Prompt 2 output/p2_modules_run27", List.of("A4d"),
                "KLAAS_TEST_01/Prompt 2 output/p2_modules_run38", List.of("A4a"),
                "KLAAS_TEST_01/Prompt 2 output/p2_modules_run39", List.of("A4e"),
                "KLAAS_TEST_01/Prompt 2 output/p2_modules_run40", List.of("A5"),
                "ISABELL_TEST_01/Prompt 2 output/p2_modules_run04", List.of("A4a", "A4b", "A4c"),
                "ISABELL_TEST_01/Prompt 2 output/p2_modules_run05", List.of("A4e"),
                "ISABELL_TEST_01/Prompt 2 output/p2_modules_run06", List.of("A5"));
        Map<String, Integer> compared = new TreeMap<>();
        for (Map.Entry<String, List<String>> run : runs.entrySet()) {
            try (Stream<Path> listing = Files.list(output.resolve(run.getKey()))) {
                for (Path file : listing.filter(path -> path.getFileName().toString().endsWith(".sm.txt")).toList()) {
                    String part = file.getFileName().toString().split("[_.]")[0];
                    if (run.getValue().contains(part)) {
                        assertTrue(Files.readString(file).equals(release.parts().get(part)),
                                () -> run.getKey() + "/" + file.getFileName() + " differs from part " + part);
                        compared.merge(part, 1, (a, b) -> a + b);
                    }
                }
            }
        }
        assertEquals(Set.of("A4a", "A4b", "A4c", "A4d", "A4e", "A5"), compared.keySet(), () -> compared.toString());
    }

    /** Every document section in Jan's recorded A4b, A4c and A4d prompts is the section as we take it by key. */
    @Test
    void theDocumentSectionsAreTheTextsJansRunsSent() throws Exception {
        Prompt2Release release = release(Prompt2TestFiles.janFiles());
        Path klaas = Prompt2TestFiles.janPackage().resolve("voorbeelden").resolve("OpenAI MCP server")
                .resolve("werkbestanden").resolve("KLAAS_TEST_01").resolve("Prompt 2 output");
        Pattern keyLine = Pattern.compile("^KEY: (\\S+)$", Pattern.MULTILINE);
        int keys = 0;
        for (String[] run : List.of(new String[]{"p2_modules_run18", "A4b", "14"}, new String[]{"p2_modules_run18", "A4c", "15"},
                new String[]{"p2_modules_run27", "A4d", "23"})) {
            try (Stream<Path> listing = Files.list(klaas.resolve(run[0]))) {
                List<Path> prompts = listing.filter(path -> path.getFileName().toString().startsWith(run[1])
                        && path.getFileName().toString().endsWith(".prompt.txt")).toList();
                assertFalse(prompts.isEmpty(), run[0] + " " + run[1]);
                for (Path prompt : prompts) {
                    String text = Files.readString(prompt);
                    Matcher key = keyLine.matcher(text);
                    while (key.find()) {
                        String section = release.documentKey(run[2], key.group(1));
                        assertNotNull(section, prompt.getFileName() + ": " + key.group(1));
                        assertTrue(text.contains("KEY: " + key.group(1) + "\n" + section),
                                prompt.getFileName() + ": section " + key.group(1) + " differs");
                        keys++;
                    }
                }
            }
        }
        assertEquals(27 + 35 + 6 * 21, keys, "every key line of the recorded prompts is compared");
    }
}
