package com.example.ai.tool.analysis.ai_tool_daisy_api.repository;

import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt1RunEntity.Status;
import com.example.ai.tool.analysis.ai_tool_daisy_api.entity.Prompt2RunEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface Prompt2RunRepository extends JpaRepository<Prompt2RunEntity, String> {

    List<Prompt2RunEntity> findByStatusIn(Collection<Status> statuses);

    /** The newest run of a client with one of these statuses (QUEUED or RUNNING: the duplicate guard; VALID: the latest result). */
    Optional<Prompt2RunEntity> findFirstByClientIdAndStatusInOrderByCreatedAtDesc(String clientId, Collection<Status> statuses);

    List<Prompt2RunEntity> findByClientIdOrderByCreatedAtDesc(String clientId, Pageable pageable);

    List<Prompt2RunEntity> findByProfessionalNameOrderByCreatedAtDesc(String professionalName, Pageable pageable);

    /** Records the step a run has reached, without loading or writing the rest of the run. */
    @Modifying
    @Transactional
    @Query("update Prompt2RunEntity r set r.currentStep = :step where r.id = :id")
    void updateCurrentStep(@Param("id") String id, @Param("step") String step);

    /** The run ID and core run ID of the runs with one of these statuses that finished before the given time. */
    @Query("select r.id, r.coreRunId from Prompt2RunEntity r where r.finishedAt < :before and r.status in :statuses")
    List<Object[]> findRunIdsFinishedBefore(@Param("before") LocalDateTime before, @Param("statuses") Collection<Status> statuses);
}
