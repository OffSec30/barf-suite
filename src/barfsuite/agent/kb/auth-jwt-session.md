# Authentication, JWT, session and authorization — deep dive

## Auth testing cycle
1. Map: login, logout, register, reset, 2FA, SSO/OAuth, refresh. Capture a flow for EACH one.
2. Baseline: valid authenticated request (keep it for differential proof).

## JWT (JSON Web Token)
1. decoder_transform base64url decodes header + payload (read-only; the signature stays untouched).
2. Mutations via replay_request, ONE at a time:
   - `alg: none` — header {"alg":"none","typ":"JWT"} with a modified payload, no signature (a.b.
     format).
   - Weak HS256 secret — try "secret", "password", "changeme", the domain, the username.
   - Claim swap — elevated role/profile/uid in the payload, resent raw (if the server fails to verify
     the signature correctly per algorithm, key type confusion: RS256 public key used as HS256).
   - `jku`/`x5u` pointing to your own host (only with your own OAST).
   - `exp` removed/extended — old token still accepted.
   - `kid` — path traversal (`../../dev/null`), SQLi in the kid.
3. Token in query string/URL? It leaks via Referer, proxy history, logs.
4. Refresh token: multiple reuse, no rotation, broader scope than the access token.

## Session cookies
- Flags: missing Secure, HttpOnly, SameSite=Lax/Strict → medium flag_flow (proof: Set-Cookie header).
- Predictability: 3 fresh logins — does the id follow a sequence/decodable timestamp?
- Fixation: cookie accepted pre-login and kept post-login (session not regenerated).
- Logout: token still authenticates afterwards (server does not invalidate).

## Authorization (the heart of web pentesting)
- Vertical: ordinary session on an admin route/action (/admin, /users/12/delete, role mutation).
  200 = finding.
- Horizontal: target resource's id/uuid/email/tax_id swapped for another user's — in the URL AND in
  the body.
- Object-level: API that accepts another tenant's id (multi-tenant: ?tenant= swapped).
- Function-level: hidden endpoint (found in .js) accessible without the role — direct replay.
- Referer/Header-based: remove the X-Requested-With/Referer that "authenticates" the action.

## User enumeration and brute force
- Login: message/latency/status differs between a valid and an invalid user (measurements in
  Intruder).
- Reset: predictable token, host header injection in the link (Host: evil.com), accepted without
  expiring.
- Rate limit: X-RateLimit header, 429 after N attempts? Intruder with 10-20 attempts is enough to
  prove the absence — no real scale.

## OAuth/SSO
- Missing `state` in the authorization → login CSRF.
- Permissive `redirect_uri` (subdomain accepted, path ignored).
- Reusable `code` or no PKCE.
- Token in the fragment reachable via a chained open redirect.

## 2FA
- Predictable code (timestamp-based without a window), reusable, brute force without rate limit
  (Intruder, 4 digits with 20 selective attempts), response bypass (complete the login and change the
  route straight to /dashboard — the 2FA step is skipped server-side).
