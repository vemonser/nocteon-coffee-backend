-- COD courier reconciliation batches + admin-only finance permission.
--
-- A COD order becomes PAID when delivered, but the cash is collected by the
-- courier. Each batch records what the courier reported collecting for a
-- period, attaches the delivered COD orders in that period (one batch per
-- order, enforced by the unique order_id), and keeps the mismatch when the
-- reported cash differs from the expected order totals.

INSERT INTO public.role_permissions (role_name, permission) VALUES
    ('ADMIN', 'finance:reconcile')
ON CONFLICT (role_name, permission) DO NOTHING;

CREATE TABLE public.cod_settlement_batches (
    id bigint NOT NULL,
    courier character varying(120) NOT NULL,
    reference character varying(120) NOT NULL,
    period_start timestamp with time zone NOT NULL,
    period_end timestamp with time zone NOT NULL,
    expected_amount numeric(12,2) NOT NULL,
    collected_amount numeric(12,2) NOT NULL,
    courier_fee numeric(12,2) DEFAULT 0 NOT NULL,
    difference_amount numeric(12,2) NOT NULL,
    status character varying(20) NOT NULL,
    notes text,
    resolution_note text,
    resolved_by character varying(255),
    resolved_at timestamp with time zone,
    created_by character varying(255),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cod_settlement_batches_pkey PRIMARY KEY (id),
    CONSTRAINT cod_settlement_batches_reference_key UNIQUE (reference),
    CONSTRAINT cod_settlement_batches_period_check CHECK (period_end > period_start),
    CONSTRAINT cod_settlement_batches_amounts_check CHECK (
        expected_amount >= 0 AND collected_amount >= 0 AND courier_fee >= 0
    )
);

CREATE SEQUENCE public.cod_settlement_batches_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.cod_settlement_batches_id_seq OWNED BY public.cod_settlement_batches.id;
ALTER TABLE ONLY public.cod_settlement_batches ALTER COLUMN id SET DEFAULT nextval('public.cod_settlement_batches_id_seq'::regclass);

CREATE TABLE public.cod_settlement_items (
    id bigint NOT NULL,
    batch_id bigint NOT NULL,
    order_id bigint NOT NULL,
    expected_amount numeric(12,2) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cod_settlement_items_pkey PRIMARY KEY (id),
    CONSTRAINT cod_settlement_items_order_id_key UNIQUE (order_id),
    CONSTRAINT cod_settlement_items_batch_id_fkey FOREIGN KEY (batch_id)
        REFERENCES public.cod_settlement_batches(id) ON DELETE CASCADE,
    CONSTRAINT cod_settlement_items_order_id_fkey FOREIGN KEY (order_id)
        REFERENCES public.orders(id)
);

CREATE SEQUENCE public.cod_settlement_items_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.cod_settlement_items_id_seq OWNED BY public.cod_settlement_items.id;
ALTER TABLE ONLY public.cod_settlement_items ALTER COLUMN id SET DEFAULT nextval('public.cod_settlement_items_id_seq'::regclass);

CREATE INDEX idx_cod_settlement_batches_created ON public.cod_settlement_batches (created_at DESC, id DESC);
CREATE INDEX idx_cod_settlement_items_batch ON public.cod_settlement_items (batch_id);
