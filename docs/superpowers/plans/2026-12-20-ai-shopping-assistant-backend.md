# AI Shopping Assistant — Backend Implementation Plan (Plan 1 of 3)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement the backend half of the streamed coffee shopping assistant: dashboard-managed policies, brewing-method suitability/exposure, owner-scoped orders and carts via confirmed proposals, and the Spring SSE streaming/confirmation contract behind the existing AI flags.

**Architecture:** Spring owns the model, prompt, tools, policy/order/cart truth, Redis conversation history and Redis cart proposals. Existing catalog tools are extended and new tools are added to `AiChatFunctions` with a per-turn `AiTurnContext`; `AiChatService` streams model text as `Flux<AiChatStreamEvent>` collected by an `SseEmitter` controller. Next.js BFF, Vercel AI SDK widget, and dashboard policy UI are separate follow-up plans in their own repositories; this plan's evidence gate covers the backend contract, not the full-spec browser/BFF criterion.

**Tech Stack:** Java 25, Spring Boot/MVC, Spring AI 2.0.1, PostgreSQL 16 + Flyway, Redis (StringRedisTemplate), Lombok, JUnit 5, Mockito, MockMvc.

**Spec:** `docs/superpowers/specs/2026-12-20-ai-shopping-assistant-design.md`

## Global Constraints

- Java 25 only: `export JAVA_HOME=/home/abdelrhman/.local/share/mise/installs/java/25 && export PATH="$JAVA_HOME/bin:$PATH"`.
- Work only in `/home/abdelrhman/Developments/2026/side-projects/nocteon/nocteon-backend-fix-audit` on `main`.
- Pre-production migration rule: modify original `V1..V25` files / seeds `V100..V117`; never add `V26+`. After migration/seed edits, stop local backends, drop/recreate `nocteon_db`, allow Flyway to migrate+seed, then run `./mvnw -B clean verify` (a normal `verify` reuses stale `target/classes` migration copies).
- Use `clean verify` after migration/seed edits; use targeted `./mvnw -B -Dtest=... test` during TDD.
- Never use `--auto`; never read credentials/secrets; do not touch Render in this plan; do not commit `.quality` artifacts.
- Feature flags `AI_ENABLED` and `AI_CHATBOT_ENABLED` gate every assistant endpoint (503 when off).
- No raw numeric brewing score may appear in tool output seen by the model or in customer-facing copy; tools return labels/ranks only.
- Tools never throw into the model loop; return explicit instruction strings instead. Never invent products, prices, policies, compatibility, orders, or discounts.
- Identity for orders/cart confirmation comes only from the JWT `UserPrincipal`, never from request body or client history.
- New message keys must exist in both `src/main/resources/messages.properties` and `messages_ar.properties` (parity test).

## Review Focus

1. **Tampered identity/history:** a client sends another user's order number/session/userId or fake history → tools use JWT + server Redis only, proposals reject cross-session/cross-user confirmation, no PII leaks.
2. **Concurrent double confirmation:** two confirm requests race one proposal → Redis atomic consume lets exactly one succeed, second gets not-confirmable; cart receives one add.
3. **Redis outage:** chat still streams text without history, but proposal creation/confirm/cancel fail closed with a safe localized error and no cart mutation.
4. **Model/provider failure before or after first token:** before token / empty reply → localized `error` + `done`; mid-stream → emitted text is kept and terminated with localized `error` + `done`; never a 500.
5. **Variant ambiguity and stock change:** multiple variants are clarified (not silently chosen); confirm revalidates variant active/product active/stock and fails clearly; guest confirm never writes server cart.

---

### Task 1: Schema, permissions, and seed data

**Files:**
- Modify: `src/main/resources/db/migration/V5__journal_tables.sql`, `V10__foreign_keys.sql`, `V11__reference_data.sql`
- Modify: `src/main/resources/db/seed/V100__seed_lookups.sql`, `V103__seed_catalog_content.sql`
- Modify: `src/main/java/com/nocteon/nocteon_api/common/enums/Permission.java`
- Modify: `src/main/java/com/nocteon/nocteon_api/common/service/TrashRules.java` (add `STORE_POLICIES("store_policies")` to `Table`)
- Test: `src/test/java/com/nocteon/nocteon_api/seed/AiAssistantSeedDataTest.java`

**Interfaces:**
- Produces enum permissions: `Permission.POLICY_READ("policy:read")`, `POLICY_CREATE("policy:create")`, `POLICY_UPDATE("policy:update")`, `POLICY_DELETE("policy:delete")`; ADMIN gets them via `Role.ADMIN` (`Permission.values()`) and V11 rows.
- Produces tables `store_policies` (`id`, unique `slug`, `is_published` default false, `version` default 1, `created_at`, `updated_at`, `deleted_at`) and `store_policy_translations` (`id`, `policy_id`, `language`, `title`, `content`, `created_at`, `updated_at`, unique `(policy_id, language)`), sequences/PKs/indexes, FK `ON DELETE CASCADE` in V10.
- Produces brewing methods `turkish`, `moka-pot`, `filter` with AR/EN translations and non-blank guide descriptions for all methods. Adds scores: for each of the four seeded coffees, links for Turkish/Moka/Filter; specifically `brazil-mogiana` Turkish = 98, Filter = 86, Moka Pot = 94 (other scores in `V103` remain).
- Produces seed policy drafts `returns`, `usage`, `shipping` with AR/EN translations and `is_published = false`, marked as draft placeholders (no invented business terms).

- [ ] **Step 1: Write failing seed/schema test** in `AiAssistantSeedDataTest` (`@SpringBootTest(webEnvironment = NONE)`, `JdbcTemplate`):
  - `newBrewingMethodsHaveBilingualNamesAndGuides`: slugs `turkish`, `moka-pot`, `filter` exist; each has `ar` + `en` rows with non-blank name and description.
  - `noBrewingMethodHasAnEmptyEnglishOrArabicGuide`: zero rows in `brewing_method_translations` where `description` is null/blank for languages `ar`,`en`.
  - `brazilMogianaRanksExcellentForTurkishWithSeededScore`: join `product_brewing_methods` + products + brewing_methods where slug=`brazil-mogiana`, method=`turkish`; score = 98; four seeded coffee products have links for `turkish`, `moka-pot`, `filter`.
  - `draftPoliciesAreSeededUnpublishedInBothLanguages`: slugs `returns`,`usage`,`shipping` exist with `is_published=false` and both translations non-blank.
  - `adminRoleHasPolicyPermissions`: four `role_permissions` rows for `ADMIN` (`policy:read/create/update/delete`).
- [ ] **Step 2: Rebuild local DB and verify failure:** stop local backends, drop/recreate `nocteon_db`, run `./mvnw -B -Dtest=AiAssistantSeedDataTest,FlywayMigrationLayoutTest test`; expected FAIL (tables/methods/permissions missing).
- [ ] **Step 3: Implement SQL + enum** in the files above. Use slug subqueries when inserting `brewing_method_translations` rather than hard-coded new IDs; use explicit `POLICY_*` permission inserts in V11; add TRASH table constant. Keep seed SQL free of `BEGIN/COMMIT`.
- [ ] **Step 4: Rebuild DB and run tests:** drop/recreate `nocteon_db` again; run the Step 2 command plus `AuthorizationConfigTest,SeedDataIntegrityTest`; expected PASS. Re-run `./mvnw -B clean verify` once at the end of this task (or rely on final task if edits ongoing; commit only green targeted tests).
- [ ] **Step 5: Commit** `feat(ai): add policy schema and brewing seed data`.

---

### Task 2: Store policy backend CRUD + dashboard API + audit

**Files:**
- Create: `src/main/java/com/nocteon/nocteon_api/storePolicy/entity/StorePolicy.java`, `StorePolicyTranslation.java`
- Create: `.../storePolicy/repository/StorePolicyRepository.java`, `StorePolicyTranslationRepository.java`
- Create: `.../storePolicy/dto/request/StorePolicyRequest.java`, `StorePolicyTranslationRequest.java`
- Create: `.../storePolicy/dto/response/StorePolicyResponse.java`, `StorePolicyTranslationResponse.java`
- Create: `.../common/exception/notFound/StorePolicyNotFoundException.java` (`error.storePolicy.notFound`, 404)
- Create: `.../common/exception/invalid/StorePolicyHtmlException.java` (`error.storePolicy.htmlNotAllowed`, 400)
- Create: `.../storePolicy/service/StorePolicyService.java`, `.../storePolicy/controller/StorePolicyController.java`
- Modify: `.../audit/enums/AuditAction.java` (add `STORE_POLICY_CREATE`, `STORE_POLICY_UPDATE`, `STORE_POLICY_DELETE`), `messages.properties`, `messages_ar.properties`
- Modify: `src/test/java/com/nocteon/nocteon_api/auth/DashboardSurfaceGateTest.java` (add `/api/dashboard/policies`)
- Test: `src/test/java/com/nocteon/nocteon_api/storePolicy/StorePolicyCrudIntegrationTest.java`

**Interfaces:**
- `StorePolicyService`: `PageResponse<StorePolicyResponse> getAll(LookupFilterRequest)`, `StorePolicyResponse getBySlug(String)`, `StorePolicyResponse create(StorePolicyRequest)`, `StorePolicyResponse update(String slug, StorePolicyRequest)`, `void delete(String slug)`, `PageResponse<StorePolicyResponse> getAllDeleted(LookupFilterRequest)`, `void restore(Long id)`, `void permanentDelete(Long id)`.
- Request DTO: `StorePolicyTranslationRequest implements TranslationRequest` (`language`, `title`, `content`; `getName()` returns `title`), `StorePolicyRequest` (`List<StorePolicyTranslationRequest> translations` with `@NotEmpty @Size(min=2)`, `Boolean published`).
- Response DTO fields: `id, slug, published, version, createdAt, updatedAt, deletedAt, translations[{language,title,content}]`.
- Controller `@RequestMapping("/api/dashboard/policies")`: `GET ""` (`policy:read`), `GET /deleted` (`policy:read`), `GET /{slug}` (`policy:read`), `POST ""` (`policy:create`, 201), `PUT /{slug}` (`policy:update`), `DELETE /{slug}` (`policy:delete`, 204), `PATCH /{id}/restore` (`policy:delete`), `DELETE /{id}/permanent` (`policy:delete`, 204). List endpoints take `LookupFilterRequest`; slug lookup returns `ApiResponse`.
- Validation: `helper.validateTranslations(...)` requires en+ar nonblank (map `getName()`→title); reject content containing HTML tags with `StorePolicyHtmlException`; slug generated from English title with `LookupServiceHelper.generateUniqueSlug(..., existsBySlugIncludingDeleted)` and name lock; update increments `version` on every update; create `version=1`, `published=Boolean.TRUE.equals(request.getPublished())`; soft delete/restore/permanent mirror `BrewingMethodService` trash conventions (`SoftDeleteRowFolder` for deleted listing); audit via `DomainAuditRecorder` with entity type `"StorePolicy"`, fields `slug`, `published`, `version`, titles.
- Message keys add: `error.storePolicy.notFound`, `error.storePolicy.htmlNotAllowed`, `validation.policy.translations.notEmpty`, `validation.policy.title.notBlank`, `validation.policy.title.size`, `validation.policy.content.notBlank`, `validation.policy.language.notBlank` (EN+AR).

- [ ] **Step 1: Write failing integration tests** in `StorePolicyCrudIntegrationTest` (`@SpringBootTest` + `@AutoConfigureMockMvc`, `TestJwtKeys`, create admin user fixture with `UserPrincipal.create(admin)`):
  - `adminCreatesPublishedBilingualPolicyWithSlugAndVersionOne`: `POST /api/dashboard/policies` → 201, `data.slug` generated, `data.published=true`, `data.version=1`, two translations; audit row `STORE_POLICY_CREATE` for admin email.
  - `updateIncrementsVersionAndRecordsAuditDiff`: `PUT /{slug}` changes EN title/content → 200, `version=2`, audit `STORE_POLICY_UPDATE` with old/new values.
  - `rejectsMissingArabicTranslationAndBlankContent`: requests → 400; missing ar returns translation error.
  - `rejectsHtmlContent`: content `"<script>alert(1)</script>"` → 400.
  - `customerAndModeratorCannotManagePolicies`: authorities only `dashboard:read`/customer perms → 403; a user with `dashboard:read` + `policy:read` can GET list; with `policy:create` can POST.
  - `softDeleteRestoreAndPermanentDeleteFollowTrashRules`: delete → 204, hidden from list, present in `/deleted`; restore → 200, visible again; delete then permanent → 204 and row deleted; permanent on live row → 409 (`error.delete.notInTrash` behavior).
  - `dashboardPolicyListWorksOutsideSession`: call service `getAll`/`getAllDeleted` with `webEnvironment=NONE` or add to `DashboardLookupListsIntegrationTest`; assert no exception.
- [ ] **Step 2: Run failing test:** `./mvnw -B -Dtest=StorePolicyCrudIntegrationTest,DashboardSurfaceGateTest test` → compile/assertion failure expected.
- [ ] **Step 3: Implement entities, repositories, DTOs, exceptions, service, controller, audit/messages changes**. Follow `BrewingMethodService`/`Controller` patterns for slug lock, trash native queries, `SoftDeleteRowFolder`, and audit snapshots. Ensure `StorePolicyRepository.findAllPublished()` returns published live rows (`@SQLRestriction` hides deleted; translations loaded inside transactional lookup).
- [ ] **Step 4: Run tests** (`StorePolicyCrudIntegrationTest,DashboardSurfaceGateTest,AuthorizationConfigTest,MessageBundleKeyParityTest`) → PASS.
- [ ] **Step 5: Commit** `feat(policy): add store policy CRUD and dashboard API`.

---

### Task 3: Brewing suitability, variant facts, and brewing-method tool

**Files:**
- Create: `src/main/java/com/nocteon/nocteon_api/ai/service/AiTurnContext.java` (`record AiTurnContext(String sessionId, String turnId, UserPrincipal principal, String language)` with `Long userId() { return principal == null ? null : principal.getUserId(); }`)
- Create: `.../ai/service/BrewingSuitability.java`, `BrewingMethodAliases.java`, `BrewingSuitabilityService.java`
- Modify: `.../product/repository/ProductBrewingMethodRepository.java`, `.../brewingMethod/repository/BrewingMethodRepository.java`
- Modify: `.../ai/service/CoffeeFactSheet.java`, `.../ai/service/AiChatFunctions.java`
- Modify: `.../ai/service/AiChatService.java` (create `AiTurnContext` when calling `functions.newTurn(context)`; update `SYSTEM_PROMPT` with new tool/rules)
- Test: `src/test/java/com/nocteon/nocteon_api/ai/service/BrewingSuitabilityTest.java`, `BrewingMethodAliasesTest.java`; update `AiChatFunctionsTest.java`, `AiChatServiceTest.java`

**Interfaces:**
- `BrewingSuitability` enum: `EXCELLENT` (score ≥ 90, label `"Excellent match — best for this method"`), `VERY_GOOD` (≥80, `"Very good match"`), `GOOD` (≥70, `"Good match"`), `LESS_SUITABLE` (<70, `"Less suitable"`); `static BrewingSuitability fromScore(int score)`, `String label()`, `boolean recommended()`.
- `BrewingMethodAliases.canonicalSlug(String input)`: normalize lower/trim; map Arabic/English aliases (تركي/قهوة تركي/cezve/turkish → `turkish`; موكا/موكا بوت/moka/moka pot → `moka-pot`; فلتر/قهوة مقطرة/مقطرة/filter/drip → `filter`; v60/hario v60 → `v60`; اسبريسو/إسبريسو/espresso → `espresso`; كيميكس/chemex → `chemex`; ايروبرس/إيروبرس/aeropress → `aeropress`; فرنش برس/french press → `french-press`; كولد برو/cold brew → `cold-brew`); fallback slugified input.
- `BrewingSuitabilityService`: `BrewingMatches matchesFor(String methodInput, Integer limit)` with `record BrewingMatches(List<String> slugs, String text)`; clamps limit 1..8 default 3; resolves method via `BrewingMethodRepository.findBySlugWithTranslations`; ranks via new `ProductBrewingMethodRepository.findRankedActiveByBrewingMethodSlug(String slug, Pageable)` (`JOIN FETCH pbm.product p WHERE pbm.brewingMethod.slug=:slug AND p.isActive=true ORDER BY pbm.score DESC, p.id ASC`); filters `recommended()` (≥70); returns lines `1. <slug> — <label>` (no score), empty slugs + no-match instruction if none; unknown method returns available method slugs instruction; blank method returns available methods instruction. Add `BrewingMethodRepository.findAllWithTranslations()`.
- `CoffeeFactSheet.describe`: append `Brewing suitability: <methodName> - <label>, ...` (linked methods sorted by score desc, no numbers) and `Variants:` lines for active variants with `variantId=<id> | <option labels via ProductOptionValueMapper.buildSummaries> | Price: <price> | Stock: <availableStock>`; omit empty sections; `Variants: none available` when no active variants.
- `AiChatFunctions`: `newTurn(AiTurnContext context)`; add tool `@Tool(name = "find_products_for_brewing_method", ...) public String findProductsForBrewingMethod(@ToolParam String method, @ToolParam Integer limit)`; on success adds returned slugs to `citedSlugs`; catches all exceptions → constant `BREWING_UNAVAILABLE` instructing model not to guess/list only stored methods; update `get_product_details` tool description for variants/suitability.
- Update `SYSTEM_PROMPT` with tool name `find_products_for_brewing_method` and rules: call for brew-method suitability, use labels only, never mention numeric scores, never claim compatibility without a tool result.

- [ ] **Step 1: Write failing unit tests**:
  - `BrewingSuitabilityTest`: boundary scores 100/90/89/80/79/70/69 map to expected enum/label/`recommended()`.
  - `BrewingMethodAliasesTest`: Arabic/English/alias inputs and fallback slug.
  - `AiChatFunctionsTest` (now build real `BrewingSuitabilityService` with mocked repos, `AiTurnContext` helper):
    - `brewingMethodSearchReturnsRankedSlugsAndLabelsWithoutRawScores`: pbm for `brazil-mogiana` score 98 + another score 80 → text contains `1. brazil-mogiana` and `Excellent match`, does not contain `98`/`80`; `citedSlugs` in rank order.
    - `brewingMethodSearchExcludesBelowThresholdAndReportsNoMatch`: only score 69 → no slugs, text says no good match.
    - `brewingMethodSearchListsAvailableMethodsForUnknownMethod`: unknown → available slugs, no slugs cited.
    - `brewingMethodSearchNeverThrowsWhenRepositoryFails`: exception → `BREWING_UNAVAILABLE`.
    - `productDetailsIncludeActiveVariantsWithVariantIdsAndStock`: variant id/options/price/stock present; inactive variant excluded.
    - `productDetailsIncludeSuitabilityLabelsWithoutRawScores`: labels present, raw score absent.
  - Update existing constructor/`newTurn(context)` calls in `AiChatFunctionsTest`/`AiChatServiceTest`.
- [ ] **Step 2: Run failing tests:** `./mvnw -B -Dtest=BrewingSuitabilityTest,BrewingMethodAliasesTest,AiChatFunctionsTest test` → compile failures expected.
- [ ] **Step 3: Implement classes and changes**; in `CoffeeFactSheet` keep read inside existing `TransactionOperations` so lazy variants/options/translations load. In `AiChatFunctions`, clamp `limit` through service and never throw.
- [ ] **Step 4: Run tests** (`BrewingSuitabilityTest,BrewingMethodAliasesTest,AiChatFunctionsTest,AiChatServiceTest`) → PASS; update any prompt/tool-name contract assertions.
- [ ] **Step 5: Commit** `feat(ai): add brewing suitability and variant facts`.

---

### Task 4: Store policy lookup tool

**Files:**
- Create: `src/main/java/com/nocteon/nocteon_api/ai/service/StorePolicyLookupService.java`
- Modify: `.../ai/service/AiChatFunctions.java` (add dependency + `@Tool(name = "get_store_policy", ...) public String getStorePolicy(@ToolParam String topic)`), `AiChatService.SYSTEM_PROMPT`
- Test: `src/test/java/com/nocteon/nocteon_api/ai/service/StorePolicyLookupServiceTest.java`; update `AiChatFunctionsTest.java`

**Interfaces:**
- `StorePolicyLookupService.policyFor(String topic, String language)`: transactional read of `StorePolicyRepository.findAllPublished()`; matches normalized topic (case/whitespace, Arabic-normalized) against slug, all translation titles, and aliases (`returns`: استرجاع/إرجاع/استرداد/return/refund; `usage`: استخدام/شروط/terms; `shipping`: شحن/توصيل/delivery/shipping); returns `"Store policy: <title>\n<content>"` in requested `ar`/`en` (fallback other translation for other languages); blank/no match lists published slugs/titles with instruction; no published policies returns instruction that no approved policy exists. Never returns unpublished policies.
- `AiChatFunctions.getStorePolicy`: delegates with `context.language()`, catches all exceptions → constant `POLICY_UNAVAILABLE` (`"Store policies are unavailable right now. Tell the visitor to try later and do not answer from memory."`).
- Prompt adds `get_store_policy` and rule: policy answers only from tool; never invent terms.

- [ ] **Step 1: Write failing tests**:
  - `StorePolicyLookupServiceTest`: mock repository with published `returns` + unpublished `internal` (real translation entities); find by slug, English title, Arabic alias in ar/en; assert unpublished content never appears; unknown/blank lists published topics; empty repository returns no-approved instruction; only published translations ar/en selected; repo exception surfaced to tool as `POLICY_UNAVAILABLE`.
  - `AiChatFunctionsTest`: `storePolicyToolUsesTurnLanguage` (verify service called with `"ar"`/`"en"`) and `storePolicyToolNeverThrows` → `POLICY_UNAVAILABLE`.
- [ ] **Step 2: Run failing test:** `./mvnw -B -Dtest=StorePolicyLookupServiceTest,AiChatFunctionsTest test` → FAIL.
- [ ] **Step 3: Implement service + tool + prompt update**; service method `@Transactional(readOnly = true)`; ensure `StorePolicy` translation access does not hit lazy-init outside transaction.
- [ ] **Step 4: Run tests** same command + `AiChatServiceTest` prompt test → PASS.
- [ ] **Step 5: Commit** `feat(ai): add store policy lookup tool`.

---

### Task 5: Owner-scoped order tools

**Files:**
- Modify: `src/main/java/com/nocteon/nocteon_api/order/repository/OrderRepository.java` (add `Optional<Order> findByOrderNumberAndUserId(String orderNumber, Long userId)`)
- Create: `src/main/java/com/nocteon/nocteon_api/order/service/CustomerOrderLookup.java`
- Modify: `.../ai/service/AiChatFunctions.java` (add `get_my_orders`, `get_order_status` tools), `AiChatService.SYSTEM_PROMPT`
- Test: `src/test/java/com/nocteon/nocteon_api/order/CustomerOrderLookupIntegrationTest.java` (or unit + integration); update `AiChatFunctionsTest.java`

**Interfaces:**
- `CustomerOrderLookup` (`@Service`, transactional read methods):
  - `String recentOrders(Long userId, Integer limit, String language)` — limit clamped 1..5 default 3; uses `OrderRepository.findByUserId(userId, PageRequest.of(0, limit, Sort.by(DESC,"createdAt","id")))`; format each: order number, status, payment status, placed date, item names/qty; no address/email/phone; empty → `"No orders found for this customer."`.
  - `String orderStatus(Long userId, String orderNumber, String language)` — uses `findByOrderNumberAndUserId`; blank order number instruction; not found/missing/other user's → `"No order with that number was found for this customer."` (no existence disclosure); includes status, payment status, placed date, item names/qty, shipment carrier/tracking number/tracking URL/shipped/estimated/delivered dates when present; no PII.
- Constants on lookup: `LOGIN_REQUIRED` (`"The visitor is not logged in, so you cannot see any orders. Ask them to log in first. Never invent order details."`), `ORDER_UNAVAILABLE` (`"Order information is unavailable right now. Tell the visitor to try again later and do not invent order details."`).
- `AiChatFunctions`:
  - `@Tool(name = "get_my_orders", ...) public String getMyOrders(@ToolParam Integer limit)` — guest (`context.principal() == null`) returns `LOGIN_REQUIRED`, never calls lookup; else delegates with `context.userId()` + language; catches all → `ORDER_UNAVAILABLE`.
  - `@Tool(name = "get_order_status", ...) public String getOrderStatus(@ToolParam String orderNumber)` — same guest/catch rules.
- Prompt adds tool names + rule: only authenticated owner's orders, guests told to log in, never invent order data.

- [ ] **Step 1: Write failing tests**:
  - `CustomerOrderLookupTest` (unit with mocked `OrderRepository`, real lookup): owner orders formatted with status/shipment/items; response excludes email/phone/street/fullName; other user's order number (repo empty) returns not-found; blank order number instruction; limit clamped; no orders message; repository exception via `AiChatFunctions` returns `ORDER_UNAVAILABLE`.
  - `AiChatFunctionsTest`: `guestOrderToolsReturnLoginInstructionWithoutCallingRepository` for both tools; `authenticatedOrderToolsUseJwtUserIdAndLanguage`; never throw.
  - `CustomerOrderLookupIntegrationTest` (`@SpringBootTest(webEnvironment=NONE)`): create two users + orders via repositories/JdbcTemplate/Order factory (mirror `CodSettlementIntegrationTest` saveOrder helper) and assert lookup for owner finds own order, other user's order is not found; cleanup fixtures. (If using repositories to create full order is heavy, reuse JDBC seed-like insert helper pattern.)
- [ ] **Step 2: Run failing tests:** `./mvnw -B -Dtest=CustomerOrderLookupTest,AiChatFunctionsTest test` → FAIL.
- [ ] **Step 3: Implement lookup + repository method + tools + prompt**. Use product translation language with English fallback; never include address/customer fields. `OrderRepository.findByUserId` is existing and uses `Pageable`.
- [ ] **Step 4: Run tests** + integration test → PASS.
- [ ] **Step 5: Commit** `feat(ai): add owner-scoped order tools`.

---

### Task 6: Cart proposal store and confirmation service

**Files:**
- Create under `src/main/java/com/nocteon/nocteon_api/cart/proposal/`:
  - `PendingCartProposal.java` (record: `proposalId, sessionId, userId, turnId, variantId, quantity, productSlug, productName, variantLabel, unitPrice, totalPrice, expiresAt`)
  - `CartProposalStore.java`, `CartProposalService.java`
  - `CartProposalResponse.java`, `CartConfirmationResponse.java`, `CartActionResponse.java`, `CartConfirmationChannel.java` (`SERVER_CART`, `GUEST_LOCAL`)
  - `CartProposalNotFoundException.java` (`error.cartProposal.notFound`, 404; opaque for missing/expired/consumed/wrong session/user/same-turn), `CartProposalUnavailableException.java` (`error.cartProposal.unavailable`, 503)
- Modify: `messages.properties`, `messages_ar.properties` (two cart keys)
- Test: `src/test/java/com/nocteon/nocteon_api/cart/proposal/CartProposalStoreTest.java`, `CartProposalServiceTest.java`

**Interfaces:**
- `CartProposalStore` (`StringRedisTemplate`, `tools.jackson.databind.ObjectMapper`; key prefix `ai:cart:proposal:`; `public static final Duration TTL = Duration.ofMinutes(10)`):
  - `void save(PendingCartProposal proposal)` — set JSON with TTL; Redis failure → `CartProposalUnavailableException`.
  - `Optional<PendingCartProposal> consume(String proposalId)` — atomic `opsForValue().getAndDelete(key)`; Redis failure → unavailable; absent/malformed → empty.
  - `Optional<PendingCartProposal> find(String proposalId)` — get+parse; failure → unavailable; malformed → empty.
  - `void delete(String proposalId)` — failure → unavailable.
- `CartProposalService` (`@Service`, transactional method reads):
  - `CartProposalResponse propose(Long variantId, Integer quantity, AiTurnContext context)` — validates context.sessionId nonblank, variantId nonnull, quantity 1..available; rejects missing/inactive variant (existing `ProductVariantNotFoundException`), inactive product (same), insufficient stock (`InsufficientStockException` existing); builds product name (language translation fallback slug), variant label from `ProductOptionValueMapper.buildSummaries(variant, language)` joined `optionName: value` or `"Standard"`, unit price/total snapshot; `proposalId=UUID`, expiresAt `now + CartProposalStore.TTL`; saves; returns `CartProposalResponse`. No cart mutation.
  - `CartConfirmationResponse confirm(String proposalId, String sessionId, UserPrincipal principal, String currentTurnId)` — `currentTurnId` is null for UI endpoint, tool passes its turn id; consume atomically; reject missing/expired (`expiresAt` not after now)/session mismatch/user mismatch (`Objects.equals(p.userId(), principalId)`; guest=null must match null)/`currentTurnId.equals(p.turnId())` with `CartProposalNotFoundException`; re-load variant and revalidate active+product active+stock; if principal != null call `CartService.addItem(new CartItemRequest(variantId, qty), principal)` → `SERVER_CART` with `cartItemCount=cart.getItemCount()`, `cartTotal=cart.getTotal()`; if guest → `GUEST_LOCAL` with action and null cart summary; no `CartService` call for guest.
  - `void cancel(String proposalId, String sessionId, UserPrincipal principal)` — find, verify session+user, delete; missing/mismatch → notfound; store failure → unavailable.
- Response shapes match spec SSE payloads: `CartProposalResponse(proposalId, productSlug, productName, variantId, variantLabel, quantity, unitPrice, totalPrice, expiresAt)`; `CartConfirmationResponse(proposalId, status="CONFIRMED", channel, action, cartItemCount, cartTotal)`; `CartActionResponse(variantId, quantity, productSlug, productName, variantLabel, unitPrice)`.

- [ ] **Step 1: Write failing tests**:
  - `CartProposalStoreTest` (mock `StringRedisTemplate` + `ValueOperations` like `AiChatSessionStoreTest`): save writes JSON with TTL; consume uses `getAndDelete` and parses; missing/malformed returns empty; Redis failures throw `CartProposalUnavailableException`; find/delete behavior.
  - `CartProposalServiceTest` (mock repositories/store/`CartService`, real entities; construct variant with option/translations): proposal snapshot/binding/TTL; inactive variant/product & insufficient stock rejected; guest confirm returns `GUEST_LOCAL`, never calls `CartService`, action fields correct; auth confirm calls `CartService.addItem` once and returns `SERVER_CART` summary; wrong session/user rejected and store already consumed (assert single attempt); same-turn tool confirm rejected; expired stored proposal rejected; revalidation rejects if variant became inactive/insufficient stock; cancel deletes/mismatch rejected.
- [ ] **Step 2: Run failing test:** `./mvnw -B -Dtest=CartProposalStoreTest,CartProposalServiceTest test` → FAIL.
- [ ] **Step 3: Implement store/service/DTOs/exceptions/messages**. For variant/product reads use transactional service; `CartService.addItem` existing signature; existing `InsufficientStockException`/`ProductVariantNotFoundException` have global handlers.
- [ ] **Step 4: Run tests** + `MessageBundleKeyParityTest` → PASS.
- [ ] **Step 5: Commit** `feat(cart): add AI cart proposal storage and confirmation service`.

---

### Task 7: AI cart tools and confirm/cancel endpoints

**Files:**
- Modify: `src/main/java/com/nocteon/nocteon_api/ai/service/AiChatFunctions.java` (add `CartProposalService` dependency, `proposals()`, `confirmations()`, tools `propose_add_to_cart`, `confirm_cart_proposal`)
- Create: `.../ai/dto/request/CartProposalDecisionRequest.java` (`@NotBlank sessionId`, `@NotBlank proposalId`)
- Modify: `.../ai/controller/AiChatController.java` (add `/cart/confirm`, `/cart/cancel`), `AiChatService.SYSTEM_PROMPT`, messages bundles validation keys
- Test: `src/test/java/com/nocteon/nocteon_api/ai/controller/AiCartConfirmationIntegrationTest.java`; update `AiChatFunctionsTest.java`, `AiChatControllerTest.java`

**Interfaces:**
- `AiChatFunctions` per-turn state: `List<CartProposalResponse> proposals()`, `List<CartConfirmationResponse> confirmations()` returning immutable copies.
- `@Tool(name = "propose_add_to_cart", ...) public String proposeAddToCart(@ToolParam Long variantId, @ToolParam Integer quantity)`: null/≤0 → instruction; calls `cartProposalService.propose(variantId, quantity, context)`, records response in `proposals`, returns instruction that a proposal exists and the model must ask for explicit confirmation and must not say added. Catch `ProductVariantNotFoundException` → unavailable-variant instruction; `InsufficientStockException` → stock instruction; `CartProposalUnavailableException`/any exception → cart-unavailable instruction; never throws.
- `@Tool(name = "confirm_cart_proposal", ...) public String confirmCartProposal(@ToolParam String proposalId)`: blank → instruction; calls `cartProposalService.confirm(proposalId, context.sessionId(), context.principal(), context.turnId())`, records confirmation, returns success instruction distinguishing server cart vs guest local; `CartProposalNotFoundException` → not-confirmable instruction; unavailable/other → unavailable instruction; never throws.
- Controller endpoints on `/api/ai/chat`: `POST /cart/confirm` (`@Valid @RequestBody CartProposalDecisionRequest`, `@AuthenticationPrincipal UserPrincipal principal`) and `POST /cart/cancel`; both call `requireChatbotEnabled()` first; confirm returns `ApiResponse<CartConfirmationResponse>`, cancel `ApiResponse<Void>`.
- Prompt adds both tool names + rule: never add/claim added before explicit confirmation; ask about variant if unclear; guest confirmation gives local action for storefront.
- Message keys: `validation.chat.cart.sessionId.notBlank`, `validation.chat.cart.proposalId.notBlank` (EN+AR).

- [ ] **Step 1: Write failing tests**:
  - `AiChatFunctionsTest`: `proposeRecordsProposalAndDoesNotClaimAdded`; `proposeReturnsInstructionOnStockVariantAndRedisErrors` (never throws); `confirmRecordsConfirmationForServerAndGuest`; `confirmRejectsSameTurnAndExpiredViaInstruction`; `confirmNeverThrows`.
  - `AiChatControllerTest`: flags off for `/cart/confirm` and `/cart/cancel` throws `AiUnavailableException` and never touches service; flags on delegates; validation annotations tested via integration or DTO validation.
  - `AiCartConfirmationIntegrationTest` (`@SpringBootTest` + `@AutoConfigureMockMvc`, Redis local 6379, seeded variant/user fixtures; create proposals via `CartProposalService` with `AiTurnContext`; cleanup cart/items/users/Redis keys):
    - `guestConfirmReturnsGuestLocalActionOnceAndWritesNoCart`: create guest proposal; POST confirm with sessionId → 200 `channel=GUEST_LOCAL`, action variantId; second confirm → 404; no server cart rows for guest.
    - `authenticatedConfirmAddsToServerCartAndReturnsSummary`: create proposal with customer principal; POST with `.with(user(UserPrincipal.create(customer)))` → 200 `SERVER_CART`, DB cart item quantity present; cart total/itemCount present.
    - `confirmRejectsWrongSessionOrAnotherUserWithoutMutatingCart`: wrong session / other customer → 404; original cart unchanged.
    - `cancelDeletesProposalAndSubsequentConfirmFails`: POST cancel → 200; confirm → 404.
    - `concurrentConfirmAddsItemOnlyOnce`: two threads POST same proposal for same customer; one 200, one 404; cart quantity exactly one.
    - `expiredProposalCannotBeConfirmed`: save proposal with past `expiresAt` directly in store; confirm → 404.
- [ ] **Step 2: Run failing tests:** `./mvnw -B -Dtest=AiChatFunctionsTest,AiChatControllerTest,AiCartConfirmationIntegrationTest test` → FAIL.
- [ ] **Step 3: Implement tools/endpoints/prompt/messages**. Ensure controller flag check precedes service call and guest principal is null-safe. Redis keys are single-use; cleanup fixture Redis keys with `StringRedisTemplate`.
- [ ] **Step 4: Run tests** + `MessageBundleKeyParityTest` → PASS.
- [ ] **Step 5: Commit** `feat(ai): add cart proposal tools and confirmation endpoints`.

---

### Task 8: Streaming SSE service, controller, rate limit

**Files:**
- Create: `src/main/java/com/nocteon/nocteon_api/ai/dto/event/AiChatStreamEvent.java` (sealed interface + records `TextDelta(String delta)`, `Products(List<ProductCardResponse> products)`, `CartProposal(CartProposalResponse proposal)`, `CartConfirmed(CartConfirmationResponse confirmation)`, `StreamError(String code, String message)`, `Done(String sessionId, String finishReason)`)
- Create: `.../ai/service/AiChatStream.java` (`record AiChatStream(String sessionId, Flux<AiChatStreamEvent> events)`)
- Modify: `.../ai/dto/request/ChatRequest.java` (`@Size(max = 2000)` message), delete `.../ai/dto/response/ChatResponse.java` (unused)
- Modify: `.../ai/service/AiChatService.java` (replace sync `chat` with stream; package-private `List<AiChatStreamEvent> tailEvents(AiChatFunctions turn, String sessionId, Locale locale)` for test seam is allowed)
- Modify: `.../ai/controller/AiChatController.java` (replace `POST /api/ai/chat` JSON with `POST /api/ai/chat/stream` returning `SseEmitter`; inject `RateLimiterService` + `ClientIpResolver`; keep history/clear + cart endpoints)
- Modify: `.../common/ratelimit/RateLimiterService.java` (add `tryConsumeChat(String identifier)`: capacity 30, refill 30 per 5 minutes)
- Modify: `messages.properties`, `messages_ar.properties` (`validation.chat.message.size`)
- Test: rewrite `src/test/java/com/nocteon/nocteon_api/ai/service/AiChatServiceTest.java`, update `AiChatControllerTest.java`, create `src/test/java/com/nocteon/nocteon_api/ai/controller/AiChatStreamIntegrationTest.java`

**Interfaces:**
- `AiChatService.stream(String message, String sessionId, String locale, UserPrincipal principal) -> AiChatStream`:
  - Throws `AiUnavailableException` synchronously when flags off. Generates sessionId if blank. Blank message (direct call) returns single `Done(sessionId, "empty")` without model/store.
  - Builds `AiTurnContext(sessionId, UUID turnId, principal, resolvedLocale.getLanguage())`; `turn = functions.newTurn(context)`; `ChatClient` with `SYSTEM_PROMPT` + `defaultTools(turn)`; loads Redis history excluding SYSTEM.
  - Streams `ChatClient...stream().content()` → `TextDelta` for nonblank chunks; accumulates reply. After normal completion emits tail in order: `Products` (if cards nonempty), each `CartProposal`, each `CartConfirmed`, `Done(sessionId,"stop")`; appends completed turn to `AiChatSessionStore` (store failure tolerated).
  - Empty/whitespace completion or model error before first token → `StreamError("AI_UNAVAILABLE", localized ai.chat.unavailable)` then `Done(sessionId,"error")`; mid-stream error keeps emitted deltas then `StreamError` + `Done("error")`; failed/error turns are not stored. Never emits a 500 after stream starts.
  - Tool loop remains compatible with Spring AI `ChatClient.stream()` tool calling; `tailEvents` reads turn state (`cardsFor`, `proposals`, `confirmations`).
- Controller `POST /api/ai/chat/stream` returns `SseEmitter` (timeout 120s):
  - `requireChatbotEnabled()`; chat-specific rate limit using `"user:"+userId` or `"ip:"+clientIpResolver.resolve(request)`; deny → `RateLimitExceededException`.
  - Maps events to SSE names: `text.delta`, `products`, `cart.proposal`, `cart.confirmed`, `error`, `done`; JSON payload; dispose upstream subscription on emitter completion/timeout/error.
  - All other endpoints (`/historical GET`, `DELETE`, cart confirm/cancel) keep 503 flag gate.
- `ChatRequest` stays a bean; remove `ChatResponse` and old JSON mapping.

- [ ] **Step 1: Write failing tests**:
  - `AiChatServiceTest` rewritten:
    - flags off → `AiUnavailableException` and no model call.
    - `streamsTextDeltasThenDoneAndStoresTurn`: mock `chatModel.stream(any(Prompt.class))` (with `getOptions()` stub as existing) returns `Flux.just(response("Hel"), response("lo"))` → collected events `[TextDelta("Hel"), TextDelta("lo"), Done("s1","stop")]`; `sessionStore.append("s1", msg, "Hello")` called.
    - `generatesSessionIdWhenMissingOrBlank`; `blankMessageEmitsDoneEmptyWithoutModel`.
    - `historyFromStoreIsSentAndSystemMessagesDropped`; `historyStoreFailureStillStreams`.
    - `modelErrorBeforeFirstTokenEmitsLocalizedErrorThenDoneError` and `streamFailureAfterTextKeepsPartialTextThenErrorThenDoneError`; no session append on error/empty.
    - `emptyCompletionEmitsErrorThenDoneError`.
    - `tailEventsIncludeProductsProposalsConfirmationsBeforeDone`: build real `AiChatFunctions` with mocked services, invoke tools to cite slug/record proposal/confirmation, call package-private `tailEvents(turn, "s1", EN)` → assert event order Products → CartProposal → CartConfirmed → Done and codes.
    - `streamingToolCallCollectsCitedProduct`: script `chatModel.stream` first with tool-call response for `search_products` then text response; assert final text + `Products` event for returned slug (if Spring AI mock loop requires `Flux` chunk shape, adapt only the mock shape, not the production contract).
  - `AiChatControllerTest`: flags off for stream/history/clear/confirm/cancel (never touches collaborators); rate limit false → `RateLimitExceededException` and service never called; rate limit identifier uses `user:<id>` vs `ip:<ip>`.
  - `AiChatStreamIntegrationTest` (`@SpringBootTest` + `@AutoConfigureMockMvc` + `@MockitoBean ChatModel`; stub `stream` and `getOptions` like unit):
    - `postStreamReturnsSseTextDeltasAndDone`: `POST /api/ai/chat/stream` with JSON `{"message":"hi","sessionId":"s1","locale":"en"}` → async started; asyncDispatch; content type contains `text/event-stream`; body contains `event:text.delta`, both deltas, `event:done`, `"sessionId":"s1"` in order.
    - `blankOrTooLongMessageIsRejectedWith400`: blank message → 400; 2001-char message → 400.
    - `flagsOffReturn503ForStream`: `@TestPropertySource`/dynamic property `nocteon.ai.chatbot-enabled=false` separate test class or override in method? Use separate `AiChatStreamDisabledIntegrationTest` with property `nocteon.ai.chatbot-enabled=false`; POST stream → 503 JSON.
- [ ] **Step 2: Run failing tests:** `./mvnw -B -Dtest=AiChatServiceTest,AiChatControllerTest,AiChatStreamIntegrationTest test` → FAIL.
- [ ] **Step 3: Implement event types, stream service, SSE controller, rate bucket, DTO limit, messages**. Use `SseEmitter.event().name(...).data(payload, MediaType.APPLICATION_JSON)`. Keep error handling inside Reactor pipeline so headers/events already started never turn into a 500. Update controller docs.
- [ ] **Step 4: Run tests** + `RateLimitFilter`/security tests affected by `/api/ai/chat/**` → PASS.
- [ ] **Step 5: Commit** `feat(ai): stream shopping assistant over SSE`.

---

### Task 9: Prompt contract, docs, full regression and evidence

**Files:**
- Modify: `src/main/java/com/nocteon/nocteon_api/ai/service/AiChatService.java` (final prompt polish)
- Create/Modify: `src/test/java/com/nocteon/nocteon_api/ai/service/AiChatPromptContractTest.java`
- Modify: `docs/PRODUCTION-READINESS.md` (AI assistant endpoint, policy dashboard, seed/reindex notes, open item: approved policy texts & provider streaming/tool-calling verification)

**Interfaces:**
- Prompt contract tests pin: all registered tool names appear; rules present for facts-only-from-tools, no raw numeric scores, no invented products/policies/compatibility/orders, owner-only orders + login for guests, explicit cart confirmation + variant clarification, published-policy-only answers, coffee/brewing/store-service scope, Arabic/English language rule.
- Replace old prompt assertions that said the assistant cannot see accounts (`thePromptRefusesAccountData` etc.) with the new owner-only/guest-login rules; keep tool-name contract test scanning `@Tool` annotations.

- [ ] **Step 1: Write failing contract tests** in `AiChatPromptContractTest` (assert key phrases/policy statements in `AiChatService.SYSTEM_PROMPT` and registered tool names from `AiChatFunctions`), run `./mvnw -B -Dtest=AiChatPromptContractTest,AiChatServiceTest test` → FAIL until prompt final.
- [ ] **Step 2: Finalize `SYSTEM_PROMPT`** with sections: search-first, catalog-only; brewing labels/no numbers; policies published-only; orders owner-only/login; cart confirm-before-add/ask-variant; scope; language; concise replies. Ensure no old "no access to customer accounts" text remains.
- [ ] **Step 3: Update docs** `docs/PRODUCTION-READINESS.md` with backend AI assistant status/endpoints/policy dashboard API/seed/reindex note and explicit pending items (storefront BFF+widget, dashboard policy UI, approved policy texts, live provider stream+tool check, reindex after seed).
- [ ] **Step 4: Full backend verification**:
  - Ensure local `nocteon_db` has migrated+seeded cleanly and Redis is available.
  - Run `./mvnw -B clean verify` → expected all tests pass, 0 failures/errors.
  - Record evidence manifest for the backend-scoped criteria (spec AC-2..AC-10 plus the backend SSE/confirmation contract portion of AC-1; the full AC-1 browser/BFF proof belongs to the storefront plan) in `.quality/runs/20261220-ai-shopping-assistant-backend/evidence-manifest.json` via `/home/abdelrhman/.config/opencode/skills/software-factory/bin/evidence-gate.cjs` and validate exit 0; do not hand-edit `exitCode`. Do not mark the full feature complete until Plans 2/3 and the full-spec evidence gate are done.
  - Run adversarial review/evidence gate per software-factory (MEDIUM/HIGH risk); report backend merge-ready status separately from launch-ready.
- [ ] **Step 5: Commit** `docs(ai): document and verify shopping assistant backend`.
