package com.nocteon.nocteon_api.ai.service;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Resolves colloquial Arabic and English brewing-method names to catalog slugs.
 */
public final class BrewingMethodAliases {

    private static final Pattern DIACRITICS = Pattern.compile("[\\u064B-\\u065F\\u0670\\u0640]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Map<String, String> ALIASES = new HashMap<>();

    static {
        aliases("turkish", "turkish", "turkish coffee", "cezve", "cezve/turkish", "تركي", "قهوة تركي",
                "قهوه تركي", "تركى", "قهوة تركية", "قهوه تركيه");
        aliases("moka-pot", "moka", "moka pot", "moka-pot", "mokapot", "موكا", "موكا بوت", "موكا بوت",
                "موكا بوت");
        aliases("filter", "filter", "filter coffee", "drip", "drip coffee", "فلتر", "قهوة مقطرة", "قهوه مقطره",
                "مقطرة", "مقطره");
        aliases("v60", "v60", "hario v60", "hario-v60");
        aliases("espresso", "espresso", "اسبريسو", "إسبريسو", "اسبرسو", "إسبرسو");
        aliases("chemex", "chemex", "كيميكس", "كيمكس");
        aliases("aeropress", "aeropress", "aero press", "إيروبرس", "ايروبرس", "ايرو برس");
        aliases("french-press", "french press", "french-press", "frenchpress", "فرنش برس", "فرنش-برس");
        aliases("cold-brew", "cold brew", "cold-brew", "coldbrew", "كولد برو", "كولد-برو");
    }

    private BrewingMethodAliases() {
    }

    private static void aliases(String slug, String... names) {
        for (String name : names) {
            ALIASES.put(normalizeKey(name), slug);
        }
        ALIASES.put(slug, slug);
    }

    public static String canonicalSlug(String input) {
        if (input == null || input.isBlank()) {
            return "";
        }
        String key = normalizeKey(input);
        String mapped = ALIASES.get(key);
        if (mapped != null) {
            return mapped;
        }
        return key.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    }

    private static String normalizeKey(String value) {
        String normalized = Normalizer.normalize(value.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFKC);
        normalized = DIACRITICS.matcher(normalized).replaceAll("");
        normalized = normalized
                .replace('أ', 'ا')
                .replace('إ', 'ا')
                .replace('آ', 'ا')
                .replace('ى', 'ي')
                .replace('ة', 'ه');
        return WHITESPACE.matcher(normalized).replaceAll(" ");
    }
}
