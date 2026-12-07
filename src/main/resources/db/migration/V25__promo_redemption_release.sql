-- BR-035: a promo redemption counts against the caps only while it is live.
-- A failed payment or an unpaid expiry releases it by stamping released_at;
-- the row stays for history and the UNIQUE(order_id) constraint is unchanged.
ALTER TABLE public.promo_code_redemptions
    ADD COLUMN released_at timestamp with time zone;
