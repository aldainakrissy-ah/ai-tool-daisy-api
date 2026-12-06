package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The run-flow rules of Jan's daisy_run.py v09d/v09k that need no model call. */
class Prompt1TurnRunFlowTest {

    @Test
    void aFinishedAnswerLosesItsStaleFailureBlocksAndMarkers() {
        // v09d: the execution_failure.json block of the first answer goes
        assertEquals("```meanings.tsv\nM001\n```\n\n", Prompt1TurnRunService.dropFailure(
                "```meanings.tsv\nM001\n```\n\n```execution_failure.json\n{\"stage\": \"EXECUTION_INCOMPLETE\"}\n```\n"));
        // v09k (pg_run16): the marker inside another block, and a marker line outside any block
        assertEquals("```meanings.tsv\nM001\n```\n\n```links.tsv\nL001\n```", Prompt1TurnRunService.dropFailure(
                "```meanings.tsv\nM001\n```\n```tasks.tsv\n3\tEXECUTION_INCOMPLETE OBS_031\n```\n```links.tsv\nL001\n```\n"
                        + "EXECUTION_INCOMPLETE / unfinished_requested_execution"));
        // nothing to drop: the answer stays as it is
        String clean = "```meanings.tsv\nM001\n```\n";
        assertEquals(clean, Prompt1TurnRunService.dropFailure(clean));
    }
}
