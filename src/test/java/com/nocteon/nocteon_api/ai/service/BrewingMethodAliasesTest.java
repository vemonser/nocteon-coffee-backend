package com.nocteon.nocteon_api.ai.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BrewingMethodAliasesTest {

    @ParameterizedTest
    @CsvSource({
            "turkish, turkish",
            "Turkish, turkish",
            "turkish coffee, turkish",
            "تركي, turkish",
            "قهوة تركي, turkish",
            "cezve, turkish",
            "moka, moka-pot",
            "moka-pot, moka-pot",
            "moka pot, moka-pot",
            "موكا, moka-pot",
            "موكا بوت, moka-pot",
            "filter, filter",
            "drip, filter",
            "فلتر, filter",
            "قهوة مقطرة, filter",
            "v60, v60",
            "Hario V60, v60",
            "espresso, espresso",
            "إسبريسو, espresso",
            "اسبريسو, espresso",
            "chemex, chemex",
            "كيميكس, chemex",
            "aeropress, aeropress",
            "إيروبرس, aeropress",
            "french press, french-press",
            "فرنش برس, french-press",
            "cold brew, cold-brew",
            "كولد برو, cold-brew",
            "Custom Method, custom-method"
    })
    void resolvesArabicEnglishAndSlugAliases(String input, String expectedSlug) {
        assertThat(BrewingMethodAliases.canonicalSlug(input)).isEqualTo(expectedSlug);
    }

    @ParameterizedTest
    @CsvSource({"'   ', ''", "'' , ''"})
    void blankInputBecomesEmptySlug(String input, String expected) {
        assertThat(BrewingMethodAliases.canonicalSlug(input)).isEqualTo(expected);
    }
}
