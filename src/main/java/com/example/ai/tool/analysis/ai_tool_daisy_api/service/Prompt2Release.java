package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.ReleaseReport.Check;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import java.io.IOException;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Everything of Jan's that a Prompt 2 run reads, from one release (SM DAISY_Prompt_2_v01, code p2 v0.47): the
 * parts of the one Prompt 2 system message, the answer contracts of the steps A4a–A5, the three output schemas
 * (production output.json, output_controle.json, input_prompt3.json) and the documents as whole texts, read the
 * way Jan's scripts read them (sections cut by key). The texts are confidential: never log them.
 *
 * @param id               the release ID in the release store; null while an upload is checked
 * @param parts            part name (A4a … A5, P2_core) → its exact text
 * @param answerContracts  step (A4a … A5) → the JSON Schema of its answer
 * @param documents        document code → whole text (newlines as Python reads them)
 * @param documentVersions document code → version (from the file name, e.g. v3.11)
 * @param texts            Jan's fixed wording of the backend steps
 */
public record Prompt2Release(String id, String name, String systemMessageFile, Map<String, String> parts,
                             Map<String, JsonNode> answerContracts, JsonNode productionSchema, JsonNode debugSchema,
                             JsonNode prompt3Schema, Map<String, String> documents,
                             Map<String, String> documentVersions, Prompt2Texts texts) {

    public static final String PROMPT = "P2";

    /** The file roles of a Prompt 2 release. */
    public static final String SYSTEM_MESSAGE = Prompt1Release.SYSTEM_MESSAGE;
    public static final String ANSWER_CONTRACT = "answer_contract";
    public static final String SCHEMA = Prompt1Release.SCHEMA;
    public static final String SCHEMA_DEBUG = "schema_debug";
    public static final String SCHEMA_PROMPT3 = "schema_prompt3";
    public static final String DOCUMENT = "document";
    public static final String TEXTS = "texts";
    public static final Set<String> ROLES = Set.of(SYSTEM_MESSAGE, ANSWER_CONTRACT, SCHEMA, SCHEMA_DEBUG, SCHEMA_PROMPT3,
            DOCUMENT, TEXTS);
    private static final List<String> SINGLE_ROLES = List.of(SYSTEM_MESSAGE, SCHEMA, SCHEMA_DEBUG, SCHEMA_PROMPT3, TEXTS);

    /** The parts of the system message, one per turn (p2_client.sm_part). */
    public static final List<String> PARTS = List.of("A4a", "A4b", "A4c", "A4d", "A4e", "P2_core", "A5");

    /** The steps with an answer contract ({@code <step>_answer_contract.json}). */
    public static final List<String> STEPS = List.of("A4a", "A4b", "A4c", "A4d", "A4e", "A5");

    /** The documents Prompt 2 reads; 05, 06, 07 and R3 are shared with Prompt 1. */
    public static final List<String> DOCUMENT_CODES = List.of("05", "06", "07", "14", "15", "17", "23", "R3");
    public static final List<String> SHARED_CODES = List.of("05", "06", "07", "R3");

    /** The fixed keys Jan's steps take from the documents (p2_a4b A4B_KEYS, p2_a4c A4C_KEYS, p2_a4d keys and routes). */
    public static final Map<String, List<String>> LOOKED_UP_KEYS = Map.of(
            "14", List.of("14:BIJLAGE_A", "14:BIJLAGE_B",
                    "14:2.2", "14:2.3", "14:2.4", "14:2.5", "14:2.6", "14:2.7", "14:2.8",
                    "14:3.2", "14:3.3", "14:3.4", "14:3.5", "14:3.7", "14:3.8", "14:3.9", "14:3.11",
                    "14:4.1", "14:4.2", "14:4.2A", "14:4.3", "14:4.4", "14:4.5",
                    "14:5.2", "14:5.4", "14:5.6", "14:6.3", "14:6.4", "14:6.6"),
            "15", List.of("15:2.2", "15:2.3", "15:3.1", "15:3.2", "15:4.3", "15:4.4", "15:4.5", "15:4.6", "15:4.7",
                    "15:5.1", "15:5.2", "15:5.3", "15:5.4", "15:5.6", "15:5.7",
                    "15:6.1", "15:6.2", "15:6.3", "15:6.4", "15:6.5", "15:6.6", "15:7.2", "15:7.3", "15:7.4", "15:7.5",
                    "15:7.7", "15:7.8", "15:8.3", "15:8.7", "15:10.1", "15:10.2", "15:11.3", "15:11.4", "15:11.5",
                    "15:12.3"),
            "23", List.of("23:1.1", "23:1.2", "23:1.3", "23:1.4", "23:2.3", "23:2.4", "23:2.5", "23:2.6", "23:2.7",
                    "23:3.1", "23:3.2", "23:4.1", "23:4.2", "23:4.3", "23:4.4", "23:4.5",
                    "23:6.2", "23:8.1", "23:8.2", "23:8.3",
                    "23:5.1", "23:5.2", "23:5.3", "23:5.4", "23:5.5", "23:5.6", "23:5.7", "23:5.8", "23:5.9"));

    private static final Pattern DOCUMENT_NAME = Pattern.compile("^(\\d{2}|R\\d)_.*?_[vV](\\d+(?:\\.\\d+)*)\\.md$");
    private static final Pattern CONTRACT_NAME = Pattern.compile("^(A4[a-e]|A5)_answer_contract\\.json$");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** One file of the release with its role, name and text. */
    public record FileText(String role, String file, String text) {
    }

    /** The code and version of a document, from its file name (e.g. 14_HMA_interpretation_v3.11.md → 14, v3.11). */
    public record DocumentName(String code, String version) {
    }

    public static Optional<DocumentName> documentName(String fileName) {
        Matcher match = DOCUMENT_NAME.matcher(fileName);
        return match.matches() ? Optional.of(new DocumentName(match.group(1), "v" + match.group(2))) : Optional.empty();
    }

    /**
     * Builds a release from its files and checks that they can be read: one system message with every part once,
     * one answer contract per step, the three schemas, the texts and one document per code, each JSON file an object.
     *
     * @throws IllegalArgumentException naming every file or part that cannot be used
     */
    public static Prompt2Release of(String id, String name, List<FileText> files) {
        List<String> problems = new ArrayList<>();
        Map<String, List<FileText>> byRole = new HashMap<>();
        files.forEach(file -> byRole.computeIfAbsent(file.role(), role -> new ArrayList<>()).add(file));
        for (String role : SINGLE_ROLES) {
            int count = byRole.getOrDefault(role, List.of()).size();
            if (count != 1) {
                problems.add(count == 0 ? "no " + role + " file" : "more than one " + role + " file");
            }
        }
        Map<String, FileText> contracts = byName(byRole.get(ANSWER_CONTRACT), STEPS, "answer contract",
                file -> matchGroup(CONTRACT_NAME, file.file()), "not named like A4a_answer_contract.json", problems);
        Map<String, FileText> documentFiles = byName(byRole.get(DOCUMENT), DOCUMENT_CODES, "document",
                file -> documentName(file.file()).map(document -> document.code()), "not named like 14_…_v3.11.md", problems);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", problems));
        }

        FileText systemMessage = byRole.get(SYSTEM_MESSAGE).get(0);
        String smText = Prompt2Text.read(systemMessage.text());
        Map<String, String> parts = new LinkedHashMap<>();
        for (String part : PARTS) {
            try {
                parts.put(part, Prompt2Text.part(smText, part));
            } catch (IllegalArgumentException e) {
                problems.add(systemMessage.file() + ": " + e.getMessage());
            }
        }
        Prompt2Text.partNames(smText).stream().filter(part -> !PARTS.contains(part)).distinct()
                .forEach(part -> problems.add(systemMessage.file() + ": unknown part " + part));

        Map<String, JsonNode> answerContracts = new LinkedHashMap<>();
        contracts.forEach((step, file) -> answerContracts.put(step, json(file, problems)));
        JsonNode production = json(byRole.get(SCHEMA).get(0), problems);
        JsonNode debug = json(byRole.get(SCHEMA_DEBUG).get(0), problems);
        JsonNode prompt3 = json(byRole.get(SCHEMA_PROMPT3).get(0), problems);
        Prompt2Texts texts = null;
        try {
            texts = Prompt2Texts.parse(byRole.get(TEXTS).get(0).text());
        } catch (IllegalArgumentException e) {
            problems.add(byRole.get(TEXTS).get(0).file() + ": " + e.getMessage());
        }
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", problems));
        }

        Map<String, String> documents = new TreeMap<>();
        Map<String, String> versions = new TreeMap<>();
        documentFiles.forEach((code, file) -> {
            documents.put(code, Prompt2Text.read(file.text()));
            versions.put(code, documentName(file.file()).orElseThrow().version());
        });
        return new Prompt2Release(id, name, systemMessage.file(), Collections.unmodifiableMap(parts),
                Collections.unmodifiableMap(answerContracts), production, debug, prompt3,
                Collections.unmodifiableMap(documents), Collections.unmodifiableMap(versions), texts);
    }

    /**
     * Checks the content: every answer contract and output schema refuses an empty answer, every key Jan's steps
     * take from a document is there, and doc 17 lists lab analyses (the candidates of A5).
     */
    public static List<Check> checks(Prompt2Release release) {
        List<Check> checks = new ArrayList<>();
        Map<String, JsonNode> formats = new LinkedHashMap<>();
        release.answerContracts().forEach((step, schema) -> formats.put(step + " answer contract", schema));
        formats.put("production schema", release.productionSchema());
        formats.put("debug schema", release.debugSchema());
        formats.put("Prompt 3 schema", release.prompt3Schema());
        List<String> accepting = formats.entrySet().stream()
                .filter(format -> Prompt1ProductionJson.schemaErrors(JsonNodeFactory.instance.objectNode(), format.getValue()).isEmpty())
                .map(format -> format.getKey()).toList();
        checks.add(new Check("answer contracts and schemas refuse an empty answer", accepting.isEmpty(),
                accepting.isEmpty() ? formats.size() + " formats" : "an empty answer is accepted by: " + accepting));

        List<String> missing = new ArrayList<>();
        int count = 0;
        for (String code : new TreeSet<>(LOOKED_UP_KEYS.keySet())) {
            for (String key : LOOKED_UP_KEYS.get(code)) {
                count++;
                if (release.documentKey(code, key) == null) {
                    missing.add(key);
                }
            }
        }
        checks.add(new Check("documents have the keys Prompt 2 looks up", missing.isEmpty(),
                missing.isEmpty() ? count + " keys" : missing.size() + " not found: " + missing));

        long labRows = labRowCount(release.documents().get("17"));
        checks.add(new Check("doc 17 lists lab analyses", labRows > 0, labRows + " analyses"));
        return checks;
    }

    /** The text of a document section by its key (see {@link Prompt2Text#docKey}); null when it is not there. */
    public String documentKey(String code, String key) {
        String document = documents.get(code);
        return document == null ? null : Prompt2Text.docKey(document, key);
    }

    /** The table rows of doc 17 that p2_a5.lab_index takes as an analysis: a number in the first of 4 or more cells. */
    private static long labRowCount(String doc17) {
        return Prompt2Text.read(doc17).lines()
                .map(line -> Arrays.stream(Prompt2Text.pyStrip(line).replaceAll("^\\|+|\\|+$", "").split("\\|", -1))
                        .map(cell -> Prompt2Text.pyStrip(cell)).toList())
                .filter(cells -> cells.size() >= 4 && !cells.get(0).isEmpty()
                        && cells.get(0).chars().allMatch(c -> Character.isDigit(c)))
                .count();
    }

    /** The files of one role by their name (step or document code): each name once, every expected name present. */
    private static Map<String, FileText> byName(List<FileText> files, List<String> expected, String what,
                                                Function<FileText, Optional<String>> nameOf,
                                                String badName, List<String> problems) {
        Map<String, FileText> byName = new TreeMap<>();
        for (FileText file : files == null ? List.<FileText>of() : files) {
            Optional<String> name = nameOf.apply(file);
            if (name.isEmpty()) {
                problems.add(file.file() + ": " + badName);
            } else if (!expected.contains(name.get())) {
                problems.add(file.file() + ": " + what + " " + name.get() + " is not read by Prompt 2");
            } else if (byName.put(name.get(), file) != null) {
                problems.add("more than one " + what + " " + name.get());
            }
        }
        expected.stream().filter(name -> !byName.containsKey(name)).forEach(name -> problems.add("no " + what + " " + name));
        return byName;
    }

    private static Optional<String> matchGroup(Pattern pattern, String text) {
        Matcher match = pattern.matcher(text);
        return match.matches() ? Optional.of(match.group(1)) : Optional.empty();
    }

    private static JsonNode json(FileText file, List<String> problems) {
        try {
            JsonNode node = MAPPER.readTree(file.text());
            if (node != null && node.isObject()) {
                return node;
            }
            problems.add(file.file() + " is not a JSON object");
        } catch (IOException e) {
            problems.add(file.file() + " cannot be read as JSON: " + e.getMessage());
        }
        return null;
    }
}
