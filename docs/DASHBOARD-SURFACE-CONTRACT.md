# Dashboard surface contract

`/api/dashboard/**` is a staff surface. It is protected twice, on purpose:

1. **The gate.** `SecurityConfig` requires `dashboard:read` for every request whose
   path starts with `/api/dashboard`. This is the only rule that covers a controller
   added tomorrow without anyone remembering to protect it.
2. **The endpoint authority.** Each handler still carries its own `@PreAuthorize`
   (`order:read`, `review:read`, `settings:update`, …). The gate is not a substitute
   for the specific permission; both are required.

## The one exception

`GET /api/dashboard/orders/{id}/invoice` is `authenticated()` rather than gated.
`OrderInvoiceService` scopes the invoice by ownership and answers 404 for someone
else's order; the customer-facing invoice lives under the dashboard prefix only
because that is where the order page asks for it. The matcher must stay ahead of the
`/api/dashboard/**` rule.

## Adding a route

- Map it under `/api/dashboard` and add the resource `@PreAuthorize`.
- Do **not** move a staff endpoint outside the prefix to avoid the gate. If it truly
  belongs on the storefront, give it an explicit authority and document it here.
- A new controller under the prefix is covered automatically; `DashboardSurfaceGateTest`
  proves the list of prefixes refuses a token that has `order:read` alone.

## Why it exists

`order:read` is held by CUSTOMER for `/api/orders/me`. Before the gate, that one
authority read the whole order book — including PII, notes, payments and returns
(BLA-008 / SEC-003). The gate is the difference between "authenticated" and "staff".

## Verification

- `com.nocteon.nocteon_api.auth.DashboardSurfaceGateTest` — every dashboard prefix
  refuses a non-staff token.
- `com.nocteon.nocteon_api.auth.DashboardOrderAuthorizationIntegrationTest` — the
  order sub-resources are included.
- `com.nocteon.nocteon_api.architecture.ControllerSourceRulesTest` — the gate line is
  present in `SecurityConfig`.
