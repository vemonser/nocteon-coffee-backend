package com.nocteon.nocteon_api.codsettlement.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.nocteon.nocteon_api.codsettlement.entity.CodSettlementItem;

public interface CodSettlementItemRepository extends JpaRepository<CodSettlementItem, Long> {

    List<CodSettlementItem> findByBatchIdOrderByIdAsc(Long batchId);

    long countByBatchId(Long batchId);
}
