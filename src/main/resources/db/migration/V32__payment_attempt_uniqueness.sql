-- Defense in depth for the retry race: even if an application-level lock is
-- bypassed, an order cannot have two attempts with the same attempt number,
-- and two payment rows cannot point at the same Paymob order.
CREATE UNIQUE INDEX IF NOT EXISTS uq_payments_order_attempt
    ON public.payments (order_id, attempt_number);

CREATE UNIQUE INDEX IF NOT EXISTS uq_payments_provider_order
    ON public.payments (provider_order_id)
    WHERE provider_order_id IS NOT NULL;
