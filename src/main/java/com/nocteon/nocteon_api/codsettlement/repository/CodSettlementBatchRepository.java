package com.nocteon.nocteon_api.codsettlement.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.nocteon.nocteon_api.codsettlement.entity.CodSettlementBatch;

import jakarta.persistence.LockModeType;

public interface CodSettlementBatchRepository extends JpaRepository<CodSettlementBatch, Long> {

    boolean existsByReference(String reference);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM CodSettlementBatch b WHERE b.id = :id")
    Optional<CodSettlementBatch> findByIdForUpdate(@Param("id") Long id);
}
