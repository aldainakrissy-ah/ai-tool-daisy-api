package com.example.ai.tool.analysis.phase_two_api.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** The rule for a new questionnaire ID: letters, digits and single hyphens. */
class QuestionnaireIdsTest {

    @ParameterizedTest
    @ValueSource(strings = {"herstel-ritme", "HETA-14-MEL", "YSQ", "phq-9", "2ag", "myhealth-intake-child"})
    void validIds(String id) {
        assertTrue(QuestionnaireIds.isValid(id));
        assertDoesNotThrow(() -> QuestionnaireIds.requireValid(id));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"herstel, ritme en schakelen", "a b", "a--b", "-a", "a-", "a_b", "a/b", "é-test", " a"})
    void invalidIds(String id) {
        assertFalse(QuestionnaireIds.isValid(id));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> QuestionnaireIds.requireValid(id));
        assertTrue(e.getMessage().contains("only letters, numbers and single hyphens"), e.getMessage());
    }
}
