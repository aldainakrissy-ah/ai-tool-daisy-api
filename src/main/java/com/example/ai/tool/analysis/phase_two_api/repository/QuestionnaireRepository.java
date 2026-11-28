package com.example.ai.tool.analysis.phase_two_api.repository;

import com.example.ai.tool.analysis.phase_two_api.entity.Questionnaire;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface QuestionnaireRepository extends JpaRepository<Questionnaire, String> {
    Optional<Questionnaire> findById(String id);

    List<Questionnaire> findAll();

    @Query("SELECT DISTINCT q FROM Questionnaire q " +
            "LEFT JOIN FETCH q.sections s " +
            "WHERE q.id = :id")
    Optional<Questionnaire> findByIdWithDetails(@Param("id") String id);

    boolean existsById(String id);

    /** A section or question ID with the questionnaire it belongs to. */
    interface IdOwner {
        String getId();

        String getOwner();
    }

    /** Which questionnaires these section IDs belong to (section IDs are unique across questionnaires). */
    @Query(value = "SELECT s.id AS id, s.questionnaire_id AS owner FROM sections s WHERE s.id IN (:ids)", nativeQuery = true)
    List<IdOwner> findSectionOwners(@Param("ids") Collection<String> ids);

    /** Which questionnaires these question IDs belong to (question IDs are unique across questionnaires). */
    @Query(value = "SELECT q.id AS id, s.questionnaire_id AS owner FROM questions q JOIN sections s ON s.id = q.section_id "
            + "WHERE q.id IN (:ids)", nativeQuery = true)
    List<IdOwner> findQuestionOwners(@Param("ids") Collection<String> ids);

    /** Sections and questions per questionnaire (questionnaires without sections are absent). */
    interface StructureCounts {
        String getId();

        Long getSections();

        Long getQuestions();
    }

    @Query(value = "SELECT s.questionnaire_id AS id, COUNT(DISTINCT s.id) AS sections, COUNT(q.id) AS questions "
            + "FROM sections s LEFT JOIN questions q ON q.section_id = s.id GROUP BY s.questionnaire_id", nativeQuery = true)
    List<StructureCounts> countSectionsAndQuestions();

    // Change ID: copy the row under the new ID, move the sections to it, delete the old row. Native statements, so no
    // entity is loaded (deleting the entity would cascade to its sections). Run inside one transaction.

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "INSERT INTO questionnaires (id, title_en, title_nl, description_en, description_nl, instructions_en, "
            + "instructions_nl, is_active, version) SELECT :newId, title_en, title_nl, description_en, description_nl, "
            + "instructions_en, instructions_nl, is_active, version FROM questionnaires WHERE id = :id", nativeQuery = true)
    int copyWithNewId(@Param("id") String id, @Param("newId") String newId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE sections SET questionnaire_id = :newId WHERE questionnaire_id = :id", nativeQuery = true)
    int moveSections(@Param("id") String id, @Param("newId") String newId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM questionnaires WHERE id = :id", nativeQuery = true)
    int deleteRowOnly(@Param("id") String id);

    /** The HETA questionnaires (IDs {@code HETA-…}), the ones Prompt 1's B3 refers to. */
    @Query("SELECT q.id FROM Questionnaire q WHERE q.id LIKE 'HETA-%' ORDER BY q.id")
    List<String> findHetaIds();
}
