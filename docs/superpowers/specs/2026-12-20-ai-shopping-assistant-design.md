# AI Shopping Assistant — Design

- **Date:** 2026-12-20
- **Status:** Approved in brainstorming; pending written-spec review before the implementation plan
- **Scope:** Backend AI assistant, store-policy storage and dashboard CRUD, stream contract, and the Next.js BFF integration boundary
- **Repository:** `nocteon-backend` (primary), with integration contract for `nocteon-storefront` (Vercel AI SDK) and `nocteon-dashboard` (policy CRUD)

## 1. Context

The backend already has an AI module with feature flags (`AI_ENABLED`, `AI_SEARCH_ENABLED`, `AI_CHATBOT_ENABLED`), semantic product search, a public `POST /api/ai/chat` endpoint returning JSON, a Redis-backed conversation store (30-minute TTL, 12 replayed messages), and three tools:

- `search_products`
- `get_product_details`
- `get_brewing_guide`

The current assistant is intentionally limited: it cannot read orders, carts, or store policies, and it has no concept of brewing-method suitability in its fact sheet. The storefront does not yet have a chat widget and does not install the Vercel AI SDK. Footer policy links currently point to placeholder pages. Policies have no source of truth in the backend.

The catalog already contains the data needed for brewing-method suitability without a schema change:

- `brewing_methods` and `brewing_method_translations`
- `product_brewing_methods(product_id, brewing_method_id, score)` with a 0–100 score
- `ProductBrewingMethod` scores are already included in the product embedding text (`<method>:<score>`)
- `ProductType` is `COFFEE` / `EQUIPMENT`
- `ProductVariant` carries option values (weight/grind), price, active flag, stock, and `variantId`

The local database follows the pre-production migration rule: only `V1..V25` plus seeds `V100..V117`. Any schema or seed change must modify the original migration/seed files, followed by a fresh database reseed and `./mvnw -B clean verify`.

## 2. Goals and non-goals

### Goals

1. Provide one coffee-shopping assistant available to both guests and authenticated customers.
2. Stream responses end-to-end using the Vercel AI SDK UI Message Stream protocol on the storefront, with Next.js acting as a thin BFF and Spring owning model, tools, prompts, and business truth.
3. Let the assistant understand context and colloquial Arabic/English product requests using semantic search, while only recommending products that exist in the catalog.
4. Let the assistant answer store policies (usage, returns, shipping, etc.) from a published, dashboard-managed source of truth only.
5. Let the assistant answer order-status questions for the authenticated owner only.
6. Let the assistant propose adding a product/variant to the cart and execute the add only after an explicit confirmation, for both authenticated users (server cart) and guests (local cart action).
7. Explain brewing-method suitability using the existing numeric scores as internal ranking data, exposed to customers only as clear qualitative labels, never as bare numbers.
8. Enforce strict factual, scope, privacy, confirmation, and failure-handling guardrails in code and tool design, not just in the prompt.

### Non-goals

- Guest checkout (deferred elsewhere).
- Guest order lookup by order number + email/phone (orders remain authenticated-owner-only).
- Mutable order operations (cancel/refund/address changes) through the assistant.
- Saved cards, payments, returns/refund workflows, and 3DS through the assistant.
- Durable/cross-device chat transcript storage in PostgreSQL.
- A machine-model/brand compatibility schema; compatibility is expressed only through brewing methods and their scores.
- Rich HTML policy authoring (plain text/Markdown only).
- Reworking the storefront's full cart/checkout UI beyond the assistant integration contract.

## 3. Decisions

| Area | Decision |
|---|---|
| Streaming protocol ownership | **Next.js BFF adapter** owns the Vercel AI SDK UI Message Stream protocol. Spring emits its own stable SSE event contract. |
| Conversation memory | Spring/Redis remains the source of model context (`sessionId`, 30-minute TTL). Frontend keeps UI messages for rendering and can restore via history endpoint. Postgres transcript persistence is deferred. |
| Context sent per turn | Next BFF sends `sessionId` + latest user message + locale (+ `Authorization` when present) to Spring. Client-supplied history is never trusted as model context or authorization. |
| Policy source | Database-backed policies with bilingual translations, published flag, version, audit, and dashboard CRUD (ADMIN). Assistant reads published policies only. |
| Brewing suitability | Use existing `brewing_methods` + `product_brewing_methods.score`; no new compatibility schema. Add missing methods (including Turkish, Moka Pot, Filter) and scores through seed/dashboard. |
| Score presentation | Numeric score is internal/admin-only. Tools return qualitative labels and rank only; the model never receives the raw score. |
| Order tracking | Authenticated owner only, identity from JWT. Guests are told to log in. |
| Cart mutation | The model can only create a pending proposal (`propose_add_to_cart`). Actual add requires explicit confirmation via UI button (confirm endpoint) or a later-turn textual confirmation. |
| Guest cart | Confirmation returns a `guest_local` action; the storefront writes it to localStorage. Existing `POST /api/cart/merge` handles merge after login. |
| Confirmation UX | Both a confirmation card/button in the chat stream and typed confirmation ("أيوه"/"yes") are supported, backed by the same pending proposal. |
| Feature off / failures | Feature flags disable all assistant endpoints (503). Tool failures never throw to the model. Pending-proposal operations fail closed if Redis is unavailable. |

## 4. Architecture and request flow

```
Storefront (Vercel AI SDK useChat)
        │  UI Message Stream (SSE)
        ▼
Next.js BFF  /api/chat  +  /api/chat/cart/{confirm,cancel}
        │  Spring SSE contract + forwarded Authorization header
        ▼
Spring Boot  /api/ai/chat/stream + /api/ai/chat/cart/{confirm,cancel}
        │
        ├─ ChatModel (Groq or local Ollama) + tools + system prompt
        ├─ Redis (chat history + pending cart proposals)
        └─ PostgreSQL (products, brewing methods/scores, policies, carts, orders)
```

### 4.1 Spring endpoints

- `POST /api/ai/chat/stream` — replaces the existing JSON `POST /api/ai/chat` as the storefront chat surface.
- `POST /api/ai/chat/cart/confirm` — explicit UI confirmation for a pending proposal.
- `POST /api/ai/chat/cart/cancel` — cancels a pending proposal (UI cancel).
- Existing `GET /api/ai/chat/history` and `DELETE /api/ai/chat/session` remain; they may be proxied by the Next BFF so the browser stays same-origin.
- All assistant endpoints respect `AI_ENABLED` and `AI_CHATBOT_ENABLED`.

#### Stream request

```json
{
  "message": "عايز حاجة فيها شكليطة",
  "sessionId": "optional-previous-session-id",
  "locale": "ar"
}
```

Headers: optional `Authorization: Bearer <jwt>` forwarded by the BFF. Identity is derived only from the JWT, never from request body fields.

#### Spring SSE events

All data payloads are JSON. The stream is produced with Spring MVC streaming (e.g. `SseEmitter`/`StreamingResponseBody`) bridged from the Spring AI streaming client; no WebFlux migration is required.

| Event | Payload | Meaning |
|---|---|---|
| `text.delta` | `{ "delta": "..." }` | Incremental model text. |
| `products` | `{ "products": [ProductCardResponse...] }` | Product rail for slugs actually returned by catalog tools; may be emitted when available/updated and at completion. |
| `cart.proposal` | `{ "proposalId", "productSlug", "productName", "variantId", "variantLabel", "quantity", "unitPrice", "totalPrice", "expiresAt" }` | Pending cart proposal to render as a confirmation card. No cart mutation has occurred. |
| `cart.confirmed` | `{ "proposalId", "status", "channel", "action": { "variantId", "quantity", "productSlug", "productName", "variantLabel", "unitPrice" } }` | Emitted when textual confirmation succeeds inside a turn. `channel` is `SERVER_CART` for authenticated users or `GUEST_LOCAL` for guests. |
| `error` | `{ "code": "...", "message": "localized message" }` | A localized failure that occurred after the stream started. |
| `done` | `{ "sessionId": "...", "finishReason": "..." }` | Stream terminator; always includes the session handle. |

#### Confirm/cancel contract

`POST /api/ai/chat/cart/confirm` with `{ "sessionId", "proposalId" }` and optional bearer token:

- Validates the pending proposal exists, belongs to the same session, and (if authenticated) the same `userId`; guest proposals have no `userId` binding.
- Consumes the proposal atomically once; expired/consumed/mismatched proposals fail with a clear localized error.
- Revalidates the variant is active and stock is available before mutating.
- Authenticated: adds via `CartService` and returns `SERVER_CART` confirmed status (with cart summary for UI refresh).
- Guest: performs no server cart write and returns `GUEST_LOCAL` with the action payload; the storefront applies it to localStorage.

`POST /api/ai/chat/cart/cancel` deletes the pending proposal if it belongs to the session/principal.

#### Next.js BFF adapter responsibilities

- Accept the AI SDK request, extract the latest user message, `sessionId` (or conversation id), and locale.
- Forward the caller's `Authorization` header to Spring when present.
- Map Spring SSE events into Vercel AI SDK UI Message Stream chunks: `text-delta`, `data-products`, `data-cart-proposal`, `data-cart-confirmed`, `error`, `finish`.
- Forward confirm/cancel/history/clear calls to Spring; expose same-origin routes to the browser.
- Own no model keys, prompt logic, tools, policy rules, or cart/order logic.
- Pin the Vercel AI SDK version used with the storefront during implementation; the adapter is the only place coupled to UI Message Stream format changes.

### 4.2 Conversation state

- Spring loads conversation history from Redis by `sessionId` (existing `AiChatSessionStore` behavior), trims to the context window, and stores completed turns there.
- UI messages stay in `useChat` for rendering. The storefront persists `sessionId` in session/local storage and can restore via the history endpoint while the 30-minute TTL is alive.
- Incoming client history is never treated as authoritative. Tool results and pending proposals are server-side state.
- If Redis is unavailable: normal chat continues without history; creating or confirming cart proposals fails closed.

## 5. Tool surface and behavior

All tool methods catch failures and return instructions/results the model can act on; they never throw into the model loop. Tool results are model input, not customer copy; the model follows the prompt's language and response rules.

### 5.1 Existing tools (updated)

| Tool | Behavior |
|---|---|
| `search_products(query, limit)` | Semantic catalog search over active in-store products only; handles colloquial Arabic/English queries via embeddings. Returns slugs ranked best-first. Distinguishes "no matches" (empty list) from "search unavailable" (explicit instruction). Never suggests products outside the catalog. |
| `get_product_details(slug)` | Authoritative catalog facts: name, origin/farm, roast, process, variety, tasting notes, price range, availability, **active variants** (`variantId`, option labels such as weight/grind, price, available stock), and **brewing suitability labels** for linked methods. Omits unknown fields rather than inventing placeholders. |
| `get_brewing_guide(method)` | Returns the stored translated guide for a method; if none is stored, says so and does not invent a recipe. |

### 5.2 New tools

| Tool | Access | Behavior |
|---|---|---|
| `find_products_for_brewing_method(method, limit)` | Public | Resolves method slug or user alias/synonym against catalog methods (e.g. تركي/cezve/turkish → `turkish`; موكا/moka → `moka-pot`; فلتر/مقطرة/filter → `filter`; V60 → `v60`; إسبريسو/espresso → `espresso`). Ranks linked products by `product_brewing_methods.score` and returns slugs with qualitative suitability labels and rank order. Raw numeric scores are never returned to the model. Unknown method returns available methods list. |
| `get_store_policy(topic)` | Public | Reads a **published** policy by slug/topic/title match in the requested locale; returns its title/content. If missing/unpublished, says no policy was found and lists available topics; never invents policy terms. |
| `get_my_orders(limit?)` | Authenticated only | Returns a short list of the caller's own recent orders (order number, status, payment status, placed date, item summary). Identity comes from the JWT principal. Never returns address/email/phone. Guests receive a "please log in" instruction. |
| `get_order_status(orderNumber)` | Authenticated only | Returns one of the caller's own orders: status, payment status, placed date, item summary, shipment status/carrier/tracking if present. Missing or someone else's order is reported as not found without disclosing existence. Guests receive a "please log in" instruction. |
| `propose_add_to_cart(variantId, quantity)` | Public (guest or authenticated) | Does **not** mutate any cart. Validates variant is active and quantity is positive and within available stock; creates a pending proposal in Redis (bound to `sessionId`, plus `userId` when authenticated, TTL 10 minutes, single-use) and returns proposal/display data for the `cart.proposal` event. If a product has multiple active variants and the customer has not chosen, the model must ask first rather than selecting silently. |
| `confirm_cart_proposal(proposalId)` | Public (guest or authenticated) | Used only for textual confirmation in a later user turn. Validates ownership/session, expiry, and that the proposal was created in a previous turn. Consumes atomically and executes the same confirmation service as the UI confirm endpoint; emits/returns the confirmation result including `GUEST_LOCAL` action when applicable. |

### 5.3 Cart proposal invariants

- No model tool exposed to the model performs an immediate cart mutation. The only mutation path is the backend confirmation service, invoked by the confirm endpoint or the confirmed-proposal tool under its invariants.
- Proposal key/binding: `proposalId` (opaque, unguessable), `sessionId`, optional `userId`, variant id, quantity, display snapshot, created-turn marker, expiry, single-use status.
- Confirmation must fail with a localized message if the proposal is expired, already consumed, belongs to another session/user, the variant became inactive, or stock is insufficient.
- For guests, server cart is never modified. The frontend applies the returned local action and localStorage cart merges to the server via existing `POST /api/cart/merge` after login.

## 6. Brewing-method suitability

### 6.1 Data and catalog work

- Keep existing tables: `brewing_methods`, `brewing_method_translations`, `product_brewing_methods`.
- Add missing brewing methods to seed/dashboard: at minimum `turkish`, `moka-pot`, and `filter` (generic filter/drip), alongside existing `v60`, `espresso`, `chemex`, `aeropress`, `french-press`, `cold-brew`.
- Populate Arabic/English translations and useful brewing-guide descriptions for every method (current seed descriptions are empty).
- Add/adjust `product_brewing_methods` scores for catalog products (for example: Turkish 98, Filter 90, Espresso 85) through seed data and/or the existing dashboard product editing flow.
- Because product embeddings include brewing method scores, run the existing AI reindex after seed/catalog changes.

### 6.2 Score-to-label mapping

- Raw scores (0–100) remain in admin/dashboard and internal backend ranking code only.
- Customer-facing labels (localized AR/EN), computed once in a backend component used by tools:

| Score band | Label (EN) | Label (AR) |
|---|---|---|
| 90–100 | Excellent match / Best for | الأنسب / ممتازة جدًا |
| 80–89 | Very good match | مناسبة جدًا |
| 70–79 | Good match | مناسبة |
| below 70 | Less suitable (not emphasized for recommendations) | أقل ملاءمة |

- `find_products_for_brewing_method` orders by raw score descending and returns labels/ranks; only recommendations at or above the suitable threshold (default 70) are emphasized. If no linked products meet the threshold, the tool says there is no clear match.
- A compatibility statement is allowed only when a `product_brewing_methods` row exists for that product and method. No row means no claim.

## 7. Store policies (data, dashboard, assistant)

### 7.1 Data model

Following the project's existing translation-table pattern:

- `store_policies`: `id`, unique `slug`, `is_published` (default false), `version` (incremented on content updates), audit/timestamps, and soft-delete (`deleted_at`) following the existing lookup soft-delete/restore patterns.
- `store_policy_translations`: `id`, `policy_id` FK, `language`, `title`, `content` (plain text/Markdown), unique `(policy_id, language)`.

Migrations/schema changes go into the existing pre-production migration files (not `V26+`), and permissions into the original RBAC/reference migration. Reseed the local DB after changes.

### 7.2 Dashboard CRUD

- Endpoints under `/api/dashboard/policies`: list/read/create/update/delete, plus restore/permanent-delete for soft-deleted rows following the existing lookup CRUD conventions.
- New permissions seeded for ADMIN: `policy:read`, `policy:create`, `policy:update`, `policy:delete` (MODERATOR read optional, not required for delivery).
- Write operations recorded with the existing domain audit recorder.
- Validation: unique slug, non-blank title/content, no raw HTML (plain text/Markdown only), publish state controlled explicitly. A policy can be saved/published only when it has both `ar` and `en` translations.
- Seed initial bilingual policy topics (returns, usage, shipping, etc.) with placeholder/initial content that must be replaced with approved texts before production.

### 7.3 Assistant access

- `get_store_policy` returns only published policies that have both `ar` and `en` translations.
- The requested locale is selected from the published translations; if the visitor's locale is unavailable, the other translation may be used and faithfully translated by the model without adding terms.
- Unpublished/missing policy → assistant states it cannot find an approved policy and lists what topics exist; it never improvises terms.

## 8. System prompt and guardrails

The existing system prompt is extended, not replaced with looser instructions:

- **Facts only from tools:** every product name, price, stock, variant, policy, compatibility label, and order fact must come from a tool result. Never invent products, prices, discounts, policies, brewing compatibility, or order data.
- **No raw scores:** the model never sees numeric brewing scores; it uses the qualitative labels/rankings returned by tools and must not fabricate numeric ratings.
- **Catalog only:** never recommend products outside the catalog; if search returns nothing, say so and stop; if search is unavailable, say search is unavailable instead of guessing.
- **Scope:** only coffee, brewing methods/equipment, and store-service topics (orders, cart, policies). Politely decline unrelated topics and restate what it can help with.
- **Language:** reply in Arabic when the visitor writes Arabic (including Egyptian dialect), otherwise English. Tool-result language never overrides the visitor's language.
- **Orders:** only authenticated owner's orders; for guests, explain login is required. Never claim to see a cart/order without tool evidence.
- **Cart:** never claim an item was added until a confirmation succeeded. Always ask for explicit confirmation before adding; if variant/quantity is unclear, ask.
- **Policies:** answer only from `get_store_policy`; never infer or paraphrase beyond the returned policy content.
- **Existing styles:** answer from search results first rather than interrogating; keep replies concise (about 120 words unless policy content requires more).

## 9. Error handling, limits, and observability

- **Flags off:** assistant endpoints (stream, confirm, cancel, history, clear) return 503; storefront hides the widget.
- **Model failure before first token:** localized apology/error, not a 500. **Mid-stream failure:** stop with a clear localized error event; keep already-streamed text; UI offers retry.
- **Tool failures:** never throw to the model; return explicit "unavailable" instructions so the model cannot misinterpret failure as "no results."
- **Cart failures:** expired/consumed/mismatched proposal, inactive variant, insufficient stock → localized error and no mutation. Redis unavailable → proposal creation/confirmation fails closed with a safe message.
- **Limits:** per-IP/session rate limits for public chat, maximum message length, cap on tool calls per turn and result size, 30-minute conversation TTL, 10-minute proposal TTL, abort upstream model work when the client disconnects.
- **Logging/privacy:** no tokens, passwords, full addresses, or sensitive payloads in logs; session ids remain redacted in logs as today.
- **Observability:** counters/logging for chat turns, tool invocations, failures, declined scopes, proposal confirmations/cancellations, and alert integration through the existing monitoring/alerting facilities where practical.

## 10. Testing and verification strategy

- **Unit tests:** each tool's success/empty/unavailable states; brewing alias resolution, ranking, labels, threshold behavior, and absence of raw scores in model-facing output; policy published-only and locale behavior; order owner-scoping and guest login-required instruction; proposal creation/expiry/single-use/user-session binding/revalidation; variant validation and ambiguity rules.
- **Prompt contract tests:** registered tool names match prompt references; guardrails for no-raw-scores, no-add-without-confirmation, scope, language, and policy strictness are pinned.
- **Integration tests:** Spring streaming endpoint emits SSE events in valid order; confirm/cancel endpoints; concurrent double-confirm consumes once; guest cannot write server cart; authenticated cart mutation uses `CartService`; IDOR attempts return not found; feature flags gate all endpoints; history/clear still work with Redis failures tolerated.
- **Adapter tests:** Next BFF event mapping tests (Spring SSE fixtures → AI SDK UI Message Stream) and confirm/cancel/history proxying. Pin AI SDK version in implementation.
- **Browser QA:** real widget flow for guest and authenticated users: streaming text, product cards, policy answer, order lookup, cart proposal card, button confirm, typed "أيوه", cancel, localStorage guest add + login merge (when storefront flow exists), and graceful error states.
- **Migration/data verification:** modify original migrations/seeds, wipe + reseed local DB, run `./mvnw -B clean verify`, run Evidence Gate after implementation and review.
- **Early technical check:** verify streaming + tool calling works with the configured model provider (Groq/Qwen or Ollama) before building the full UI around it.

### Acceptance criteria

1. A guest and an authenticated customer can hold a streamed conversation via the Next BFF and Vercel AI SDK; the user sees incremental text, product cards, and errors rather than a single JSON response.
2. The assistant answers only from published policies managed in the dashboard; unpublished or missing policies are not invented.
3. Colloquial Arabic/English product requests return only real active catalog products, using semantic search and no invented products/prices.
4. Brewing-method queries rank products by stored scores and present clear labels to the customer; raw numeric scores never appear in tool output to the model or in customer-facing replies.
5. Order-status requests work for the authenticated owner's own orders only; guests are instructed to log in; attempts to access another user's order reveal nothing.
6. No cart item is added without explicit confirmation. Authenticated confirmation updates the server cart; guest confirmation returns a local action; pending proposals expire and cannot be reused or applied across sessions/users.
7. Ambiguous variants are clarified with the customer before a proposal is created.
8. Unrelated topics are declined, and the assistant stays within coffee/brewing/store-service scope.
9. Policy CRUD is available in the dashboard to authorized admins with audit logging, and the schema/permissions follow the pre-production migration workflow.
10. Full verification (`./mvnw -B clean verify`), relevant frontend checks, and the Evidence Gate pass with recorded evidence.

## 11. Rollout and open items

- Keep all assistant behavior behind `AI_ENABLED` and `AI_CHATBOT_ENABLED`; rollback is turning the flags off.
- Approved Arabic/English policy texts are required before production rollout; seed placeholders must be replaced through the dashboard.
- Add brewing methods/scores and re-run AI indexing before enabling recommendations.
- Storefront must install/pin Vercel AI SDK and implement the chat widget, confirmation card, guest localStorage cart, and login merge flow; those frontend implementation details are outside this backend spec but governed by the contract above.
- Streaming + tool-calling support of the current chat provider must be verified early.
- Rate limits and provider quota/cost constraints should be validated with the chosen hosted model before production.
