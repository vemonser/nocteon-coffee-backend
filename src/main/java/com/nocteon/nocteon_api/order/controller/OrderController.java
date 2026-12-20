package com.nocteon.nocteon_api.order.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ContentDisposition;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;

import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.common.dto.ApiResponse;
import com.nocteon.nocteon_api.common.dto.BaseFilterRequest;
import com.nocteon.nocteon_api.common.dto.PageResponse;
import com.nocteon.nocteon_api.common.ratelimit.RateLimiterService;
import com.nocteon.nocteon_api.common.util.ClientIpResolver;
import com.nocteon.nocteon_api.order.dto.request.BulkUpdateOrderStatusRequest;
import com.nocteon.nocteon_api.order.dto.request.CreateOrderNoteRequest;
import com.nocteon.nocteon_api.order.dto.request.CreateOrderRequest;
import com.nocteon.nocteon_api.order.dto.request.CreateRefundRequest;
import com.nocteon.nocteon_api.order.dto.request.CreateReturnRequest;
import com.nocteon.nocteon_api.order.dto.request.OrderFilterRequest;
import com.nocteon.nocteon_api.order.dto.request.UpdateOrderStatusRequest;
import com.nocteon.nocteon_api.order.dto.request.UpdateShipmentRequest;
import com.nocteon.nocteon_api.order.dto.response.BulkStatusResultResponse;
import com.nocteon.nocteon_api.order.dto.response.OrderConfirmationResendResponse;
import com.nocteon.nocteon_api.order.dto.response.OrderNoteResponse;
import com.nocteon.nocteon_api.order.dto.response.OrderPaymentDetailsResponse;
import com.nocteon.nocteon_api.order.dto.response.OrderPaymentResponse;
import com.nocteon.nocteon_api.order.dto.response.OrderRefundResponse;
import com.nocteon.nocteon_api.order.dto.response.OrderResponse;
import com.nocteon.nocteon_api.order.dto.response.OrderReturnResponse;
import com.nocteon.nocteon_api.order.enums.ReturnStatus;
import com.nocteon.nocteon_api.order.dto.response.OrderShipmentResponse;
import com.nocteon.nocteon_api.order.dto.response.OrderStatsResponse;
import com.nocteon.nocteon_api.order.dto.response.OrderStatusHistoryResponse;
import com.nocteon.nocteon_api.order.entity.OrderRefund;
import com.nocteon.nocteon_api.payment.service.PaymentWebhookInboxService;
import com.nocteon.nocteon_api.order.entity.OrderStatusHistory;
import com.nocteon.nocteon_api.order.service.BulkOrderStatusService;
import com.nocteon.nocteon_api.order.service.OrderConfirmationEmailService;
import com.nocteon.nocteon_api.order.service.OrderInvoiceService;
import com.nocteon.nocteon_api.order.service.OrderNoteService;
import com.nocteon.nocteon_api.order.service.OrderQueryService;
import com.nocteon.nocteon_api.order.service.OrderRefundService;
import com.nocteon.nocteon_api.order.service.OrderReturnService;
import com.nocteon.nocteon_api.order.service.OrderService;
import com.nocteon.nocteon_api.order.service.OrderShipmentService;
import com.nocteon.nocteon_api.order.service.OrderStatsService;
import com.nocteon.nocteon_api.order.service.OrderStatusService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RestController
@RequestMapping("/api")
@Validated
@RequiredArgsConstructor
@Slf4j
public class OrderController {

        private final OrderService orderService;
        private final OrderQueryService orderQueryService;
        private final OrderStatusService orderStatusService;
        private final BulkOrderStatusService bulkOrderStatusService;
        private final OrderNoteService orderNoteService;
        private final OrderShipmentService orderShipmentService;
        private final OrderRefundService orderRefundService;
        private final OrderReturnService orderReturnService;
        private final OrderStatsService orderStatsService;
        private final OrderInvoiceService orderInvoiceService;
        private final OrderConfirmationEmailService orderConfirmationEmailService;
        private final RateLimiterService rateLimiterService;
        private final ClientIpResolver clientIpResolver;
        private final PaymentWebhookInboxService paymentWebhookInboxService;

        @PostMapping("/orders")
        @PreAuthorize("hasAuthority('order:create')")
        public ResponseEntity<ApiResponse<OrderPaymentResponse>> createOrder(
                        @Valid @RequestBody CreateOrderRequest request,
                        @AuthenticationPrincipal UserPrincipal principal) {
                return ResponseEntity.status(HttpStatus.CREATED)
                                .body(ApiResponse.success(
                                                orderService.createOrder(request, principal),
                                                "Order created"));
        }

        @PostMapping("/orders/{orderId}/payment/retry")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<OrderPaymentResponse>> retryPayment(
                        @PathVariable Long orderId,
                        @AuthenticationPrincipal UserPrincipal principal) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                                orderService.retryPayment(orderId, principal),
                                                "Payment link regenerated"));
        }

        @PostMapping("/orders/payment/webhook")
        public ResponseEntity<ApiResponse<Void>> paymentWebhook(
                        @RequestParam String hmac,
                        @RequestBody String rawBody,
                        HttpServletRequest servletRequest) {

                String clientIp = extractClientIp(servletRequest);

                if (!rateLimiterService.tryConsumeWebhook(clientIp)) {
                        log.warn("Webhook rate limit exceeded");
                        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
                }

                paymentWebhookInboxService.receive(hmac, rawBody);
                return ResponseEntity.ok().build();
        }

        private String extractClientIp(HttpServletRequest request) {
                return clientIpResolver.resolve(request);
        }

        @GetMapping("/orders/me")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<PageResponse<OrderResponse>>> getMyOrders(
                        @Valid
                        @ModelAttribute BaseFilterRequest filter,
                        @AuthenticationPrincipal UserPrincipal principal) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                                orderQueryService.getUserOrders(principal, filter),
                                                "Orders retrieved"));
        }

        @GetMapping("/orders/{id}")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<OrderResponse>> getMyOrder(
                        @PathVariable Long id,
                        @AuthenticationPrincipal UserPrincipal principal) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                                orderQueryService.getUserOrder(id, principal),
                                                "Order retrieved"));
        }

        /**
         * The orders of the dashboard, with EVERY filter the list offers.
         *
         * <p>The filters are the same ones the counts endpoint takes, so the
         * cards and the rows always describe the same set.
         */
        @GetMapping("/dashboard/orders")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<PageResponse<OrderResponse>>> getAllOrders(
                        @Valid @ModelAttribute OrderFilterRequest filter) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                                orderQueryService.getAllOrders(filter),
                                                "Orders retrieved"));
        }

        /**
         * The counts of the filtered set.
         *
         * <p>What the cards behind the list show, so a card can never
         * contradict the rows below it.
         */
        @GetMapping("/dashboard/orders/stats")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<OrderStatsResponse>> getOrderStats(
                        @Valid @ModelAttribute OrderFilterRequest filter) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                orderStatsService.getStats(filter),
                                "Order statistics retrieved"));
        }

        @GetMapping("/dashboard/orders/{id}")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<OrderResponse>> getById(@PathVariable Long id) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                orderQueryService.getById(id),
                                "Order retrieved"));
        }

        /**
         * The status history of an order, oldest first.
         *
         * <p>The chain of the order: placed, confirmed, shipped, delivered —
         * with who moved it and why.
         */
        @GetMapping("/dashboard/orders/{id}/history")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<List<OrderStatusHistoryResponse>>> getHistory(@PathVariable Long id) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                orderStatusService.getHistory(id).stream()
                                                .map(OrderController::toHistoryResponse)
                                                .toList(),
                                "Order history retrieved"));
        }

        /**
         * Change the status of an order.
         *
         * <p>The transition is validated against the state machine, and the
         * history row is written in the same transaction.
         */
        @PutMapping("/dashboard/orders/{id}/status")
        @PreAuthorize("hasAuthority('order:update')")
        public ResponseEntity<ApiResponse<OrderResponse>> updateStatus(
                        @PathVariable Long id,
                        @Valid @RequestBody UpdateOrderStatusRequest request,
                        @AuthenticationPrincipal UserPrincipal principal) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                orderStatusService.updateStatusForAdmin(id, request, actorOf(principal)),
                                "Order status updated"));
        }

        /**
         * Change the status of MANY orders in one call (FE-18b).
         *
         * <p>The dashboard's bulk bar used to send one request per row,
         * sequentially, because only the single-order endpoint existed. This
         * is the same operation for a batch: the same state machine, the same
         * history row, the same permission — and one transaction PER ROW, so a
         * refusal later in the batch cannot undo a change that already
         * committed.
         *
         * <p>The answer is the standard envelope carrying one result per id
         * (in the order sent). A refused or unknown order is a {@code 200}
         * with {@code success=false} and the server's own sentence: it is one
         * row's outcome, not the failure of the call. The call itself fails
         * (400) only for a body the endpoint cannot use — no ids, more than
         * 100 ids, no status.
         */
        @PutMapping("/dashboard/orders/bulk-status")
        @PreAuthorize("hasAuthority('order:update')")
        public ResponseEntity<ApiResponse<List<BulkStatusResultResponse>>> bulkUpdateStatus(
                        @Valid @RequestBody BulkUpdateOrderStatusRequest request,
                        @AuthenticationPrincipal UserPrincipal principal) {

                List<BulkStatusResultResponse> results = bulkOrderStatusService
                                .bulkUpdate(request, actorOf(principal));

                return ResponseEntity.ok(
                                ApiResponse.success(results, "Order statuses updated"));
        }

        /** The internal notes of an order, newest first. */
        @GetMapping("/dashboard/orders/{id}/notes")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<List<OrderNoteResponse>>> getNotes(@PathVariable Long id) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                orderNoteService.getNotes(id).stream()
                                                .map(OrderController::toNoteResponse)
                                                .toList(),
                                "Order notes retrieved"));
        }

        /** Add an internal note. */
        @PostMapping("/dashboard/orders/{id}/notes")
        @PreAuthorize("hasAuthority('order:update')")
        public ResponseEntity<ApiResponse<OrderNoteResponse>> addNote(
                        @PathVariable Long id,
                        @Valid @RequestBody CreateOrderNoteRequest request,
                        @AuthenticationPrincipal UserPrincipal principal) {
                return ResponseEntity.status(HttpStatus.CREATED)
                                .body(ApiResponse.success(
                                                toNoteResponse(
                                                                orderNoteService.addNote(id, request, actorOf(principal))),
                                                "Order note added"));
        }

        /** The shipment of an order. */
        @GetMapping("/dashboard/orders/{id}/shipment")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<OrderShipmentResponse>> getShipment(@PathVariable Long id) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                orderShipmentService.getShipment(id),
                                "Order shipment retrieved"));
        }

        /** Record (or change) the shipment of an order. */
        @PutMapping("/dashboard/orders/{id}/shipment")
        @PreAuthorize("hasAuthority('order:update')")
        public ResponseEntity<ApiResponse<OrderShipmentResponse>> updateShipment(
                        @PathVariable Long id,
                        @Valid @RequestBody UpdateShipmentRequest request) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                orderShipmentService.updateShipment(id, request),
                                "Order shipment updated"));
        }

        /** The payment of an order, with the refunds and the net paid. */
        @GetMapping("/dashboard/orders/{id}/payment")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<OrderPaymentDetailsResponse>> getPayment(@PathVariable Long id) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                orderQueryService.getPaymentDetails(id),
                                "Order payment retrieved"));
        }

        /**
         * Record a refund.
         *
         * <p>The money is returned through the payment gateway (Paymob) before the
         * row is written: {@code PaymentService.refund} is invoked with the payment
         * and the amount, and its gateway reference is stored on the refund. A
         * refund row therefore means the customer has the money back.
         */
        @PostMapping("/dashboard/orders/{id}/refund")
        @PreAuthorize("hasAuthority('order:update')")
        public ResponseEntity<ApiResponse<OrderRefundResponse>> refund(
                        @PathVariable Long id,
                        @Valid @RequestBody CreateRefundRequest request,
                        @AuthenticationPrincipal UserPrincipal principal) {
                return ResponseEntity.status(HttpStatus.CREATED)
                                .body(ApiResponse.success(
                                                orderRefundService.refund(id, request, actorOf(principal)),
                                                "Order refund recorded"));
        }

        /** The refunds of an order, oldest first. */
        @GetMapping("/dashboard/orders/{id}/refunds")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<List<OrderRefundResponse>>> getRefunds(@PathVariable Long id) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                orderRefundService.getRefunds(id),
                                "Order refunds retrieved"));
        }

        // ─── returns / RMA (FE-20) ────────────────────────────────────────────

        /**
         * The returns of an order, newest first.
         *
         * <p>Read with the same {@code order:read} as the rest of the order
         * page: a return is part of the order, not a separate module.
         */
        @GetMapping("/dashboard/orders/{id}/returns")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<ApiResponse<List<OrderReturnResponse>>> getReturns(@PathVariable Long id) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                                orderReturnService.getReturns(id),
                                                "Order returns retrieved"));
        }

        /**
         * Record a return: which lines came back, how many, and why.
         *
         * <p>Recording a return does NOT move stock — approval does. The
         * quantities are validated against what is still returnable on each
         * line, and at least one line with a reason is required.
         */
        @PostMapping("/dashboard/orders/{id}/returns")
        @PreAuthorize("hasAuthority('order:update')")
        public ResponseEntity<ApiResponse<OrderReturnResponse>> createReturn(
                        @PathVariable Long id,
                        @Valid @RequestBody CreateReturnRequest request,
                        @AuthenticationPrincipal UserPrincipal principal) {
                return ResponseEntity.status(HttpStatus.CREATED)
                                .body(ApiResponse.success(
                                                orderReturnService.create(id, request, actorOf(principal)),
                                                "Order return recorded"));
        }

        /**
         * Approve a return: the units go back into stock.
         *
         * <p>The restock is written through the inventory movement service
         * (reason RETURN), so the stock log explains it. Approving an already
         * approved return is a retry — it answers the row and restocks nothing.
         */
        @PostMapping("/dashboard/orders/{id}/returns/{returnId}/approve")
        @PreAuthorize("hasAuthority('order:update')")
        public ResponseEntity<ApiResponse<OrderReturnResponse>> approveReturn(
                        @PathVariable Long id,
                        @PathVariable Long returnId,
                        @AuthenticationPrincipal UserPrincipal principal) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                                orderReturnService.decide(id, returnId, ReturnStatus.APPROVED,
                                                                actorOf(principal)),
                                                "Order return approved"));
        }

        /** Reject a return: nothing is restocked, and the decision is final. */
        @PostMapping("/dashboard/orders/{id}/returns/{returnId}/reject")
        @PreAuthorize("hasAuthority('order:update')")
        public ResponseEntity<ApiResponse<OrderReturnResponse>> rejectReturn(
                        @PathVariable Long id,
                        @PathVariable Long returnId,
                        @AuthenticationPrincipal UserPrincipal principal) {
                return ResponseEntity.ok(
                                ApiResponse.success(
                                                orderReturnService.decide(id, returnId, ReturnStatus.REJECTED,
                                                                actorOf(principal)),
                                                "Order return rejected"));
        }

        /**
         * The invoice of an order, as a PDF.
         *
         * <p>Drawn from the order's own stored prices, so it says what was sold
         * for what, on the day it was sold. {@code lang=ar} renders the Arabic
         * document (right-to-left, an embedded Unicode font), anything else the
         * English one.
         *
         * <p>The response is the FILE, not the JSON envelope the rest of the API
         * speaks: a browser saves what a {@code ResponseEntity<byte[]>} carries,
         * and wrapping the bytes in {@code ApiResponse} would make every client
         * base64-decode a PDF.
         */
        @GetMapping("/dashboard/orders/{id}/invoice")
        @PreAuthorize("hasAuthority('order:read')")
        public ResponseEntity<byte[]> getInvoice(
                        @PathVariable Long id,
                        @RequestParam(name = "lang", required = false, defaultValue = "en") String lang,
                        @AuthenticationPrincipal UserPrincipal principal) {

                OrderInvoiceService.InvoiceDocument invoice = orderInvoiceService.invoice(id, lang, principal);

                return ResponseEntity.ok()
                                .contentType(MediaType.APPLICATION_PDF)
                                .header(HttpHeaders.CONTENT_DISPOSITION,
                                                ContentDisposition.attachment()
                                                                .filename(invoice.filename())
                                                                .build()
                                                                .toString())
                                .contentLength(invoice.content().length)
                                .body(invoice.content());
        }

        /**
         * Send the order confirmation again.
         *
         * <p>Reuses the transactional e-mail plumbing: a fresh {@code email_log}
         * row is written, the send is attempted inline, and the message returned
         * is the one the dashboard shows — the backend's own sentence, already in
         * the caller's language.
         */
        @PostMapping("/dashboard/orders/{id}/confirmation-email")
        @PreAuthorize("hasAuthority('order:update')")
        public ResponseEntity<com.nocteon.nocteon_api.common.dto.ApiResponse<OrderConfirmationResendResponse>> resendConfirmation(
                        @PathVariable Long id) {

                OrderConfirmationEmailService.ResendOutcome outcome = orderConfirmationEmailService
                                .resendConfirmation(id);

                return ResponseEntity.ok(
                                ApiResponse.success(
                                                OrderConfirmationResendResponse.builder()
                                                                .orderId(outcome.orderId())
                                                                .recipientEmail(outcome.recipientEmail())
                                                                .emailStatus(outcome.status())
                                                                .build(),
                                                outcome.message()));
        }

        // ─── mapping ───────────────────────────────────────────────────────────

        /** Who did it: the e-mail of the admin, or the system. */
        private static String actorOf(UserPrincipal principal) {
                if (principal == null || principal.getUser() == null) {
                        return "system";
                }
                return principal.getUser().getEmail();
        }

        private static OrderStatusHistoryResponse toHistoryResponse(OrderStatusHistory row) {
                return OrderStatusHistoryResponse.builder()
                                .id(row.getId())
                                .orderId(row.getOrder() != null ? row.getOrder().getId() : null)
                                .fromStatus(row.getFromStatus())
                                .toStatus(row.getToStatus())
                                .note(row.getNote())
                                .changedBy(row.getChangedBy())
                                .notifyCustomer(row.isNotifyCustomer())
                                .eventType(row.getEventType())
                                .createdAt(row.getCreatedAt())
                                .build();
        }

        private static OrderNoteResponse toNoteResponse(
                        com.nocteon.nocteon_api.order.entity.OrderNote note) {
                return OrderNoteResponse.builder()
                                .id(note.getId())
                                .orderId(note.getOrder() != null ? note.getOrder().getId() : null)
                                .author(note.getAuthor())
                                .body(note.getBody())
                                .internal(note.isInternal())
                                .createdAt(note.getCreatedAt())
                                .build();
        }
}
