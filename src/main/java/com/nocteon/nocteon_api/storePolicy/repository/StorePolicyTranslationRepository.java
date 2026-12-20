package com.nocteon.nocteon_api.storePolicy.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.nocteon.nocteon_api.storePolicy.entity.StorePolicyTranslation;

public interface StorePolicyTranslationRepository extends JpaRepository<StorePolicyTranslation, Long> {

    List<StorePolicyTranslation> findByPolicyId(Long policyId);

    Optional<StorePolicyTranslation> findByPolicyIdAndLanguage(Long policyId, String language);
}
