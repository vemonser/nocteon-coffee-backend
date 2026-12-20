package com.nocteon.nocteon_api.ai.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.nocteon.nocteon_api.brewingMethod.entity.BrewingMethod;
import com.nocteon.nocteon_api.brewingMethod.entity.BrewingMethodTranslation;
import com.nocteon.nocteon_api.brewingMethod.repository.BrewingMethodRepository;
import com.nocteon.nocteon_api.product.entity.ProductBrewingMethod;
import com.nocteon.nocteon_api.product.repository.ProductBrewingMethodRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class BrewingSuitabilityService {

    private static final int MAX_RESULTS = 8;
    private static final int DEFAULT_RESULTS = 3;

    private final BrewingMethodRepository brewingMethodRepository;
    private final ProductBrewingMethodRepository productBrewingMethodRepository;

    public record BrewingMatches(List<String> slugs, String text) {
    }

    public BrewingMatches matchesFor(String methodInput, Integer limit) {
        return matchesFor(methodInput, limit, TranslatedNames.currentLanguage());
    }

    public BrewingMatches matchesFor(String methodInput, Integer limit, String language) {
        String slug = BrewingMethodAliases.canonicalSlug(methodInput);
        if (!StringUtils.hasText(slug)) {
            return new BrewingMatches(List.of(), availableMethods("No brewing method was provided."));
        }

        Optional<BrewingMethod> method = brewingMethodRepository.findBySlugWithTranslations(slug);
        if (method.isEmpty()) {
            String shown = methodInput == null ? "" : methodInput.trim();
            return new BrewingMatches(List.of(), availableMethods(
                    "Unknown brewing method '" + shown + "'."));
        }

        int max = clamp(limit);
        List<ProductBrewingMethod> links = productBrewingMethodRepository
                .findRankedActiveByBrewingMethodSlug(slug, PageRequest.of(0, MAX_RESULTS));

        List<String> slugs = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        List<String> lines = new ArrayList<>();
        for (ProductBrewingMethod link : links) {
            if (link == null || link.getProduct() == null || !StringUtils.hasText(link.getProduct().getSlug())) {
                continue;
            }
            BrewingSuitability suitability = BrewingSuitability.fromScore(link.getScore());
            if (!suitability.recommended()) {
                continue;
            }
            String productSlug = link.getProduct().getSlug().trim();
            if (!seen.add(productSlug)) {
                continue;
            }
            slugs.add(productSlug);
            lines.add((lines.size() + 1) + ". " + productSlug + " — " + suitability.label(language));
            if (lines.size() >= max) {
                break;
            }
        }

        if (slugs.isEmpty()) {
            return new BrewingMatches(List.of(),
                    "No catalog coffee is a good match for " + slug
                            + ". Do not recommend a coffee for this method.");
        }

        String methodName = TranslatedNames.nameIn(
                method.get().getTranslations(), language,
                BrewingMethodTranslation::getName);
        if (!StringUtils.hasText(methodName)) {
            methodName = slug;
        }
        String text = "Brewing suitability matches for " + methodName + " (" + slug + "), best first:\n"
                + String.join("\n", lines);
        return new BrewingMatches(List.copyOf(slugs), text);
    }

    private String availableMethods(String prefix) {
        String available = brewingMethodRepository.findAllWithTranslations().stream()
                .map(BrewingMethod::getSlug)
                .filter(StringUtils::hasText)
                .distinct()
                .collect(Collectors.joining(", "));
        if (!StringUtils.hasText(available)) {
            return prefix + " No brewing methods are stored in the catalog. Tell the visitor you cannot "
                    + "check brewing suitability and do not guess.";
        }
        return prefix + " Available stored methods: " + available
                + ". Use one of these; do not describe or recommend for an unlisted method.";
    }

    private static int clamp(Integer requested) {
        if (requested == null) {
            return DEFAULT_RESULTS;
        }
        return Math.min(Math.max(requested, 1), MAX_RESULTS);
    }
}
