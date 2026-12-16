package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt1IntakeBuilder.PortalClient;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2ClientInput.ClientFile;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Questionnaires.Answered;
import com.example.ai.tool.analysis.phase_three_api.service.ClientDataDumpService;
import com.example.ai.tool.analysis.phase_three_api.service.ClientDataDumpService.Analyses;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireDto;
import com.example.ai.tool.analysis.phase_two_api.pojo.QuestionnaireResponseDto;
import com.example.ai.tool.analysis.phase_two_api.service.QuestionnaireResponseService;
import com.example.ai.tool.analysis.phase_two_api.service.QuestionnaireService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Gathers a client's Prompt 2 sources from our databases, never from files the web client sends: the questionnaires
 * from our own database (the newest response with answers per questionnaire; doc 07 of the active Prompt 2 release
 * decides which questionnaires count, plus every HETA module), and the newest HMA, IR Combi, Iodine and HRV record
 * the professional may see from the portal. A source the client does not have is simply absent;
 * {@link Prompt2ClientInput#notPresent()} names the modules left without any. Logs counts only.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Prompt2ClientInputBuilder {

    private final Prompt2ReleaseService releaseService;
    private final Prompt1IntakeBuilder intakeBuilder;
    private final QuestionnaireResponseService responseService;
    private final QuestionnaireService questionnaireService;
    private final ClientDataDumpService dumpService;
    private final ObjectMapper objectMapper;

    /**
     * @param clientId   our client ID (the questionnaire answers are saved under it)
     * @param email      the portal email (the analyses are looked up by it)
     * @param clientName optional, checked against the portal as for Prompt 1
     * @throws Prompt2NotReadyException   when no Prompt 2 release is active
     * @throws Prompt1ClientDataException 404/409 when the email gives no single portal client with this name
     */
    public Prompt2ClientInput build(String clientId, String email, String clientName) {
        String doc07 = releaseService.current().documents().get("07");
        PortalClient client = intakeBuilder.portalClient(email, clientName);
        String name = client.name();

        List<ClientFile> files = new ArrayList<>();
        List<Answered> heta = new ArrayList<>();
        for (Answered answered : latestResponses(clientId)) {
            String id = answered.questionnaire().getId();
            if (Prompt2Questionnaires.HETA_ID.matcher(id).matches()) {
                heta.add(answered);
                continue;
            }
            String doc07Id = Prompt2Questionnaires.doc07Id(id, doc07);
            if (doc07Id != null) {
                files.add(new ClientFile(doc07Id, Prompt2Questionnaires.module(doc07Id),
                        Prompt2Questionnaires.questionnaire(objectMapper, answered, doc07Id, name)));
            }
        }
        if (!heta.isEmpty()) {
            heta.sort(Comparator.comparingInt(a -> hetaNumber(a.questionnaire().getId())));
            files.add(new ClientFile("heta-modules", "A4a3", Prompt2Questionnaires.heta(objectMapper, heta, name)));
        }

        Analyses analyses = dumpService.findAnalyses(client.row());
        json(analyses.hairMinerals()).ifPresent(row ->
                files.add(new ClientFile("HMA", "A4b", Prompt2LabDocuments.hma(objectMapper, row, name))));
        json(analyses.hrv()).ifPresent(row -> files.add(new ClientFile("HRV", "A4c",
                Prompt2LabDocuments.hrvReport(objectMapper, row, analyses.hrvAttachments(), name))));
        json(analyses.irCombi()).ifPresent(row ->
                files.add(new ClientFile("LAB_IR_combi", "A4d", Prompt2LabDocuments.irCombi(objectMapper, row, name))));
        json(analyses.iodine()).ifPresent(row ->
                files.add(new ClientFile("LAB_jodium", "A4d", Prompt2LabDocuments.iodine(objectMapper, row, name))));

        Prompt2ClientInput input = Prompt2ClientInput.of(name, files);
        log.info("Prompt 2 client input gathered: {} file(s) ({} HETA module(s)), not present: {}", files.size(),
                heta.size(), input.notPresent());
        return input;
    }

    /**
     * Per questionnaire the client's newest response that holds answers (newest start first), with the
     * questionnaire as this server has it, in questionnaire ID order; a questionnaire no longer on the server is
     * left out.
     */
    private List<Answered> latestResponses(String clientId) {
        Map<String, QuestionnaireResponseDto> newest = new LinkedHashMap<>();
        responseService.getUserResponses(clientId).stream()
                .filter(r -> r.getQuestionnaireId() != null && r.getQuestionResponses() != null
                        && !r.getQuestionResponses().isEmpty())
                .sorted(Comparator.comparing((QuestionnaireResponseDto r) -> r.getQuestionnaireId())
                        .thenComparing(r -> r.getStartedAt(), Comparator.nullsLast(Comparator.<LocalDateTime>reverseOrder()))
                        .thenComparing(r -> r.getId(), Comparator.nullsLast(Comparator.<Long>reverseOrder())))
                .forEach(r -> newest.putIfAbsent(r.getQuestionnaireId(), r));
        List<Answered> answered = new ArrayList<>();
        newest.forEach((id, response) -> {
            Optional<QuestionnaireDto> questionnaire = questionnaireService.getQuestionnaireById(id);
            questionnaire.ifPresent(q -> answered.add(new Answered(q, response)));
        });
        return answered;
    }

    /** HETA-6-CRH → 6, so the modules follow the HETA numbering. */
    private static int hetaNumber(String id) {
        return Integer.parseInt(id.split("-")[1]);
    }

    /** A portal row (JSON text) with its numbers exact; empty when there is none. */
    private Optional<JsonNode> json(String row) {
        if (row == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(row));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A portal analysis row is not JSON: " + e.getOriginalMessage(), e);
        }
    }
}
