# Notify Me — 0.4.2-organizer-open

Baseline: Summit Smart Organizer V1 / Worker 0.4.1.

- Notify Me no longer requires ALLOWED_HOSTS for URL acceptance. It still requires HTTPS, valid dotted host syntax, no credentials, nondefault ports, query, IP literal or internal/reserved hostname suffix, and a URL length <= 1000. Fragments are stripped.
- Keep manual, bounded same-origin redirects, same-origin release URLs, selector validation, cloud HTML verification, auth, quotas, D1, and local-first behavior unchanged.
- Filter malformed/unusable candidate links before AI; drop groups with no usable links, reject if all groups are empty. Invalid group structure still fails closed.
- Authenticated /v1/config adds openPublicHttps:true; hosts remains for old clients. Android uses the flag, falling back to the old allowlist if absent. Old Android clients still require an app update for newly opened domains.
- Deployment: explicitly enable Cloudflare compatibility flag global_fetch_strictly_public (remove the opposing global_fetch_private_origin flag if present). Keep existing bindings and cron settings; no D1 migration. Do not rely on a hostname regex as proof of DNS safety. Do not grant private network bindings or trust CF-Worker alone as an authorization credential.
- Public sites can still fail cloud verification, e.g. HTTP 403 or JS-only content. This is not a bypass of website access controls. Actual DNS routing, live Worker behavior, and Android build/device tests remain unverified.

Local verification: node --check worker.mjs; test.mjs 20 groups PASS; auth-test.mjs 12 groups PASS; organizer-test.mjs PASS. Mock AI/HTML and local SQLite, not live Cloudflare.
