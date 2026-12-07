package com.nocteon.nocteon_api.promoCode.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.nocteon.nocteon_api.promoCode.entity.PromoCodeRedemption;

public interface PromoCodeRedemptionRepository extends JpaRepository<PromoCodeRedemption, Long> {

    /** Live redemptions only: a released row (failed payment / expiry) does not count. */
    @Query("SELECT COUNT(r) FROM PromoCodeRedemption r "
            + "WHERE r.promoCode.id = :promoCodeId AND r.releasedAt IS NULL")
    long countByPromoCodeId(@Param("promoCodeId") Long promoCodeId);

    /** Live redemptions only: a released row does not count toward the per-user cap. */
    @Query("SELECT COUNT(r) FROM PromoCodeRedemption r "
            + "WHERE r.promoCode.id = :promoCodeId AND r.user.id = :userId AND r.releasedAt IS NULL")
    long countByPromoCodeIdAndUserId(@Param("promoCodeId") Long promoCodeId, @Param("userId") Long userId);

    boolean existsByOrderId(Long orderId);

    Optional<PromoCodeRedemption> findByOrderId(Long orderId);

    long countByReleasedAtIsNull();

    @Query("SELECT COALESCE(SUM(r.discountAmount), 0) FROM PromoCodeRedemption r "
            + "WHERE r.promoCode.id = :promoCodeId AND r.releasedAt IS NULL")
    BigDecimal sumDiscountByPromoCodeId(@Param("promoCodeId") Long promoCodeId);

    @Query("SELECT COALESCE(SUM(r.discountAmount), 0) FROM PromoCodeRedemption r "
            + "WHERE r.releasedAt IS NULL")
    BigDecimal sumAllDiscountGiven();

    @Query("""
                SELECT r.promoCode.code, COUNT(r), SUM(r.discountAmount)
                FROM PromoCodeRedemption r
                WHERE r.releasedAt IS NULL
                GROUP BY r.promoCode.code
                ORDER BY COUNT(r) DESC
            """)
    List<Object[]> getTopPerformingCodes(Pageable pageable);

    @Query(value = """
                SELECT CAST(r.created_at AS DATE), COUNT(*), SUM(r.discount_amount)
                FROM promo_code_redemptions r
                WHERE r.created_at >= :since AND r.released_at IS NULL
                GROUP BY CAST(r.created_at AS DATE)
                ORDER BY CAST(r.created_at AS DATE)
            """, nativeQuery = true)
    List<Object[]> getRedemptionsByDay(@Param("since") Instant since);

}