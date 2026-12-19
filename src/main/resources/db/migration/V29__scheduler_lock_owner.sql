-- Owner-scoped scheduler leases: only the holder that acquired a lease may
-- release it. Without the owner token an instance whose lease already expired
-- and was taken by another instance could clear the new holder's lease.
ALTER TABLE public.scheduler_locks
    ADD COLUMN IF NOT EXISTS owner character varying(64);
