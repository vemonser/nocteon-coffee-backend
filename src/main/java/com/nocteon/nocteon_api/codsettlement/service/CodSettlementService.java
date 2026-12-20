package com.nocteon.nocteon_api.codsettlement.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.nocteon.nocteon_api.audit.enums.AuditAction;
import com.nocteon.nocteon_api.audit.service.AuditLogService;
import com.nocteon.nocteon_api.codsettlement.dto.request.CreateCodSettlementRequest;
import com.nocteon.nocteon_api.codsettlement.dto.request.ResolveCodSettlementRequest;
import com.nocteon.nocteon_api.codsettlement.dto.response.CodSettlementOrderResponse;
import com.nocteon.nocteon_api.codsettlement.dto.response.CodSettlementResponse;
import com.nocteon.nocteon_api.codsettlement.entity.CodSettlementBatch;
import com.nocteon.nocteon_api.codsettlement.entity.CodSettlementItem;
import com.nocteon.nocteon_api.codsettlement.enums.CodSettlementStatus;
import com.nocteon.nocteon_api.codsettlement.exception.CodSettlementConflictException;
import com.nocteon.nocteon_api.codsettlement.exception.CodSettlementNotFoundException;
import com.nocteon.nocteon_api.codsettlement.exception.CodSettlementNotResolvableException;
import com.nocteon.nocteon_api.codsettlement.exception.DuplicateCodSettlementReferenceException;
import com.nocteon.nocteon_api.codsettlement.exception.InvalidSettlementPeriodException;
import com.nocteon.nocteon_api.codsettlement.exception.NoEligibleCodOrdersException;
import com.nocteon.nocteon_api.codsettlement.repository.CodSettlementBatchRepository;
import com.nocteon.nocteon_api.codsettlement.repository.CodSettlementItemRepository;
import com.nocteon.nocteon_api.common.dto.PageResponse;
import com.nocteon.nocteon_api.common.security.AuditActor;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.payment.enums.PaymentMethod;

import lombok.RequiredArgsConstructor;

/**
 * Reconciles cash collected by a COD courier against the delivered COD orders
 * in a period.
 *
 * <p>A batch selects only delivered COD orders that are not already attached
 * to another batch (unique order_id), computes expected cash from the orders,
 * compares it with what the courier reported and keeps the difference. A
 * discrepancy is never silently erased: it stays DISCREPANCY until finance
 * records a resolution note, which moves it to RESOLVED.
 */
@Service
@RequiredArgsConstructor
public class CodSettlementService {

    private final CodSettlementBatchRepository batchRepository;
    private final CodSettlementItemRepository itemRepository;
    private final OrderRepository orderRepository;
    private final AuditLogService auditLogService;

    @Transactional
    public CodSettlementResponse create(CreateCodSettlementRequest request, String actor) {
        if (request.getPeriodStart() == null || request.getPeriodEnd() == null
                || !request.getPeriodEnd().isAfter(request.getPeriodStart())) {
            throw new InvalidSettlementPeriodException();
        }
        String reference = request.getReference().trim();
        if (batchRepository.existsByReference(reference)) {
            throw new DuplicateCodSettlementReferenceException();
        }

        List<Order> orders = orderRepository.findDeliveredCodOrdersForSettlement(
                PaymentMethod.CASH_ON_DELIVERY,
                OrderStatus.DELIVERED,
                request.getPeriodStart(),
                request.getPeriodEnd());
        if (orders.isEmpty()) {
            throw new NoEligibleCodOrdersException();
        }

        BigDecimal expected = orders.stream()
                .map(Order::getTotalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal collected = request.getCollectedAmount();
        BigDecimal difference = collected.subtract(expected);
        CodSettlementStatus status = difference.compareTo(BigDecimal.ZERO) == 0
                ? CodSettlementStatus.MATCHED
                : CodSettlementStatus.DISCREPANCY;

        CodSettlementBatch batch;
        try {
            batch = batchRepository.saveAndFlush(CodSettlementBatch.builder()
                    .courier(request.getCourier().trim())
                    .reference(reference)
                    .periodStart(request.getPeriodStart())
                    .periodEnd(request.getPeriodEnd())
                    .expectedAmount(expected)
                    .collectedAmount(collected)
                    .courierFee(request.getCourierFee())
                    .differenceAmount(difference)
                    .status(status)
                    .notes(request.getNotes() == null ? null : request.getNotes().trim())
                    .createdBy(actor)
                    .build());
        } catch (DataIntegrityViolationException ex) {
            String root = ex.getRootCause() != null && ex.getRootCause().getMessage() != null
                    ? ex.getRootCause().getMessage().toLowerCase(java.util.Locale.ROOT)
                    : "";
            if (root.contains("reference")) {
                throw new DuplicateCodSettlementReferenceException();
            }
            throw new CodSettlementConflictException();
        }

        List<CodSettlementItem> items = new java.util.ArrayList<>(orders.size());
        for (Order order : orders) {
            items.add(CodSettlementItem.builder()
                    .batch(batch)
                    .order(order)
                    .expectedAmount(order.getTotalAmount())
                    .build());
        }
        try {
            items = itemRepository.saveAllAndFlush(items);
        } catch (DataIntegrityViolationException ex) {
            throw new CodSettlementConflictException();
        }

        auditCreated(batch, items.size(), actor);
        return toResponse(batch, items);
    }

    @Transactional
    public CodSettlementResponse resolve(Long id, ResolveCodSettlementRequest request, String actor) {
        CodSettlementBatch batch = batchRepository.findByIdForUpdate(id)
                .orElseThrow(CodSettlementNotFoundException::new);
        if (batch.getStatus() != CodSettlementStatus.DISCREPANCY) {
            throw new CodSettlementNotResolvableException();
        }
        CodSettlementStatus before = batch.getStatus();
        batch.setStatus(CodSettlementStatus.RESOLVED);
        batch.setResolutionNote(request.getResolutionNote().trim());
        batch.setResolvedBy(actor);
        batch.setResolvedAt(Instant.now());
        batchRepository.save(batch);

        Map<String, Object> oldValues = new LinkedHashMap<>();
        oldValues.put("status", before.name());
        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("status", batch.getStatus().name());
        newValues.put("resolutionNote", batch.getResolutionNote());
        newValues.put("resolvedBy", actor);
        AuditActor auditActor = com.nocteon.nocteon_api.common.security.ActorResolver.currentAuditActor();
        auditLogService.logSuccess(AuditAction.COD_SETTLEMENT_RESOLVED,
                auditActor.userId(), auditActor.userEmail(),
                "CodSettlementBatch", batch.getId(), batch.getReference(),
                null, null, oldValues, newValues, Map.of("differenceAmount", batch.getDifferenceAmount()));

        return toResponse(batch, itemRepository.findByBatchIdOrderByIdAsc(id));
    }

    @Transactional(readOnly = true)
    public PageResponse<CodSettlementResponse> list(int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        Pageable pageable = PageRequest.of(safePage, safeSize,
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")));
        Page<CodSettlementBatch> batches = batchRepository.findAll(pageable);
        return PageResponse.of(batches, batch -> toResponse(batch, List.of(), itemRepository.countByBatchId(batch.getId())));
    }

    @Transactional(readOnly = true)
    public CodSettlementResponse get(Long id) {
        CodSettlementBatch batch = batchRepository.findById(id)
                .orElseThrow(CodSettlementNotFoundException::new);
        List<CodSettlementItem> items = itemRepository.findByBatchIdOrderByIdAsc(id);
        return toResponse(batch, items);
    }

    private void auditCreated(CodSettlementBatch batch, int orderCount, String actor) {
        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("reference", batch.getReference());
        newValues.put("courier", batch.getCourier());
        newValues.put("expectedAmount", batch.getExpectedAmount());
        newValues.put("collectedAmount", batch.getCollectedAmount());
        newValues.put("courierFee", batch.getCourierFee());
        newValues.put("differenceAmount", batch.getDifferenceAmount());
        newValues.put("status", batch.getStatus().name());
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("orderCount", orderCount);
        metadata.put("createdBy", actor);
        AuditActor auditActor = com.nocteon.nocteon_api.common.security.ActorResolver.currentAuditActor();
        auditLogService.logSuccess(AuditAction.COD_SETTLEMENT_CREATED,
                auditActor.userId(), auditActor.userEmail(),
                "CodSettlementBatch", batch.getId(), batch.getReference(),
                null, null, null, newValues, metadata);
    }

    private CodSettlementResponse toResponse(CodSettlementBatch batch, List<CodSettlementItem> items) {
        return toResponse(batch, items, items.size());
    }

    private CodSettlementResponse toResponse(CodSettlementBatch batch, List<CodSettlementItem> items, long orderCount) {
        List<CodSettlementOrderResponse> orders = items.stream()
                .map(item -> new CodSettlementOrderResponse(
                        item.getOrder().getId(),
                        item.getOrder().getOrderNumber(),
                        item.getExpectedAmount(),
                        item.getOrder().getDeliveredAt()))
                .toList();
        return new CodSettlementResponse(
                batch.getId(),
                batch.getCourier(),
                batch.getReference(),
                batch.getPeriodStart(),
                batch.getPeriodEnd(),
                batch.getExpectedAmount(),
                batch.getCollectedAmount(),
                batch.getCourierFee(),
                batch.getDifferenceAmount(),
                batch.getStatus(),
                batch.getNotes(),
                batch.getResolutionNote(),
                batch.getResolvedBy(),
                batch.getResolvedAt(),
                batch.getCreatedBy(),
                batch.getCreatedAt(),
                orderCount,
                orders);
    }
}
