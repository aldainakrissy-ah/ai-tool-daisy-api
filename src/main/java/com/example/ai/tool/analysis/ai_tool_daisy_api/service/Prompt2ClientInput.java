package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;

/**
 * A client's Prompt 2 sources, as Jan's {@code clients.json} lists them: one file per source with the module that
 * reads it (A4a1 Ethos, A4a2 other questionnaires, A4a3 HETA modules, A4b HMA, A4c HRV, A4d each lab report).
 * {@code notPresent} names the modules without any source; Prompt 2 writes those as "not present"
 * ({@code p2_client.not_present}).
 */
public record Prompt2ClientInput(String clientName, List<ClientFile> files, List<String> notPresent) {

    /** The four source modules of Prompt 2. */
    public static final List<String> MODULES = List.of("A4a", "A4b", "A4c", "A4d");

    /** One source: Jan's client_file_id, its module and the file itself. */
    public record ClientFile(String clientFileId, String module, ObjectNode document) {
    }

    public static Prompt2ClientInput of(String clientName, List<ClientFile> files) {
        List<String> notPresent = MODULES.stream()
                .filter(module -> files.stream().noneMatch(f -> f.module().startsWith(module)))
                .toList();
        return new Prompt2ClientInput(clientName, List.copyOf(files), notPresent);
    }

    /** The first fields of every client file: where it comes from, its type and the client. */
    static ObjectNode header(ObjectMapper mapper, String documentType, String source, String clientName) {
        ObjectNode doc = mapper.createObjectNode();
        doc.put("source_file", source);
        doc.put("document_type", documentType);
        doc.put("client_name", clientName);
        return doc;
    }

    /** The files of a module (A4a: all three questionnaire kinds). */
    public List<ClientFile> files(String module) {
        return files.stream().filter(f -> f.module().startsWith(module)).toList();
    }
}
