# WebSocket — complete testing

## Where to look
1. list_ws_frames: captured frames (client↔server direction, payload, timestamp).
2. Handshake: flow with Upgrade: websocket / Sec-WebSocket-Key / Sec-WebSocket-Accept (get_flow).
3. Message protocol: JSON with channel+action? Binary with magic bytes? Observe 10-20 frames to
   infer it.

## Handshake
- Origin: replay the upgrade with Origin: https://strange-domain.com — accepted = possible CSWSH
  (cross-site websocket hijacking) = flag_flow.
- Auth on the upgrade: token only in the query string (leaks into logs/referer), or nothing beyond
  the inherited cookie.
- wss without client-side certificate validation / ws downgrade from wss.

## Per-message authorization
1. Frame without token/session → does the server execute the action? (client-side auth).
2. Another user's token in the identification field (user_id in the message JSON) → action in
   someone else's context = IDOR by frame.
3. Frame signature: sig/hash field in the JSON — is the reuse of an old frame (message replay)
   accepted?

## Injection via frames
- SQL/NoSQL in fields that hit the database (same syntax as the sqli-by-technology doc, but in the
  message JSON).
- Stored XSS: message with a payload echoed to ANOTHER user — the captured response of the RECIPIENT
  proves it (the data appears rendered in their conversation).
- XML/XXE if the message is XML (the soap-xml doc applies).

## Light DoS and robustness (only with authorization)
- Huge message (1MB) — accepted? Controlled flood (10 frames) without disconnection = no rate limit.
- Deeply nested JSON, wrong type, missing field — verbose error with stack = info disclosure.

## Proof
- flag_flow on the HANDSHAKE flow when the flaw is origin/auth-related; on the FRAMES when the flaw
  is message-related (note: direction + content sent + server/recipient response).
- Frames are only captured if the traffic went through the proxy — ask the operator to browse with
  the suite's browser on the screens that use WS in real time.
