package com.example.ai.tool.analysis.phase_two_api.service;

import java.util.regex.Pattern;

/**
 * The rule for a new questionnaire ID: letters, digits and single hyphens, e.g. {@code herstel-ritme},
 * {@code HETA-14-MEL}, {@code phq-9}. No spaces, commas or other characters, because the ID is used in links and in
 * Prompt 1's matrix. Upper case stays allowed ({@code HETA-…}, {@code YSQ}). Existing IDs are not checked.
 */
public final class QuestionnaireIds {

    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9]+(-[A-Za-z0-9]+)*$");

    private QuestionnaireIds() {
    }

    public static boolean isValid(String id) {
        return id != null && VALID.matcher(id).matches();
    }

    /** Throws {@link IllegalArgumentException} (400) with a message the admin can show as it is. */
    public static void requireValid(String id) {
        if (!isValid(id)) {
            throw new IllegalArgumentException("Invalid questionnaire ID '" + (id == null ? "" : id)
                    + "': use only letters, numbers and single hyphens, e.g. herstel-ritme");
        }
    }
}
