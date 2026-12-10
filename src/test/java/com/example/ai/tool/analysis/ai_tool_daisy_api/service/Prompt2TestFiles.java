package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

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

    static final String SM = "DAISY_Prompt_2_v01.md";
    static final String PRODUCTION = "Structured_JSON_Prompt_2_production_v1.json";
    static final String DEBUG = "Structured_JSON_Prompt_2_debug_v1.json";
    static final String PROMPT3 = "Structured_JSON_Prompt_2_to_3_v2.json";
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
        for (Path document : documents(root.resolve("documents"), List.of("14", "15", "17", "23"))) {
            files.put(document.getFileName().toString(), new String[]{Prompt2Release.DOCUMENT, Files.readString(document)});
        }
        for (Path document : documents(shared, Prompt2Release.SHARED_CODES)) {
            files.put(document.getFileName().toString(), new String[]{Prompt2Release.DOCUMENT, Files.readString(document)});
        }
        return files;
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
