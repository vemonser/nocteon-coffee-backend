package com.nocteon.nocteon_api.ai.service;

/**
 * Customer-facing suitability bands derived from the internal 0–100 brewing-method score.
 * Raw scores never leave the backend as model input or customer copy.
 */
public enum BrewingSuitability {

    EXCELLENT(90, "Excellent match — best for this method", true),
    VERY_GOOD(80, "Very good match", true),
    GOOD(70, "Good match", true),
    LESS_SUITABLE(0, "Less suitable", false);

    private final int minimumScore;
    private final String label;
    private final boolean recommended;

    BrewingSuitability(int minimumScore, String label, boolean recommended) {
        this.minimumScore = minimumScore;
        this.label = label;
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

    public boolean recommended() {
        return recommended;
    }
}
