# Production readiness — v1

Last updated: 2026-12-19. This is the deploy checklist, not a wish list.

## Already green

- `./mvnw -B verify` — 1284 tests, 0 failures, 0 errors (main @ 69ef493, 2026-12-19).
- Trash responses for the coffee-data lookups expose `deletedAt` (merged
  `fix/trash-deleted-at`; `TrashBinIntegrationTest` covers the origin trash list).
- Auth P1s: `adminCreate` refuses a non-CUSTOMER role without `user:change_role`
  (`AdminUserCreationIntegrationTest`); verify-email and reset-password enforce
  a per-account request budget (10/hour per normalized e-mail, shared across
  IPs) on top of the per-IP buckets and the per-code five-failure burn
  (`OtpAttemptLimitIntegrationTest`, `PasswordLifecycleIntegrationTest`).
- Global search: result types are filtered by the caller's read authority
  (orders→`order:read`, users→`user:read`, products→`product:read`,
  categories→`category:read`, promo codes→`promo:read`, journal→`journal:read`);
  hidden types are neither returned nor counted
  (`GlobalSearchServiceCountTest`, `ModeratorPermissionsIntegrationTest`).
- Money invariants: refunds serialized on the order row (`CHECK amount > 0`),
  a later failed payment attempt cannot cancel a paid order, a late capture
  after the unpaid sweep is recorded, refunds target the PAID attempt.
- Stock invariants: inventory `UPDATE ... RETURNING` (no before/after race),
  cancellation releases only the order's remaining reservation, returns only
  on DELIVERED orders and never after cancellation.
- Checkout: the cart row is locked, so one cart creates one order. Cart first
  access uses an `ON CONFLICT (user_id)` insert, mutations lock the cart row,
  and stock checks use `availableStock` (stock minus reserved) on add/update;
  a converted cart reactivates on a new item (`CartFirstAccessIntegrationTest`).
  Real-DB last-unit COD race: one order, loser gets `InsufficientStockException`,
  stock/reserved end at 0 (`CheckoutLastUnitRaceIntegrationTest`).
- Promo codes: PERCENTAGE bounded 0–100, FIXED_AMOUNT > 0
  (`InvalidPromoDiscountValueException`, code `INVALID_PROMO_DISCOUNT`); staff
  cancellation releases the redemption so the code can be reused
  (`PromoCodeServiceTest`, `PromoCheckoutIntegrationTest`).
- Guest-cart merge: `POST /api/cart/merge` (`cart:manage`) atomically adds the
  posted lines to the logged-in cart under the cart lock (sums duplicate lines,
  enforces `availableStock`, validates body/auth, reactivates `CONVERTED` carts;
  `CartFirstAccessIntegrationTest`). Additive/not idempotent — callers clear
  local storage only after a 200.
- Payment: a blank `PAYMOB_HMAC_SECRET` refuses every webhook; prod fails
  startup without it. Amount mismatch and `pending=true` are ignored.
- Authz: `/api/dashboard/**` requires `dashboard:read` plus the endpoint
  authority; the invoice exception is ownership-scoped; actuator and docs
  require `audit:read`; `/v3/api-docs.yaml` is covered.
- API errors: stable machine-readable `code` on error responses; `INSUFFICIENT_STOCK`
  carries `details.availableQuantity`, `VARIANT_NOT_FOUND` for missing/inactive
  variants; product variants expose `availableStock` and `lowStock`.
- Uploads: size cap + magic-byte allowlist in `CloudinaryService`. Multipart
  now allows a single video up to 100 MB (`max-file-size: 100MB`,
  `max-request-size: 110MB` for overhead) while images stay capped at 5 MB;
  `CloudinaryService` checks declared size before reading the upload
  (`UploadLimitConfigTest`, `CloudinaryUploadValidationTest`).
- CSP split: JSON API `default-src 'none'`; Swagger keeps its inline policy.
- Schedulers: every job holds a database lease (`scheduler_locks`, V26) with an
  owner token (V29); the lease commits in its own transaction and only the
  current owner can release it (stale owner release is refused —
  `SchedulerLockIntegrationTest`).
- Money returns: a partial refund keeps the order `PAID` (revenue counted,
  `retryPayment` closed); only refunds summing to the paid amount set
  `REFUNDED` (`OrderRefundServiceTest`, `OrderAuditCoverageIntegrationTest`).
- COD revenue: delivering a COD order sets `paymentStatus = PAID` (cash
  collected at the door); delivering an unpaid ONLINE order stays `PENDING`
  (`OrderStatusServiceTest`).
- Payment webhook: PENDING→CONFIRMED (success) writes an `order_status_history`
  row in the same transaction with actor `system:payment-webhook`
  (`LatePaymentCaptureIntegrationTest`). A declined payment keeps the order
  `PENDING`/`FAILED` with its stock reservation and promo redemption held so
  the buyer can retry; the unpaid timeout (default 30m) still cancels and
  releases everything with `system:expiry-sweep` history
  (`PromoCheckoutIntegrationTest`, `OnlinePaymentFlowIntegrationTest`).
- Retry payment: `POST /api/orders/{id}/payment/retry` is callable by the
  owner (`order:read`, ownership enforced), only for ONLINE + PENDING +
  paymentStatus PENDING/FAILED; returns a fresh payment link, resets
  paymentStatus to PENDING and renews the timeout via
  `orders.payment_attempt_at` (V30). COD/paid/refunded/cancelled/other-owner
  are refused (`ORDER_NOT_PAYABLE` 409 / `ORDER_NOT_FOUND` 404).
  `OnlinePaymentFlowIntegrationTest` covers checkout → refresh pending →
  decline → retry/new URL → renewed timeout → success webhook → refresh paid →
  retry-after-paid → duplicate webhook no-op.
- Retry idempotency/concurrency: `retryPayment` locks the owner-scoped order row
  and reuses a still-PENDING attempt's stored payment URL (`payments.payment_url`,
  V31) instead of creating a duplicate attempt; V32 adds unique indexes on
  `payments(order_id, attempt_number)` and non-null `provider_order_id`.
  `OnlinePaymentFlowIntegrationTest` holds the first retry inside payment
  initiation and proves the second waits for the order lock instead of calling
  the gateway; both return one shared URL and only one new attempt is created.
- Customer order detail: `GET /api/orders/{id}` is owner-scoped (`order:read` +
  `findByIdAndUserId`); another customer gets 404 `ORDER_NOT_FOUND`
  (`OnlinePaymentFlowIntegrationTest`).
- Payment e-mails: a declined retryable attempt sends `PAYMENT_FAILED` with
  the latest FAILED attempt's amount/currency, `orderUrl` and `retryUrl`; order
  confirmation and payment success carry `orderUrl`. Links use the
  locale-prefixed storefront route `/{en|ar}/account/orders/{id}`; `retryUrl`
  adds `?retry=1`. Duplicate failure webhooks send no second e-mail. Mail
  `AFTER_COMMIT` listeners run on `emailTaskExecutor` with `REQUIRES_NEW`
  because Spring 7 invokes them in `afterCompletion` while the original
  EntityManager is still bound: a joined call fails with "No active
  transaction", and a synchronous REQUIRES_NEW would hold one pooled connection
  while waiting for a second. Integration tests mock Brevo for inspected sends;
  test properties point Brevo at localhost so the suite never uses real egress
  (`OrderInvoiceIntegrationTest`, `OrderAuditCoverageIntegrationTest`,
  `OnlinePaymentFlowIntegrationTest`, `OrderEmailLinksTest`).
- COD refunds are manual cash records (no gateway payment exists): the refund
  row carries `gatewayReference = null` / `manual = true`; partial keeps PAID,
  full sets REFUNDED (`OrderRefundServiceTest`).
- Secret scanning: `.gitleaks.toml` + CI job; rotation runbook in
  `docs/SECRET-ROTATION.md`.

## Deploy blockers (must)

- [ ] `PAYMOB_HMAC_SECRET` set in the deployment (otherwise startup fails).
- [ ] `JWT_PRIVATE_KEY` / `JWT_PUBLIC_KEY` set (startup already fails without).
- [ ] `CORS_ALLOWED_ORIGINS` names the real storefront/dashboard origins.
- [ ] `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` set (the local
      `postgres/postgres` defaults are rejected by `ProdConfigGuard`).
- [x] `git push origin main` — pushed 2026-12-19 (origin/main matches local main).
- [ ] `SPRING_PROFILES_ACTIVE=prod`.
- [ ] Migration dry-run for V26 (`scheduler_locks`), V27
      (`order_refunds.amount > 0`), V28 (`verification_codes.failed_attempts`),
      V29 (`scheduler_locks.owner`), V30 (`orders.payment_attempt_at`),
      V31 (`payments.payment_url`) and V32 (`payments` unique indexes on
      `(order_id, attempt_number)` and non-null `provider_order_id`) against a
      production copy. If existing data has duplicate attempt numbers/provider
      order ids, reconcile them before V32 or deployment will fail.
- [ ] Rotate every token exposed by the old `.quality` artifacts
      (`docs/SECRET-ROTATION.md`); deletion from the tip is not rotation.

## Pre-deploy

- [ ] Full `./mvnw -B verify` on the exact commit being released.
- [ ] Backup the production database.
- [ ] Brevo dashboard: create/configure the `payment-failed` template and set
      `BREVO_TEMPLATE_PAYMENT_FAILED` in Render (`sync: false`); variables:
      `customerName`, `orderNumber`, `orderUrl`, `retryUrl`, `amount`,
      `currency`, `subject`. Update `order-confirmation` and `payment-success`
      templates to render their `orderUrl` parameter.
- [ ] Check the Render health path `/actuator/health/readiness`.
- [ ] Confirm the app logs at INFO in prod and does not log SQL bind values.
- [ ] Confirm the dashboard origin is in CORS and the storefront can reach
      `/api/settings`, `/api/cart`, `/api/orders`.

## Post-deploy smoke

- [ ] Anonymous `GET /api/settings` → 200 with the security headers.
- [ ] `GET /v3/api-docs` anonymous → 401; with `audit:read` → 200.
- [ ] A CUSTOMER token cannot read `/api/dashboard/orders` → 403.
- [ ] COD checkout creates one order and one reservation.
- [ ] A Paymob sandbox webhook with the configured secret marks the payment
      PAID; the same payload with a tampered HMAC is ignored.
- [ ] `GET /actuator/health/readiness` → UP.

## Known P1 backlog (not deploy blockers)

Reported by the adversarial, security and business-logic reviews: **none
remaining** — all reported P1 items are resolved and covered by the tests
listed under "Already green".
