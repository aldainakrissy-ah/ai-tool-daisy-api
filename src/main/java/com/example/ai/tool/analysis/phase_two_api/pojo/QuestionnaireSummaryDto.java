package com.example.ai.tool.analysis.phase_two_api.pojo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One questionnaire in the admin list, without its sections and questions: the counts the admin shows (empty,
 * answered by N clients) and uses to allow or block Delete and Change ID.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class QuestionnaireSummaryDto {
    private String id;
    private LocalizedTextDto title;
    private Boolean isActive;
    private Integer version;
    private long sectionCount;
    private long questionCount;
    /** Saved responses (started or completed), from all clients. */
    private long responseCount;
    /** Different clients with a response. */
    private long clientCount;
    /** Comes from a backend file: its ID can only change in that file. */
    private boolean fromFile;
}
