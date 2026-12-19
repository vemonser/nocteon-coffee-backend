-- Store the hosted payment link of each attempt so retrying while an attempt
-- is still PENDING returns the same link instead of creating a duplicate attempt.
ALTER TABLE public.payments
    ADD COLUMN IF NOT EXISTS payment_url text;
