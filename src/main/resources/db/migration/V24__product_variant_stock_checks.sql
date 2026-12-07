-- The shelf and the promises can never go negative, and the promises can never
-- exceed what is on the shelf.
--
-- These are the last line of defence for the stock paths: the service refuses a
-- negative result before it writes, and the entity's optimistic lock rejects a
-- stale absolute write, but a bug in a new path (or a hand-written UPDATE) must
-- fail loudly at the row instead of storing a number the store can never honour.
-- A CHECK violation is a 500/409, never a silent negative shelf.
--
-- No NOT VALID: every existing row already satisfies the three predicates, so
-- the constraint is validated when it is created and protects immediately.

ALTER TABLE public.product_variants
    ADD CONSTRAINT chk_product_variants_stock_quantity_non_negative
    CHECK (stock_quantity >= 0);

ALTER TABLE public.product_variants
    ADD CONSTRAINT chk_product_variants_reserved_quantity_non_negative
    CHECK (reserved_quantity >= 0);

ALTER TABLE public.product_variants
    ADD CONSTRAINT chk_product_variants_reserved_within_stock
    CHECK (reserved_quantity <= stock_quantity);
