# OWASP Top 10 — testing methodology by category

Barf Suite red team knowledge base. Use with rag_search; each category lists WHAT to test and HOW to prove it.

## A01 Broken Access Control
Test: IDOR (swap ids/uuids/guids in the URL and body), vertical escalation (admin route with an
ordinary session), horizontal (another user's resource), step bypass (skip checkout-step-2 straight
to step-4), alternative HTTP method (authorized POST vs DELETE on the same route), referer-based
auth (remove the header).
Proof: replay_request with an authenticated 200 baseline → mutation of ONE factor → divergent
response (another account's data, 200 on an admin route). flag_flow high severity.

## A02 Cryptographic Failures
Test: cleartext passwords or weak hashes (md5/sha1 — decoder_transform/hash), session tokens without
Secure/HttpOnly, sensitive data in query strings, weak TLS (TLS 1.0/1.1), PII cached (Cache-Control
missing on a response with personal data), JWT without a signature or with a weak secret.
Proof: captured response showing the exposed sensitive data.

## A03 Injection (SQL/NoSQL/LDAP/OS/XSS)
Test: quotes and booleans in every parameter; syntax adapted to the detected stack (see the
sqli-by-technology doc); context-based XSS (see xss-and-injection); command injection in fields that
become system arguments (file name, ping host); SSTI probe {{7*7}}/${7*7}.
Proof: verbose SQL error, data crossing over from another table, script executing (not merely echoed).

## A04 Insecure Design
Test: circumventable business rules (reusable coupon, client-side attempt limit, negative
price/quantity, currency swapped in the payload), missing rate limit on a sensitive action, trust in
the client (total calculated on the front end and accepted on the back end), skippable flow
(approval required but not verified at the final step).
Proof: alternative flow accepted by the server with an inconsistent result.

## A05 Security Misconfiguration
Test: missing headers (CSP, X-Content-Type-Options, X-Frame-Options — clickjacking), /actuator,
/debug, /trace, phpinfo, /server-status open, directory listing, /.git/HEAD, /.env, backup.zip, CORS
with reflected origin + credentials, TRACE/OPTIONS method enabled, error verbosity (stack trace,
path).
Proof: sensitive content or a reflected header in the captured response.

## A06 Vulnerable Components
Test: version in headers/paths/page generators (X-Jenkins, /static/2.14.0/, generator meta), a known
CVE for the discovered version, component default endpoints (/manager/html Tomcat, /wp-admin,
/adminer.php). Always prove with the response confirming the version/endpoint before citing the CVE.

## A07 Identification and Authentication Failures
Test: default credentials (admin/admin, root/root, test/test — ONLY with authorization), brute force
without rate limit (Intruder with 10-20 attempts, not 1000), user enumeration (response/latency
differs per user), logout without server-side invalidation, weak password accepted (123456),
non-rotated JWT/token.
Proof: request/response pair of the divergence (accepted login, different message, token alive after
logout).

## A08 Software and Data Integrity Failures
Test: unsigned update (update endpoint accepts a raw payload), exposed CI/CD (public .git, Jenkins
/config/), insecure deserialization (base64 cookie/viewstate with an object — timing/error probe),
installable plugin/theme without verification.
Proof: divergence caused by the deserialized payload (delay, controlled error).

## A09 Logging and Monitoring Failures
Test (defensive): did the test action trigger an alert? Does the log contain the payload in cleartext
(password logged)? Is the log injectable (CRLF payload in User-Agent showing up in the
log/dashboard)? With no direct answer, record it as an observation for the operator.

## A10 SSRF
Test: url/callback/webhook parameter pointing at your OAST (Collaborator interaction = proof),
localhost/127.0.0.1, cloud metadata (169.254.169.254 — only in an authorized cloud lab), chained
open redirects for blind SSRF.
Proof: Collaborator interaction OR a different response when pointing at an internal host.
