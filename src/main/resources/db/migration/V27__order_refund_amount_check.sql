-- A refund of zero or a negative amount is never a refund. The service already
-- refuses one through @DecimalMin, but a hand-written INSERT or a future path
-- must fail at the row; the concurrency fix serialises the SUM check, and this
-- CHECK is the last line of defence for a single row.
ALTER TABLE public.order_refunds
    ADD CONSTRAINT chk_order_refunds_amount_positive CHECK (amount > 0);
