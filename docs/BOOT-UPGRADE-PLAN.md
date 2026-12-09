# Spring Boot upgrade plan (SEC-102 debt)

## Current state

`pom.xml` pins the Boot parent at **4.1.0** and overrides the Tomcat, Spring
Framework, Netty, Jackson, PostgreSQL, Guava, jsoup and BouncyCastle versions to
their fixed patch releases. The overrides close the known CVEs without moving
the ORM stack.

## Why the parent was not bumped

Boot **4.1.3** moves Hibernate `7.4.1 → 7.4.15` and Spring Data
`2026.0.0 → 2026.0.3`. With that combination the lookup restore tests fail
(`LookupSlugReuseAndRestoreIntegrationTest` and the product variant restore
path). The failure is a behaviour change in the restore query, not a missing
dependency.

## Target

Boot 4.1.3 (or the next patch that keeps the same Hibernate line), then remove
the overrides one at a time.

## Steps

1. Branch from `main`.
2. Bump the parent to 4.1.3.
3. Run `./mvnw -q -Dtest=LookupSlugReuseAndRestoreIntegrationTest,ProductVariant*Test test`
   against Postgres + Redis.
4. Read the failing SQL and the entity mapping. The likely culprit is the
   soft-delete query in the lookup restore path; fix the mapping, not the test.
5. Run the full `./mvnw -B verify`.
6. Remove the overrides the new BOM now manages, one commit each, checking
   `mvn dependency:tree` for the resolved version.
7. Keep the `guava` / `jsoup` / `bouncycastle` pins until the BOM manages them.

## Rollback

Revert the parent bump; the overrides stay in place and the build returns to the
current, CVE-free state.

## Evidence to attach

- `./mvnw -B verify` log with the Boot 4.1.3 BOM.
- `mvn dependency:tree` after each override is removed.
- The lookup test log before/after the mapping fix.
