package com.nocteon.nocteon_api.ai.service;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.nocteon.nocteon_api.storePolicy.entity.StorePolicy;
import com.nocteon.nocteon_api.storePolicy.entity.StorePolicyTranslation;
import com.nocteon.nocteon_api.storePolicy.repository.StorePolicyRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class StorePolicyLookupService {

    static final String NO_PUBLISHED_POLICY =
            "No approved store policy is published yet. Tell the visitor no approved policy is "
                    + "available and do not answer from memory.";

    private static final Pattern DIACRITICS = Pattern.compile("[\\u064B-\\u065F\\u0670\\u0640]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Map<String, String> ALIASES = new HashMap<>();

    static {
        aliases("returns", "returns", "return", "refund", "refunds", "exchange", "استرجاع", "ارجاع",
                "إرجاع", "استرداد", "استبدال");
        aliases("usage", "usage", "terms", "conditions", "استخدام", "شروط", "احكام", "أحكام");
        aliases("shipping", "shipping", "delivery", "شحن", "توصيل", "تسليم");
    }

    private final StorePolicyRepository storePolicyRepository;

    private static void aliases(String slug, String... names) {
        for (String name : names) {
            ALIASES.put(normalize(name), slug);
        }
    }

    @Transactional(readOnly = true)
    public String policyFor(String topic, String language) {
        List<StorePolicy> published = storePolicyRepository.findAllPublished().stream()
                .filter(this::isServable)
                .toList();
        if (published.isEmpty()) {
            return NO_PUBLISHED_POLICY;
        }

        String normalizedTopic = normalize(topic);
        if (!StringUtils.hasText(normalizedTopic)) {
            return available(published, language, "No policy topic was provided.");
        }

        StorePolicy matched = findByAlias(normalizedTopic, published);
        if (matched == null) {
            matched = published.stream()
                    .filter(policy -> matchesSlugOrTitle(policy, normalizedTopic))
                    .findFirst()
                    .orElse(null);
        }
        if (matched == null) {
            return available(published, language, "No published policy matches that topic.");
        }

        StorePolicyTranslation translation = translationFor(matched, language);
        if (translation == null) {
            return available(published, language, "That policy has no readable translation.");
        }
        return "Store policy: " + translation.getTitle() + "\n" + translation.getContent();
    }

    private boolean isServable(StorePolicy policy) {
        if (policy == null || !policy.isPublished() || policy.getTranslations() == null) {
            return false;
        }
        boolean hasArabic = hasTranslation(policy, "ar");
        boolean hasEnglish = hasTranslation(policy, "en");
        return hasArabic && hasEnglish;
    }

    private boolean hasTranslation(StorePolicy policy, String language) {
        return policy.getTranslations().stream()
                .anyMatch(t -> t != null
                        && language.equals(normalize(t.getLanguage()))
                        && StringUtils.hasText(t.getTitle())
                        && StringUtils.hasText(t.getContent()));
    }

    private StorePolicy findByAlias(String normalizedTopic, List<StorePolicy> published) {
        String direct = ALIASES.get(normalizedTopic);
        if (direct != null) {
            StorePolicy policy = policyBySlug(published, direct);
            if (policy != null) {
                return policy;
            }
        }
        for (Map.Entry<String, String> entry : ALIASES.entrySet()) {
            if (entry.getKey().length() >= 3 && normalizedTopic.contains(entry.getKey())) {
                StorePolicy policy = policyBySlug(published, entry.getValue());
                if (policy != null) {
                    return policy;
                }
            }
        }
        return null;
    }

    private StorePolicy policyBySlug(List<StorePolicy> published, String slug) {
        return published.stream()
                .filter(policy -> slug.equals(policy.getSlug()))
                .findFirst()
                .orElse(null);
    }

    private boolean matchesSlugOrTitle(StorePolicy policy, String normalizedTopic) {
        if (normalize(policy.getSlug()).equals(normalizedTopic)) {
            return true;
        }
        return policy.getTranslations() != null && policy.getTranslations().stream()
                .anyMatch(translation -> normalize(translation.getTitle()).equals(normalizedTopic));
    }

    private StorePolicyTranslation translationFor(StorePolicy policy, String language) {
        if (policy.getTranslations() == null || policy.getTranslations().isEmpty()) {
            return null;
        }
        String wanted = normalize(language);
        if (!"ar".equals(wanted) && !"en".equals(wanted)) {
            wanted = "en";
        }
        String preferred = wanted;
        StorePolicyTranslation match = policy.getTranslations().stream()
                .filter(t -> preferred.equals(normalize(t.getLanguage())))
                .findFirst()
                .orElse(null);
        if (match != null) {
            return match;
        }
        match = policy.getTranslations().stream()
                .filter(t -> "en".equals(normalize(t.getLanguage())))
                .findFirst()
                .orElse(null);
        return match != null ? match : policy.getTranslations().get(0);
    }

    private String available(List<StorePolicy> published, String language, String prefix) {
        String topics = published.stream()
                .map(policy -> policy.getSlug() + " (" + titleFor(policy, language) + ")")
                .collect(Collectors.joining(", "));
        return prefix + " Available published policies: " + topics
                + ". Ask which one the visitor means and do not invent policy terms.";
    }

    private String titleFor(StorePolicy policy, String language) {
        StorePolicyTranslation translation = translationFor(policy, language);
        return translation == null || !StringUtils.hasText(translation.getTitle())
                ? policy.getSlug()
                : translation.getTitle();
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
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
