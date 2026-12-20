# Production readiness — v1

Last updated: 2026-12-20. This is the deploy checklist, not a wish list.

> Migration layout (pre-production): schema migrations are consolidated into
> `V1..V25`; former `V26..V35` changes were folded into their owning files
> (`V2` auth, `V4` commerce, `V9` audit/operational tables, `V10` foreign keys,
> `V11` permissions). The local database was wiped and rebuilt from migrations
> + `db/seed`. While still experimental, edit the owning schema file instead of
> adding version numbers; after a production baseline, add new versioned files.

## Already green

- `./mvnw -B clean verify` — 1496 tests, 0 failures, 0 errors (2026-12-21).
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
- Schedulers: every job holds a database lease (`scheduler_locks`, V9) with an
  owner token (`scheduler_locks.owner`); the lease commits in its own transaction and only the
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
  `orders.payment_attempt_at`. COD/paid/refunded/cancelled/other-owner
  are refused (`ORDER_NOT_PAYABLE` 409 / `ORDER_NOT_FOUND` 404).
  `OnlinePaymentFlowIntegrationTest` covers checkout → refresh pending →
  decline → retry/new URL → renewed timeout → success webhook → refresh paid →
  retry-after-paid → duplicate webhook no-op.
- Retry idempotency/concurrency: `retryPayment` locks the owner-scoped order row
  and reuses a still-PENDING attempt's stored payment URL (`payments.payment_url`)
  instead of creating a duplicate attempt; `payments(order_id, attempt_number)`
  and `provider_order_id` are unique constraints (multiple NULL provider ids
  allowed).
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
- Monitoring & operational alerts: `/actuator/prometheus` is exposed and gated
  by the existing `/actuator/**` -> `audit:read` rule (anonymous 401, customer
  403, staff 200); Boot 4's Prometheus export is explicitly enabled. Custom
  `PaymentMetrics` counters cover payment webhooks by outcome (success, failed,
  duplicate, pending, invalid_hmac, missing_payload, missing_order,
  unknown_payment, amount_mismatch, late_capture), checkouts by method, retries
  reused/new, attempts, refunds manual/gateway, expired unpaid orders and
  gateway errors. `HttpErrorAlertFilter` turns any non-actuator HTTP 5xx into a
  CRITICAL `HTTP_SERVER_ERROR` alert (4xx ignored); payment webhooks raise
  `WEBHOOK_INVALID_HMAC`, `WEBHOOK_UNKNOWN_PAYMENT`, `WEBHOOK_AMOUNT_MISMATCH`
  and `LATE_PAYMENT_CAPTURE`. Alerts are deduped per type+key by a configurable
  cooldown (`ALERT_COOLDOWN`, default 5m) with a bounded dedupe map, persisted
  in the caller transaction to `system_alerts` (V9) so the payment webhook
  reuses its pooled connection instead of opening a second one while holding
  row locks (a rolled-back capture leaves no alert), logged as `SYSTEM_ALERT`,
  and pushed after commit to the optional Slack-compatible `ALERT_WEBHOOK_URL`
  on a dedicated `alertTaskExecutor` with AbortPolicy (queue saturation drops
  the webhook, never runs HTTP on the request thread). Staff-only
  `GET /api/dashboard/alerts` (`dashboard:read` + `audit:read`) lists recent
  alerts. Committed responses mid-stream (SSE disconnect) are not alerted.
  Alerting failures never break the business request. Tests: `PaymentMetricsTest`,
  `AlertServiceTest`, `AlertWebhookNotifierTest`, `HttpErrorAlertFilterTest`,
  `AsyncConfigTest`, `PaymentMonitoringIntegrationTest`,
  `OnlinePaymentFlowIntegrationTest` (counter checks) and
  `LatePaymentCaptureIntegrationTest` (durable late-capture alert).
- COD courier reconciliation: `POST /api/dashboard/cod-settlements`
  (`finance:reconcile`, admin-only) locks unassigned DELIVERED COD orders in
  the period, records expected totals, reported collected cash, courier fee and
  the difference (`collected - expected`), attaches each order once (unique
  `order_id`), and exposes list/detail plus `POST .../{id}/resolve` for a
  DISCREPANCY with a mandatory resolution note (MATCHED batches are not
  resolvable; only DISCREPANCY moves to RESOLVED). Creation/resolution are
  audited as `COD_SETTLEMENT_CREATED` / `COD_SETTLEMENT_RESOLVED`
  (`CodSettlementIntegrationTest`). Concurrent constraint collisions are translated to
  409 `DUPLICATE_SETTLEMENT_REFERENCE` / `SETTLEMENT_CONFLICT`; replay counters use an
  atomic increment and manual reconciliation shares the scheduler lock (`RECONCILIATION_RUNNING`).
  New `finance:reconcile` permission is
  granted to ADMIN only and added to sensitive-permission tracking.
- Paymob webhook inbox + replay: every webhook is stored raw before processing
  in `payment_webhook_events` (V4; raw body, HMAC, transaction/order ids,
  status, result, error, replay count). Processing still runs through
  `PaymentService.handleCallback` with HMAC verification and idempotency,
  updating the inbox row to PROCESSED / IGNORED / INVALID_SIGNATURE / FAILED.
  Admin-only `GET /api/dashboard/payment-webhooks` (filter by status),
  `GET .../{id}` (raw detail), and `POST .../{id}/replay` (re-verifies HMAC and
  reuses idempotency) require `finance:reconcile`
  (`PaymentWebhookInboxIntegrationTest`, `PaymentWebhookInboxServiceTest`).
- Paymob reconciliation: `POST /api/dashboard/payments/reconcile` (admin
  `finance:reconcile`) and optional scheduled job (`PAYMOB_RECONCILE_ENABLED`,
  default off locally, on in render.yaml; `SchedulerLock` lease) ask Paymob's
  `POST /api/ecommerce/orders/transaction_inquiry` for stale PENDING payments
  (`PAYMOB_RECONCILE_GRACE_MINUTES`, default 10; batch size default 25) and
  apply the result through `reconcileTransaction` using the same order lock,
  history and idempotency path with actor `system:payment-reconciliation`.
  Inquiry calls happen outside DB transactions; transport failures become 502
  gateway errors, count as reconciliation errors and raise a
  `PAYMENT_RECONCILIATION_ERROR` alert. Report counts checked/paid/declined/
  pending/late captured/not found/duplicate/ignored/errors; metrics add
  `nocteon.payment.reconciliation`. Tests: `PaymentReconciliationIntegrationTest`,
  `PaymentServiceInquiryTest`, `PaymentReconciliationSchedulerTest`.
- COD refunds are manual cash records (no gateway payment exists): the refund
  row carries `gatewayReference = null` / `manual = true`; partial keeps PAID,
  full sets REFUNDED (`OrderRefundServiceTest`).
- Secret scanning: `.gitleaks.toml` + CI job; rotation runbook in
  `docs/SECRET-ROTATION.md`.
- AI shopping assistant backend (streaming, policies, brewing suitability,
  owner orders, confirmed cart proposals):
  - `POST /api/ai/chat/stream` returns SSE (`text.delta`, `products`,
    `cart.proposal`, `cart.confirmed`, `error`, `done`) and replaces the old
    JSON `POST /api/ai/chat`; `GET /history`, `DELETE /session`,
    `POST /cart/confirm` and `POST /cart/cancel` stay behind `AI_ENABLED` /
    `AI_CHATBOT_ENABLED`. Chat has a dedicated 30-requests/5-minutes bucket.
  - Session safety: Redis history keys are owner-scoped (`user:<id>` / `guest`)
    and `history`/`session` use the JWT principal; guest chat only accepts a
    server-generated UUID handle. Redis outages keep chat streaming (rate
    limiter fails open; chat auth degrades to guest) while proposal
    create/confirm/cancel fail closed with a localized 503; Redis proposal
    calls sit outside DB transactions. Stream timeout is configurable via
    `AI_CHAT_STREAM_TIMEOUT_MS` (default 120000) and emits localized `error` +
    `done`; provider failures emit any accumulated products/cart side-effect
    events before the terminal error.
  - Tools: existing catalog search/details/guides plus
    `find_products_for_brewing_method` (0–100 scores mapped to localized
    AR/EN labels by turn language; numeric scores never reach the model),
    `get_store_policy` (published policies with both ar+en only),
    owner-scoped `get_my_orders` / `get_order_status` from the JWT (guests are
    told to log in), and `propose_add_to_cart` / `confirm_cart_proposal`
    (Redis pending proposal + owner-scoped latest-pending index for typed
    confirmation in a later turn, 10-minute TTL, atomic compare-and-delete
    so wrong callers cannot burn proposals and confirm/cancel has one winner;
    multi-variant products require the visitor's matching choice; guest gets
    `GUEST_LOCAL` action, authenticated gets `SERVER_CART`; concurrent confirms
    add once; failed/expired/mismatched proposals are opaque 404). Tool calls
    are capped at 8 per turn; policy content is capped at 20,000 characters.
  - Store policy dashboard API `/api/dashboard/policies` (list/get/create/
    update/soft-delete/restore/permanent) gated by ADMIN `policy:*`
    permissions, bilingual ar/en validation, HTML rejection, version increment,
    audit rows (including restore with `ENTITY_RESTORE` + version bump).
  - Seeds: `turkish`, `moka-pot`, `filter` brewing methods with AR/EN guides
    (linked by slug, not ids); suitability scores added for the four seeded
    coffees (Brazil Mogiana Turkish 98 / Filter 86 / Moka Pot 94); three
    unpublished draft policies (`returns`, `usage`, `shipping`) waiting for
    approved copy. **Production Flyway loads only `db/migration`, not
    `db/seed`**: in production create brewing methods/guides, product scores
    and published policies via the dashboard/admin API after first login.
    Re-run `POST /api/dashboard/ai/reindex` after seed/catalog changes.
  - Tests: `AiChatServiceTest`, `AiChatStreamIntegrationTest`,
    `AiChatStreamDisabledIntegrationTest`, `AiChatFunctionsTest`,
    `AiChatPromptContractTest`, `AiChatSessionOwnershipIntegrationTest`
    (including real Bearer JWT), `AiChatRedisDegradationIntegrationTest`,
    `AiChatControllerFailureEventsTest`, `CartProposalStoreTest`,
    `CartProposalServiceTest`, `AiCartConfirmationIntegrationTest`,
    `CustomerOrderLookupTest`/`CustomerOrderLookupIntegrationTest`,
    `StorePolicyCrudIntegrationTest`, `StorePolicyLookupServiceTest`,
    `AiAssistantSeedDataTest`, `BrewingSuitabilityTest`,
    `BrewingMethodAliasesTest`, `RateLimitFilterTest`,
    `JwtAuthFilterRedisOutageTest`.

## Deploy blockers (must)

- [ ] `PAYMOB_HMAC_SECRET` set in the deployment (otherwise startup fails).
- [ ] `JWT_PRIVATE_KEY` / `JWT_PUBLIC_KEY` set (startup already fails without).
- [ ] `CORS_ALLOWED_ORIGINS` names the real storefront/dashboard origins.
- [ ] `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` set (the local
      `postgres/postgres` defaults are rejected by `ProdConfigGuard`).
- [x] `git push origin main` — pushed 2026-12-20 (origin/main matches local main).
- [ ] `SPRING_PROFILES_ACTIVE=prod`.
- [ ] Migration dry-run for the consolidated schema `V1..V25` plus
      `V100..V117` seed on a fresh database (local wipe/rebuild verified; prod
      database does not exist yet). If an old dev database is kept instead of
      wiped, its Flyway history/checksums reference removed V26..V35 files and
      it must be recreated from seed.
- [ ] Rotate every token exposed by the old `.quality` artifacts
      (`docs/SECRET-ROTATION.md`); deletion from the tip is not rotation.

## Pre-deploy

- [ ] Full `./mvnw -B verify` on the exact commit being released.
- [ ] Backup the production database.
- [x] Brevo dashboard templates updated 2026-12-20 (verified live):
      `Order Confirmation #1` and `Payment Success #2` now render
      `{{ params.orderUrl }}`; `Payment Failed #6` is Active with
      `customerName`, `orderNumber`, `orderUrl`, `retryUrl`, `amount`,
      `currency` and `subject`.
- [ ] Set `BREVO_TEMPLATE_PAYMENT_FAILED=6` in the Render service (and confirm
      `BREVO_TEMPLATE_ORDER_CONFIRMATION=1` / `BREVO_TEMPLATE_PAYMENT_SUCCESS=2`).
      `render.yaml` already declares `BREVO_TEMPLATE_PAYMENT_FAILED` with
      `sync: false`. Both logged-in Render workspaces (`abdelrhman` and
      `vemonser`) showed 0 services on 2026-12-20, so this stays pending until
      the service/blueprint exists.
- [ ] (Optional) Set `ALERT_WEBHOOK_URL` in Render to a Slack-compatible
      incoming webhook for push alerts; left blank, alerts remain in
      `system_alerts`, logs and `/api/dashboard/alerts`. Scrape
      `/actuator/prometheus` with an `audit:read` token for external
      dashboards/alert rules.
- [ ] Confirm Render env `PAYMOB_RECONCILE_ENABLED=true` (declared in
      render.yaml) and optionally tune `PAYMOB_RECONCILE_GRACE_MINUTES=10`.
      The scheduler stays off in local/test unless explicitly enabled.
- [ ] Check the Render health path `/actuator/health/readiness`.
- [ ] Confirm the app logs at INFO in prod and does not log SQL bind values.
- [ ] Confirm the dashboard origin is in CORS and the storefront can reach
      `/api/settings`, `/api/cart`, `/api/orders`.
- [ ] AI assistant follow-ups before storefront launch: implement the Next.js
      BFF adapter + Vercel AI SDK widget/confirmation card/guest local cart
      (separate plan); dashboard policy CRUD UI (separate plan); replace the
      unpublished policy drafts with approved Arabic/English copy; verify live
      streaming + tool calling against the configured Groq/Ollama chat model;
      call `POST /api/dashboard/ai/reindex` after seed/catalog changes.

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
