package com.nocteon.nocteon_api.storePolicy.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.nocteon.nocteon_api.audit.enums.AuditAction;
import com.nocteon.nocteon_api.audit.service.DomainAuditRecorder;
import com.nocteon.nocteon_api.common.dto.LookupFilterRequest;
import com.nocteon.nocteon_api.common.dto.PageResponse;
import com.nocteon.nocteon_api.common.exception.invalid.InvalidTranslationException;
import com.nocteon.nocteon_api.common.exception.invalid.StorePolicyHtmlException;
import com.nocteon.nocteon_api.common.exception.notFound.StorePolicyNotFoundException;
import com.nocteon.nocteon_api.common.exception.product.DuplicateTranslationException;
import com.nocteon.nocteon_api.common.repository.SearchPatterns;
import com.nocteon.nocteon_api.common.service.LookupServiceHelper;
import com.nocteon.nocteon_api.common.service.SoftDeleteRowFolder;
import com.nocteon.nocteon_api.common.service.TrashRules;
import com.nocteon.nocteon_api.common.service.TrashRules.Table;
import com.nocteon.nocteon_api.storePolicy.dto.request.StorePolicyRequest;
import com.nocteon.nocteon_api.storePolicy.dto.request.StorePolicyTranslationRequest;
import com.nocteon.nocteon_api.storePolicy.dto.response.StorePolicyResponse;
import com.nocteon.nocteon_api.storePolicy.dto.response.StorePolicyTranslationResponse;
import com.nocteon.nocteon_api.storePolicy.entity.StorePolicy;
import com.nocteon.nocteon_api.storePolicy.entity.StorePolicyTranslation;
import com.nocteon.nocteon_api.storePolicy.repository.StorePolicyRepository;
import com.nocteon.nocteon_api.storePolicy.repository.StorePolicyTranslationRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class StorePolicyService {

    private static final String ENTITY = "StorePolicy";
    private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");

    private final StorePolicyRepository storePolicyRepository;
    private final StorePolicyTranslationRepository translationRepository;
    private final LookupServiceHelper helper;
    private final DomainAuditRecorder domainAudit;
    private final TrashRules trashRules;

    @Transactional(readOnly = true)
    public PageResponse<StorePolicyResponse> getAll(LookupFilterRequest filter) {
        Page<StorePolicy> page = storePolicyRepository.findAllDashboard(
                SearchPatterns.like(filter.getSearch()), filter.toPageable());
        return PageResponse.of(page, this::buildResponse);
    }

    @Transactional(readOnly = true)
    public StorePolicyResponse getBySlug(String slug) {
        StorePolicy policy = storePolicyRepository.findBySlugWithTranslations(slug)
                .orElseThrow(StorePolicyNotFoundException::new);
        return buildResponse(policy);
    }

    @Transactional
    public StorePolicyResponse create(StorePolicyRequest request) {
        validate(request);

        String englishTitle = englishTitle(request);
        String baseSlug = com.nocteon.nocteon_api.common.util.SlugUtils.toSlug(englishTitle);
        helper.acquireNameLock("store-policy-slug", "slug", baseSlug);
        String slug = helper.generateUniqueSlug(
                englishTitle, storePolicyRepository::existsBySlugIncludingDeleted);

        StorePolicy policy = StorePolicy.builder()
                .slug(slug)
                .isPublished(Boolean.TRUE.equals(request.getPublished()))
                .version(1)
                .build();
        policy = storePolicyRepository.save(policy);

        StorePolicyTranslation translation = translationRepository.save(StorePolicyTranslation.builder()
                .policy(policy)
                .language(request.getTranslations().get(0).getLanguage())
                .title(request.getTranslations().get(0).getTitle())
                .content(request.getTranslations().get(0).getContent())
                .build());
        policy.getTranslations().add(translation);
        for (int i = 1; i < request.getTranslations().size(); i++) {
            StorePolicyTranslationRequest item = request.getTranslations().get(i);
            StorePolicyTranslation extra = translationRepository.save(StorePolicyTranslation.builder()
                    .policy(policy)
                    .language(item.getLanguage())
                    .title(item.getTitle())
                    .content(item.getContent())
                    .build());
            policy.getTranslations().add(extra);
        }
        storePolicyRepository.save(policy);

        domainAudit.created(AuditAction.STORE_POLICY_CREATE, ENTITY, policy.getId(), slug,
                policyFields(policy));
        return buildResponse(policy);
    }

    @Transactional
    public StorePolicyResponse update(String slug, StorePolicyRequest request) {
        StorePolicy policy = storePolicyRepository.findBySlugWithTranslations(slug)
                .orElseThrow(StorePolicyNotFoundException::new);
        Map<String, Object> before = policyFields(policy);

        validate(request);
        for (StorePolicyTranslationRequest item : request.getTranslations()) {
            translationRepository.findByPolicyIdAndLanguage(policy.getId(), item.getLanguage())
                    .ifPresentOrElse(existing -> {
                        existing.setTitle(item.getTitle());
                        existing.setContent(item.getContent());
                        translationRepository.save(existing);
                    }, () -> {
                        StorePolicyTranslation created = translationRepository.save(
                                StorePolicyTranslation.builder()
                                        .policy(policy)
                                        .language(item.getLanguage())
                                        .title(item.getTitle())
                                        .content(item.getContent())
                                        .build());
                        policy.getTranslations().add(created);
                    });
        }
        if (request.getPublished() != null) {
            policy.setPublished(request.getPublished());
        }
        policy.setVersion(policy.getVersion() + 1);
        storePolicyRepository.save(policy);

        domainAudit.updated(AuditAction.STORE_POLICY_UPDATE, ENTITY, policy.getId(), slug,
                before, policyFields(policy));
        return buildResponse(policy);
    }

    @Transactional
    public void delete(String slug) {
        StorePolicy policy = storePolicyRepository.findBySlugWithTranslations(slug)
                .orElseThrow(StorePolicyNotFoundException::new);
        policy.softDelete();
        storePolicyRepository.save(policy);
        domainAudit.softDeleted(AuditAction.STORE_POLICY_DELETE, ENTITY, policy.getId(), slug,
                policy.getDeletedAt());
    }

    @Transactional(readOnly = true)
    public PageResponse<StorePolicyResponse> getAllDeleted(LookupFilterRequest filter) {
        String search = SearchPatterns.like(filter.getSearch());
        List<Object[]> rows = storePolicyRepository.findDeletedBySearchNative(search);

        List<StorePolicyResponse> all = SoftDeleteRowFolder.fold(
                rows,
                row -> ((Number) row[0]).longValue(),
                row -> StorePolicyResponse.builder()
                        .id(((Number) row[0]).longValue())
                        .slug((String) row[1])
                        .published(Boolean.TRUE.equals(row[2]))
                        .version(((Number) row[3]).intValue())
                        .createdAt((Instant) row[4])
                        .updatedAt((Instant) row[5])
                        .deletedAt((Instant) row[6])
                        .translations(new ArrayList<>())
                        .build(),
                (response, row) -> {
                    if (row[7] != null) {
                        response.getTranslations().add(StorePolicyTranslationResponse.builder()
                                .language((String) row[7])
                                .title((String) row[8])
                                .content((String) row[9])
                                .build());
                    }
                });

        String sort = filter.getSort();
        if (sort != null) {
            Comparator<StorePolicyResponse> comparator = switch (sort) {
                case "slug" -> Comparator.comparing(StorePolicyResponse::getSlug, String.CASE_INSENSITIVE_ORDER);
                case "createdAt" -> Comparator.comparing(StorePolicyResponse::getCreatedAt);
                default -> null;
            };
            if (comparator != null) {
                all.sort("desc".equalsIgnoreCase(filter.getDirection()) ? comparator.reversed() : comparator);
            }
        }

        int pageNum = filter.getPage();
        int size = filter.getSize();
        int from = Math.min(pageNum * size, all.size());
        int to = Math.min(from + size, all.size());
        Page<StorePolicyResponse> page = new PageImpl<>(
                all.subList(from, to), PageRequest.of(pageNum, size), all.size());
        return PageResponse.of(page);
    }

    @Transactional
    public void restore(Long id) {
        StorePolicy policy = storePolicyRepository.findDeletedById(id)
                .orElseThrow(StorePolicyNotFoundException::new);
        if (storePolicyRepository.existsBySlug(policy.getSlug())) {
            throw new DuplicateTranslationException();
        }
        Map<String, Object> before = restoreFields(policy);
        policy.setDeletedAt(null);
        policy.setVersion(policy.getVersion() + 1);
        storePolicyRepository.save(policy);
        domainAudit.updated(AuditAction.ENTITY_RESTORE, ENTITY, policy.getId(), policy.getSlug(),
                before, restoreFields(policy));
        log.info("Store policy restored: {}", policy.getSlug());
    }

    @Transactional
    public void permanentDelete(Long id) {
        trashRules.refuseUnlessTrashed(Table.STORE_POLICIES, id);
        StorePolicy policy = storePolicyRepository.findDeletedById(id)
                .orElseThrow(StorePolicyNotFoundException::new);
        storePolicyRepository.delete(policy);
        storePolicyRepository.flush();
        domainAudit.permanentlyDeleted(ENTITY, id, policy.getSlug(), policy.getDeletedAt());
    }

    private void validate(StorePolicyRequest request) {
        if (request == null || request.getTranslations() == null) {
            throw new InvalidTranslationException();
        }
        if (request.getTranslations().stream().anyMatch(java.util.Objects::isNull)) {
            throw new InvalidTranslationException();
        }
        helper.validateTranslations(request.getTranslations());
        for (StorePolicyTranslationRequest translation : request.getTranslations()) {
            if (!StringUtils.hasText(translation.getContent())
                    || translation.getContent().length() > 20000) {
                throw new InvalidTranslationException();
            }
            if (HTML_TAG.matcher(translation.getContent()).find()
                    || HTML_TAG.matcher(translation.getTitle()).find()) {
                throw new StorePolicyHtmlException();
            }
        }
    }

    private static Map<String, Object> restoreFields(StorePolicy policy) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("slug", policy.getSlug());
        fields.put("published", policy.isPublished());
        fields.put("version", policy.getVersion());
        fields.put("deletedAt", policy.getDeletedAt() == null ? null : policy.getDeletedAt().toString());
        return fields;
    }

    private static String englishTitle(StorePolicyRequest request) {
        return request.getTranslations().stream()
                .filter(t -> "en".equals(t.getLanguage()))
                .map(StorePolicyTranslationRequest::getTitle)
                .findFirst()
                .orElseThrow(InvalidTranslationException::new);
    }

    private StorePolicyResponse buildResponse(StorePolicy policy) {
        return StorePolicyResponse.builder()
                .id(policy.getId())
                .slug(policy.getSlug())
                .published(policy.isPublished())
                .version(policy.getVersion())
                .createdAt(policy.getCreatedAt())
                .updatedAt(policy.getUpdatedAt())
                .deletedAt(policy.getDeletedAt())
                .translations(policy.getTranslations().stream()
                        .map(t -> StorePolicyTranslationResponse.builder()
                                .language(t.getLanguage())
                                .title(t.getTitle())
                                .content(t.getContent())
                                .build())
                        .toList())
                .build();
    }

    private static Map<String, Object> policyFields(StorePolicy policy) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("slug", policy.getSlug());
        fields.put("published", policy.isPublished());
        fields.put("version", policy.getVersion());
        fields.put("titleEn", titleFor(policy, "en"));
        fields.put("titleAr", titleFor(policy, "ar"));
        return fields;
    }

    private static String titleFor(StorePolicy policy, String language) {
        return policy.getTranslations().stream()
                .filter(t -> language.equals(t.getLanguage()))
                .map(StorePolicyTranslation::getTitle)
                .findFirst()
                .orElse(null);
    }
}
