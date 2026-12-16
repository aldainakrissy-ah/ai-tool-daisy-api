package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.PromptReleaseEntity;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.PromptReleaseFileRepository;
import com.example.ai.tool.analysis.ai_tool_daisy_api.repository.PromptReleaseRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Release.PROMPT;
import static com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2Release.ROLES;

/**
 * The Prompt 2 release a run uses: the ACTIVE P2 release of the release store, or a given release (a DRAFT can be
 * tried before it is activated). Unlike Prompt 1 there are no local files to fall back on: a development machine
 * uploads the release as well. A stored release never changes, so it is read from the database once and kept.
 */
@Slf4j
@Service
public class Prompt2ReleaseService {

    private final PromptReleaseRepository releaseRepository;
    private final PromptReleaseFileRepository fileRepository;

    /** Stored releases already read, by ID. */
    private final Map<String, Prompt2Release> stored = new ConcurrentHashMap<>();

    public Prompt2ReleaseService(PromptReleaseRepository releaseRepository, PromptReleaseFileRepository fileRepository) {
        this.releaseRepository = releaseRepository;
        this.fileRepository = fileRepository;
    }

    /**
     * The release a run started now uses: the active P2 release.
     *
     * @throws Prompt2NotReadyException when there is none, or it cannot be read
     */
    public Prompt2Release current() {
        Optional<PromptReleaseEntity> active =
                releaseRepository.findFirstByPromptAndStatus(PROMPT, PromptReleaseEntity.Status.ACTIVE);
        return fromStore(active.orElseThrow(() -> new Prompt2NotReadyException(
                "Prompt 2 is not ready to run: no active Prompt 2 release in the release store", null)));
    }

    /**
     * A given P2 release of the store, in any state.
     *
     * @throws IllegalArgumentException when there is no P2 release with this ID
     */
    public Prompt2Release byId(String releaseId) {
        return fromStore(releaseRepository.findById(releaseId)
                .filter(found -> PROMPT.equals(found.getPrompt()))
                .orElseThrow(() -> new IllegalArgumentException("No Prompt 2 release " + releaseId)));
    }

    Prompt2Release fromStore(PromptReleaseEntity release) {
        Prompt2Release cached = stored.get(release.getId());
        if (cached != null) {
            return cached;
        }
        List<Prompt2Release.FileText> files = fileRepository.findByReleaseIdOrderByFileNameAsc(release.getId()).stream()
                .filter(file -> ROLES.contains(file.getRole()))
                .map(file -> new Prompt2Release.FileText(file.getRole(), file.getFileName(), file.getContent()))
                .toList();
        Prompt2Release built;
        try {
            built = Prompt2Release.of(release.getId(), release.getName(), files);
        } catch (IllegalArgumentException e) {
            throw new Prompt2NotReadyException("Prompt 2 is not ready to run: release " + release.getName()
                    + " cannot be used: " + e.getMessage(), e);
        }
        stored.put(release.getId(), built);
        log.info("Prompt 2 release {} read from the release store", release.getName());
        return built;
    }
}
