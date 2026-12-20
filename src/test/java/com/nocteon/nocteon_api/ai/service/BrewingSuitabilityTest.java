package com.nocteon.nocteon_api.ai.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BrewingSuitabilityTest {

    @ParameterizedTest
    @CsvSource({
            "100, EXCELLENT, Excellent match — best for this method, true",
            "90, EXCELLENT, Excellent match — best for this method, true",
            "89, VERY_GOOD, Very good match, true",
            "80, VERY_GOOD, Very good match, true",
            "79, GOOD, Good match, true",
            "70, GOOD, Good match, true",
            "69, LESS_SUITABLE, Less suitable, false",
            "0, LESS_SUITABLE, Less suitable, false"
    })
    void scoreBoundariesMapToCustomerFacingLabels(int score, BrewingSuitability expected,
            String label, boolean recommended) {
        BrewingSuitability suitability = BrewingSuitability.fromScore(score);

        assertThat(suitability).isEqualTo(expected);
        assertThat(suitability.label()).isEqualTo(label);
        assertThat(suitability.recommended()).isEqualTo(recommended);
    }

    @Test
    void arabicLabelsAreProvidedForEveryBand() {
        assertThat(BrewingSuitability.EXCELLENT.label("ar")).isEqualTo("الأنسب / ممتازة جدًا");
        assertThat(BrewingSuitability.VERY_GOOD.label("ar")).isEqualTo("مناسبة جدًا");
        assertThat(BrewingSuitability.GOOD.label("ar")).isEqualTo("مناسبة");
        assertThat(BrewingSuitability.LESS_SUITABLE.label("ar")).isEqualTo("أقل ملاءمة");
        assertThat(BrewingSuitability.EXCELLENT.label("ar-EG")).isEqualTo("الأنسب / ممتازة جدًا");
        assertThat(BrewingSuitability.EXCELLENT.label("en")).isEqualTo(BrewingSuitability.EXCELLENT.label());
        assertThat(BrewingSuitability.EXCELLENT.label("fr")).isEqualTo(BrewingSuitability.EXCELLENT.label());
    }

    @Test
    void labelsNeverContainNumericScores() {
        for (BrewingSuitability suitability : BrewingSuitability.values()) {
            assertThat(suitability.label()).doesNotContainPattern("\\d");
        }
    }
}
