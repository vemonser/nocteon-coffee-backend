-- Timestamp of the current/last payment attempt. The unpaid-order sweep uses
-- this (falling back to created_at) so retrying payment extends the window
-- instead of cancelling an order mid-payment because it was created earlier.
ALTER TABLE public.orders
    ADD COLUMN IF NOT EXISTS payment_attempt_at timestamp with time zone;

UPDATE public.orders
SET payment_attempt_at = created_at
WHERE payment_attempt_at IS NULL;
