package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.phase_two_api.repository.QuestionnaireRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * The questionnaire IDs Prompt 1 can recommend, for the admin's "Used by Prompt 1" badge: B1 (the Ethos Scan by
 * age), B2 (the active release's B2 order, plus YSQ with its own trigger) and B3 (the HETA questionnaires). IDs
 * only: the release's files stay confidential and nothing of them is returned or logged.
 * <p>
 * The IDs are given as Prompt 1 outputs them, so an ID without a questionnaire (e.g. {@code ethos-scan-hybride})
 * shows up in the admin instead of being hidden.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Prompt1QuestionnaireIds {

    /** B1 as Prompt1TurnOutput step 12 outputs it (by age: up to 7, up to 17, older). */
    public static final List<String> B1 = List.of("ethos-scan-child", "ethos-scan-hybride", "ethos-scan-adult");

    /** B2 row 10, added by its own trigger (Prompt1TurnOutput step 13). */
    public static final String YSQ = "ysq";

    private final Prompt1ReleaseService releaseService;
    private final QuestionnaireRepository questionnaireRepository;

    /** One recommendable questionnaire ID and the part of Prompt 1's output it appears in. */
    public record Item(String id, String group) {
    }

    /** {@code release} is the active release's name, or null when Prompt 1 has no release (then B2 is empty). */
    public record Result(String release, List<Item> ids) {
    }

    public Result current() {
        List<Item> ids = new ArrayList<>();
        B1.forEach(id -> ids.add(new Item(id, "B1")));
        String release = null;
        try {
            Prompt1Release active = releaseService.current();
            release = active.name();
            active.config().b2Order().forEach(id -> ids.add(new Item(id, "B2")));
            ids.add(new Item(YSQ, "B2"));
        } catch (RuntimeException e) {
            log.warn("No Prompt 1 release to read the B2 questionnaires from: {}", e.getMessage());
        }
        questionnaireRepository.findHetaIds().forEach(id -> ids.add(new Item(id, "B3")));
        return new Result(release, ids);
    }
}
