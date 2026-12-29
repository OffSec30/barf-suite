# REST API and GraphQL — complete testing

## Discovery
1. get_flows filters XHR/JSON (Accept: application/json, JSON body).
2. Exposed specs: /swagger.json, /openapi.json, /api-docs, /v2/api-docs, /swagger-ui.html — GET replay.
   A spec = map of operations + parameters + roles (securityDefinitions).
3. Endpoints in front-end .js files: browser_evaluate grep for `/api/`, fetch/axios paths.
4. Versioning: /v1, /v2, /api/v3 — old versions keep vulnerabilities fixed in the new one.

## Request mutation (replay_request)
- Method: GET→POST/PUT/DELETE on the same route (405 vs 200 — method enabled without auth?).
- Content-type: JSON vs form-urlencoded vs XML vs multipart — different parsers accept different
  payloads (content-type confusion).
- Auth: no token, expired token, another user's token, lower-scope token.
- Parameters: extras (mass assignment), wrong types, null, array vs object, renamed fields.

## Mass assignment
1. GET of the resource reveals fields (role, isAdmin, active, balance).
2. POST/PUT of the same resource WITH the extra fields added to the JSON.
3. Response accepting the elevated role/sensitive attribute = critical flag_flow.

## IDOR in APIs
- Collection: /users/123 → /users/124 (sequential); uuids: grab another user's uuid (from a shared
  listing response, the referer, or a friend's account) and swap it.
- Actions: PUT/DELETE with someone else's id (prefer a harmless PUT; DELETE only on a resource you
  created).
- Body filter: {"user_id": other} in a "self-service" mutation.

## GraphQL
1. /graphql, /graphiql, /api/graphql — open introspection query = complete map (prove with the
   __schema JSON). Closing introspection in production is good practice; open = info finding.
2. Write mutations without authz: createUser/updateRole mutation with your ordinary session.
3. Batching/alias: multiple queries in a single request (per-query rate limit bypass).
4. Node-level IDOR: node(id: ...) on someone else's object.

## Errors and robustness
- Types: string into int, object into array, deep nesting.
- Pagination: limit=10000 (dump), negative offset, predictable cursor.
- Fields/filter: ?fields=password_hash, filter[role]=admin, sort by sensitive column (enumeration).
- Verbosity: 500 error with stack/SQL = info disclosure.

## Rate limiting and abuse
- Retry-After/X-RateLimit present? Bypass via alternating X-Forwarded-For header (if the server
  trusts it), multiple tokens, alternative endpoint (mobile API without rate limit).
- Prove it with 10-30 requests in Intruder, not thousands.

## Evidence
Every divergence: flag_flow on the flow of the MUTATION (not the baseline), note with baseline vs mutated.
