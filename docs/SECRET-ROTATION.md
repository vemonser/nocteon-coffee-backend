# Secret rotation after the `.quality` leak (SEC-012 / SEC-105)

## What leaked

The `.quality/runs/**` tree was tracked in git until commit `4cd9965`. Several
artifacts stored complete HTTP responses from a local run, including the
`Authorization: Bearer …` header and the login response body. The tree is now
untracked and ignored, and the five token-bearing artifacts were deleted from
the index.

Deleting a file from the tip does **not** remove it from history. Anyone with a
clone can read the old blob. Treat every token in those artifacts as exposed.

## Find what was there

```bash
git log --all --diff-filter=D --name-only -- '.quality/runs/**' | sort -u
```

## Rotate, in this order

1. **JWT signing keys.** Generate a new RSA pair and set
   `JWT_PRIVATE_KEY` / `JWT_PUBLIC_KEY` in the deployment. Every access token
   signed with the old key stops verifying immediately.
2. **Refresh tokens.** They are opaque and stored hashed in `refresh_tokens`;
   they are not signed by the JWT key. Invalidate them all:

   ```sql
   DELETE FROM refresh_tokens;
   ```

   (or run `POST /api/auth/logout-all` for every account first, which also
   writes the audit row).
3. **Payment gateway.** Rotate the Paymob API key, integration id and HMAC
   secret in the Paymob dashboard, then update `application.paymob.*`.
4. **Media.** Rotate the Cloudinary API key/secret.
5. **Mail.** Rotate the Brevo API key.
6. **OAuth clients.** Rotate the Google and GitHub client secrets if the leaked
   responses contained an OAuth access token.
7. **Redis.** If the leaked tokens were cached, `FLUSHDB` on the token/cache
   database after the redeploy.

## Prove it

- An access token captured from the artifact returns `401` on any endpoint.
- `POST /api/auth/refresh` with the captured refresh cookie returns `401`.
- The deployment's `/actuator/health` is up on the new keys.

## Prevent the next one

- GitHub → **Settings → Code security → Secret scanning**: enable.
- Same page → **Push protection**: enable (blocks a known token at `git push`).
- Local pre-commit (optional):

  ```bash
  gitleaks protect --staged --redact
  ```

- CI runs `gitleaks/gitleaks-action` on every push and PR
  (`.github/workflows/ci.yml`).
- Never commit `.quality/runs/**`: it is ignored, and the CI secret scan is the
  backstop if someone forces one in.
