-- One row per scheduled job; `locked_until` is the lease expiry.
--
-- The application runs one instance today, but a second Render instance would
-- run every @Scheduled method twice. A lease in the database is the cheapest
-- coordination that works across instances and processes without a new
-- dependency.
CREATE TABLE public.scheduler_locks (
    name text PRIMARY KEY,
    locked_until timestamptz NOT NULL
);
