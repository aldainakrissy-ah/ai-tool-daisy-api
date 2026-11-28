package com.example.ai.tool.analysis.phase_two_api.repository;

import com.example.ai.tool.analysis.phase_two_api.entity.QuestionnaireResponse;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface QuestionnaireResponseRepository extends JpaRepository<QuestionnaireResponse, Long> {
    
    List<QuestionnaireResponse> findByUserId(String userId);
    
    List<QuestionnaireResponse> findByUserIdAndStatus(String userId, QuestionnaireResponse.ResponseStatus status);
    
    Optional<QuestionnaireResponse> findBySessionId(String sessionId);

    Optional<QuestionnaireResponse> findBySessionIdAndQuestionnaireId(String sessionId, String questionnaireId);

    List<QuestionnaireResponse> findAllBySessionId(String sessionId);

    List<QuestionnaireResponse> findAllByClientId(String clientId);

    @Query("SELECT qr FROM QuestionnaireResponse qr LEFT JOIN FETCH qr.questionResponses WHERE qr.sessionId = :sessionId")
    Optional<QuestionnaireResponse> findBySessionIdWithResponses(@Param("sessionId") String sessionId);
    
    @Query("SELECT qr FROM QuestionnaireResponse qr WHERE qr.questionnaire.id = :questionnaireId AND qr.userId = :userId ORDER BY qr.startedAt DESC")
    List<QuestionnaireResponse> findByQuestionnaireIdAndUserId(@Param("questionnaireId") String questionnaireId, @Param("userId") String userId);

    Optional<QuestionnaireResponse> findByUserIdAndQuestionnaireIdAndStatus(String userId, String questionnaireId, QuestionnaireResponse.ResponseStatus status);

    void deleteByUserIdAndQuestionnaireId(String userId, String questionnaireId);

    /**
     * A questionnaire's responses and the different clients that gave them (a client is the user, else the client,
     * else the session ID). Questionnaires nobody answered have no counts.
     */
    interface ResponseCounts {
        String getId();

        Long getResponses();

        Long getClients();
    }

    String RESPONSE_COUNTS = "SELECT qr.questionnaire.id AS id, COUNT(qr) AS responses, "
            + "COUNT(DISTINCT COALESCE(qr.userId, qr.clientId, qr.sessionId)) AS clients FROM QuestionnaireResponse qr ";

    /** The counts of every answered questionnaire, in one query (the admin list). */
    @Query(RESPONSE_COUNTS + "GROUP BY qr.questionnaire.id")
    List<ResponseCounts> countPerQuestionnaire();

    /** The counts of one questionnaire, in one query; empty when nobody answered it. */
    @Query(RESPONSE_COUNTS + "WHERE qr.questionnaire.id = :questionnaireId GROUP BY qr.questionnaire.id")
    Optional<ResponseCounts> countForQuestionnaire(@Param("questionnaireId") String questionnaireId);
}
