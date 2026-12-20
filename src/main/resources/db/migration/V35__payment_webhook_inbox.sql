-- Webhook inbox: every Paymob webhook is stored raw before processing so a
-- lost/failed delivery can be inspected and replayed through the same HMAC and
-- idempotency path as the original request.

CREATE TABLE public.payment_webhook_events (
    id bigint NOT NULL,
    provider_transaction_id character varying(255),
    provider_order_id character varying(255),
    event_type character varying(100),
    received_hmac character varying(512),
    raw_payload text NOT NULL,
    status character varying(32) NOT NULL,
    result character varying(64),
    error_message text,
    replay_count integer DEFAULT 0 NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    processed_at timestamp with time zone,
    last_replayed_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT payment_webhook_events_pkey PRIMARY KEY (id)
);

CREATE SEQUENCE public.payment_webhook_events_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.payment_webhook_events_id_seq OWNED BY public.payment_webhook_events.id;
ALTER TABLE ONLY public.payment_webhook_events ALTER COLUMN id SET DEFAULT nextval('public.payment_webhook_events_id_seq'::regclass);

CREATE INDEX idx_payment_webhook_events_received ON public.payment_webhook_events (received_at DESC, id DESC);
CREATE INDEX idx_payment_webhook_events_status ON public.payment_webhook_events (status, received_at DESC);
CREATE INDEX idx_payment_webhook_events_provider_order ON public.payment_webhook_events (provider_order_id);
