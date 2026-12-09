-- A six-digit OTP is guessable in ~10^6 tries; per-IP throttling alone lets a
-- distributed attacker through. The counter is per code, so five wrong guesses
-- invalidate that code and force a fresh one.
ALTER TABLE public.verification_codes
    ADD COLUMN failed_attempts integer NOT NULL DEFAULT 0;
