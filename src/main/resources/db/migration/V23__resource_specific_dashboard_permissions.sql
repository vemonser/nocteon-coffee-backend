-- Resource-specific dashboard permissions (BR-029, owner decision 2026-12-07).
--
-- ShippingZoneController and ProductOptionController now authorize on
-- shipping_zone:* and product_option:* instead of the parent shipping:* / product:*
-- slugs. Those authority strings have to exist in role_permissions or the
-- endpoints fail closed for every role, ADMIN included.
--
-- ADMIN is the only intended holder for now: MODERATOR and CUSTOMER grants are
-- unchanged. MODERATOR may still read product options through product:read on the
-- storefront, but option management is a catalogue write and stays admin-only.
--
-- Numbered above V22 and below the seed range (V100+) like the rest of the schema
-- migrations. out-of-order is enabled, so a database that already ran the seeds
-- picks this up on the next start.

INSERT INTO public.role_permissions (role_name, permission) VALUES
    ('ADMIN', 'shipping_zone:create'),
    ('ADMIN', 'shipping_zone:read'),
    ('ADMIN', 'shipping_zone:update'),
    ('ADMIN', 'shipping_zone:delete'),
    ('ADMIN', 'product_option:create'),
    ('ADMIN', 'product_option:read'),
    ('ADMIN', 'product_option:update'),
    ('ADMIN', 'product_option:delete')
ON CONFLICT (role_name, permission) DO NOTHING;
