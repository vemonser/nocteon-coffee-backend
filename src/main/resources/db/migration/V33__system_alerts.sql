-- Operational alerts raised by payment webhooks and HTTP 5xx responses.
-- Append-only evidence with structured context; read by the staff alerts
-- endpoint and shipped to the optional ALERT_WEBHOOK_URL.
CREATE TABLE public.system_alerts (
    id bigint NOT NULL,
    type character varying(64) NOT NULL,
    severity character varying(20) NOT NULL,
    message text NOT NULL,
    context text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT system_alerts_pkey PRIMARY KEY (id)
);

CREATE SEQUENCE public.system_alerts_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE public.system_alerts_id_seq OWNED BY public.system_alerts.id;

ALTER TABLE ONLY public.system_alerts ALTER COLUMN id SET DEFAULT nextval('public.system_alerts_id_seq'::regclass);

CREATE INDEX idx_system_alerts_created ON public.system_alerts (created_at DESC, id DESC);
CREATE INDEX idx_system_alerts_type_created ON public.system_alerts (type, created_at DESC);
