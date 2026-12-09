# Guest checkout — v2 backlog

Status: **not scheduled.** Owner decision 2026-12-09: the backend stays
account-only for the current release. This document records the analysis so the
work can start without re-deriving it.

## Goal

A visitor can add items to a cart and complete a purchase without creating an
account, then optionally claim the order into an account afterwards.

## Why it was deferred

The current identity model requires a user everywhere:
`carts.user_id NOT NULL UNIQUE`, `orders.user_id NOT NULL`,
`addresses.user_id NOT NULL`, and `promo_code_redemptions.user_id NOT NULL`.
Guest checkout is therefore an identity-model change, not a new endpoint. It
adds a second, weaker identity (a bearer token) to every money-bearing flow and
a support surface for order tracking, returns and refunds.

## Required changes (when scheduled)

### Data
- `carts`: nullable `user_id` + unique `guest_token`.
- `orders`: nullable `user_id` + unique `guest_token` + `guest_email` and a
  shipping-contact snapshot (name, phone, street, city, country, postal).
- `addresses`: nullable `user_id` + `guest_token`, or drop the persisted
  address for guests and keep the snapshot on the order.
- `promo_code_redemptions`: nullable `user_id` + `guest_email_hash` for the
  per-user cap.

### API and security
- `POST /api/guest/session` issues an opaque guest token in an httpOnly,
  Secure, SameSite=Lax cookie.
- Guest cart routes and `POST /api/orders` accept that token instead of a JWT.
- Order lookup is by token only: `GET /api/orders/guest/{token}`. Never by
  order number (enumeration).
- CSRF: cookie-authenticated writes need a CSRF token or a strict Origin check;
  the API currently disables CSRF because the JWT travels in the header.
- Rate-limit guest cart and order creation by IP + token; CAPTCHA is optional.
- Stock reservations already expire through the unpaid-order sweep.

### Payment and email
- Checkout collects email + phone; `PaymentService.initiatePayment` uses them
  instead of `principal.getUser().getEmail()`.
- Confirmation and shipping updates go to the guest email.
- The webhook is unchanged (it keys on the order id).

### Promo
- Per-user caps key on `guest_email_hash` or the guest token, or are disabled
  for guests. The total cap is unchanged.

### Storefront and dashboard
- Guest cart cookie, guest checkout form, token-based order tracking page,
  "create an account to track this order" after purchase.
- Dashboard order detail shows the guest contact and has no user-profile link.

## Recommended scope

Phase 1: checkout + token-based tracking, COD and online, support handles
returns/refunds, per-user promo cap disabled for guests. Estimated 2–3 weeks
backend + 1–2 weeks storefront.

Phase 2: guest returns/refunds, account claim, promo identity by email,
analytics split.

## Non-goals

- Guest reviews, wishlist or loyalty.
- A permanent guest account separate from the customer record.
- Multi-device guest cart merge.

## Acceptance criteria (Phase 1)

- A guest can add, update and remove cart lines and check out with email,
  name, phone and address.
- Exactly one order is created per checkout; stock reservation and COD
  consumption behave as they do for an account.
- The guest can read only their own order by token; an order number alone
  returns 404.
- A guest order is visible in the dashboard with its contact data and can be
  fulfilled, cancelled and refunded by staff.
- A guest never gains an account permission by holding the token.
