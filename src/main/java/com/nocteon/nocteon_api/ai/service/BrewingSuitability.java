package com.nocteon.nocteon_api.ai.service;

import java.util.Locale;

/**
 * Customer-facing suitability bands derived from the internal 0–100 brewing-method score.
 * Raw scores never leave the backend as model input or customer copy.
 */
public enum BrewingSuitability {

    EXCELLENT(90, "Excellent match — best for this method", "الأنسب / ممتازة جدًا", true),
    VERY_GOOD(80, "Very good match", "مناسبة جدًا", true),
    GOOD(70, "Good match", "مناسبة", true),
    LESS_SUITABLE(0, "Less suitable", "أقل ملاءمة", false);

    private final int minimumScore;
    private final String label;
    private final String arabicLabel;
    private final boolean recommended;

    BrewingSuitability(int minimumScore, String label, String arabicLabel, boolean recommended) {
        this.minimumScore = minimumScore;
        this.label = label;
        this.arabicLabel = arabicLabel;
        this.recommended = recommended;
    }

    public static BrewingSuitability fromScore(int score) {
        for (BrewingSuitability suitability : values()) {
            if (score >= suitability.minimumScore) {
                return suitability;
            }
        }
        return LESS_SUITABLE;
    }

    public String label() {
        return label;
    }

    public String label(String language) {
        if (language != null && language.toLowerCase(Locale.ROOT).startsWith("ar")) {
            return arabicLabel;
        }
        return label;
    }

    public boolean recommended() {
        return recommended;
    }
}
