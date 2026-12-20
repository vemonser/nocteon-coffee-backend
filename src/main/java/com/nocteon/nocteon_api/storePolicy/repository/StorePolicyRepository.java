package com.nocteon.nocteon_api.storePolicy.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.nocteon.nocteon_api.storePolicy.entity.StorePolicy;

public interface StorePolicyRepository extends JpaRepository<StorePolicy, Long> {

    @Query("""
            SELECT DISTINCT p FROM StorePolicy p
            LEFT JOIN p.translations t
            WHERE (COALESCE(:search, '') = ''
                   OR LOWER(p.slug) LIKE :search
                   OR LOWER(t.title) LIKE :search)
            """)
    Page<StorePolicy> findAllDashboard(
            @Param("search") String search,
            Pageable pageable);

    @Query("""
            SELECT p FROM StorePolicy p
            LEFT JOIN FETCH p.translations
            WHERE p.slug = :slug
            """)
    Optional<StorePolicy> findBySlugWithTranslations(@Param("slug") String slug);

    Optional<StorePolicy> findBySlug(String slug);

    boolean existsBySlug(String slug);

    @Query(value = "SELECT COUNT(*) > 0 FROM store_policies WHERE slug = :slug", nativeQuery = true)
    boolean existsBySlugIncludingDeleted(@Param("slug") String slug);

    @Query("SELECT p FROM StorePolicy p WHERE p.isPublished = true ORDER BY p.slug")
    List<StorePolicy> findAllPublished();

    @Query(value = """
            SELECT p.id, p.slug, p.is_published, p.version, p.created_at, p.updated_at, p.deleted_at,
                   t.language, t.title, t.content
            FROM store_policies p
            LEFT JOIN store_policy_translations t ON t.policy_id = p.id
            WHERE p.deleted_at IS NOT NULL
            ORDER BY p.deleted_at DESC, p.id
            """, nativeQuery = true)
    List<Object[]> findAllDeletedNative();

    @Query(value = """
            SELECT p.id, p.slug, p.is_published, p.version, p.created_at, p.updated_at, p.deleted_at,
                   t.language, t.title, t.content
            FROM store_policies p
            LEFT JOIN store_policy_translations t ON t.policy_id = p.id
            WHERE p.deleted_at IS NOT NULL
              AND (COALESCE(:search, '') = ''
                   OR LOWER(p.slug) LIKE :search
                   OR LOWER(t.title) LIKE :search)
            ORDER BY p.deleted_at DESC, p.id
            """, nativeQuery = true)
    List<Object[]> findDeletedBySearchNative(@Param("search") String search);

    @Query(value = "SELECT p.* FROM store_policies p WHERE p.id = :id AND p.deleted_at IS NOT NULL", nativeQuery = true)
    Optional<StorePolicy> findDeletedById(@Param("id") Long id);
}
