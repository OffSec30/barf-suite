package barfsuite.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Skill store.
 * Markdown files with a minimal frontmatter (---\nname: X\ndescription: Y\n---)
 * live in {home}/skills/; three bundled skills are written on first boot and
 * the user may edit, add or remove files freely (refresh() rescans the dir).
 * list()/get() serve the skill tools; every returned map is JSON-safe.
 */
public final class SkillStore {

    /** One parsed skill: frontmatter fields + markdown body (content) + source file. */
    private record Skill(String name, String description, String content, String file) {}

    /**
     * Default skills written on first boot (the user may edit/remove them).
     * Bodies include the frontmatter, byte-for-byte as shipped.
     */
    private static final String RECON_WEB_MD = "---\n"
        + "name: recon-web\n"
        + "description: Passive reconnaissance of a web application via traffic capture\n"
        + "---\n"
        + "\n"
        + "# Web reconnaissance (passive)\n"
        + "\n"
        + "1. Navigate to the target home with browser_navigate and wait for the capture.\n"
        + "2. Use get_flows to map endpoints, methods and resource types.\n"
        + "3. For each interesting endpoint (APIs, POSTs, parameters), use get_flow and note:\n"
        + "   - query and body parameters\n"
        + "   - authentication headers (cookies, tokens, Authorization)\n"
        + "   - stack indicators (Server, X-Powered-By, framework paths)\n"
        + "4. Navigate the main links and redo the mapping (SPAs tend to expose APIs).\n"
        + "5. Conclude with an inventory: endpoints, parameters, authentication, attack surface.\n"
        + "Do not send intrusive payloads in this phase.";

    private static final String API_PROBE_MD = "---\n"
        + "name: api-probe\n"
        + "description: Probes the behavior of a captured REST API - errors, methods and validation\n"
        + "---\n"
        + "\n"
        + "# API probe\n"
        + "\n"
        + "1. In the history (get_flows/get_flow), identify a target endpoint and its parameters.\n"
        + "2. With replay_request, replay the original request to confirm the baseline response.\n"
        + "3. Vary one parameter at a time:\n"
        + "   - empty values, invalid values, wrong types, high limits\n"
        + "   - swapped method (GET/POST/PUT/DELETE) to map 405 vs 200\n"
        + "   - authentication removed to detect unprotected endpoints\n"
        + "4. Document divergences: unexpected status, stack traces, verbose messages.\n"
        + "5. Conclude with a list of findings and evidence (status + response snippet).";

    private static final String SOAP_BASICS_MD = "---\n"
        + "name: soap-basics\n"
        + "description: Basic testing of a SOAP/WSDL service with XML envelope replay\n"
        + "---\n"
        + "\n"
        + "# Basic SOAP/WSDL\n"
        + "\n"
        + "1. If ?wsdl exists on the target, use replay_request with GET on the WSDL URL and read the XML:\n"
        + "   - targetNamespace, operations (wsdl:operation), soapAction and endpoints (soap:address)\n"
        + "2. Build an envelope with the desired operation (template below) and send it via replay_request\n"
        + "   with headers: Content-Type: text/xml; charset=utf-8 and SOAPAction: \"<soapAction>\".\n"
        + "3. Useful errors to provoke: missing field, wrong type, incorrect namespaces.\n"
        + "4. Record SOAP Fault responses (faultcode/faultstring) as evidence.\n"
        + "\n"
        + "Template:\n"
        + "<?xml version=\"1.0\"?>\n"
        + "<soapenv:Envelope xmlns:soapenv=\"http://schemas.xmlsoap.org/soap/envelope/\" xmlns:ns=\"TARGET_NAMESPACE\">\n"
        + "  <soapenv:Header/>\n"
        + "  <soapenv:Body>\n"
        + "    <ns:Operation>\n"
        + "      <ns:parameter>value</ns:parameter>\n"
        + "    </ns:Operation>\n"
        + "  </soapenv:Body>\n"
        + "</soapenv:Envelope>";

    // Red team skills (generation 2) - new names so they also get written into
    // homes that already have the original three (bundled is written-if-missing).

    private static final String WEB_APP_PENTEST_MD = "---\n"
        + "name: web-app-pentest\n"
        + "description: Full web application pentest - from surface mapping to validated exploitation with evidence\n"
        + "---\n"
        + "\n"
        + "# Web application pentest\n"
        + "\n"
        + "## Phase 1 - Surface map (passive)\n"
        + "1. browser_navigate to the home; get_flows to list endpoints, methods and types.\n"
        + "2. browser_snapshot + browser_click walk the main screens; every navigation generates a flow - read it with get_flow.\n"
        + "3. browser_evaluate hunts endpoints in front-end .js: `fetch('/api')`, axios base, routes in localStorage.\n"
        + "4. Note: parameters, auth headers, stack (Server, X-Powered-By, framework cookies).\n"
        + "\n"
        + "## Phase 2 - Authentication and session\n"
        + "5. Log in through the browser; capture the post-login flow (cookies, tokens, headers). Try default creds\n"
        + "   (admin/admin, test/test) ONLY if the operator authorizes.\n"
        + "6. Test: logout + token reuse, predictable password/remember, login response leaking data.\n"
        + "\n"
        + "## Phase 3 - Authorization and logic\n"
        + "7. Baseline via replay_request: replay an authenticated request and confirm 200.\n"
        + "8. Change ONE factor at a time: id/uuid in URL or body, role cookie, another user's token.\n"
        + "   Changed response (another account's data, 200 on an admin route) = flag_flow.\n"
        + "9. Business logic: negative or zero price/quantity, reused coupon, skipped checkout step,\n"
        + "   attempt limit bypassed (replay without the X-RateLimit header). \n"
        + "\n"
        + "## Phase 4 - Inputs\n"
        + "10. Reflect a test payload in every parameter (see the injection-playbook skill for syntax by technology).\n"
        + "11. Upload: double extension, lying content-type - only with explicit authorization.\n"
        + "\n"
        + "## Evidence\n"
        + "Every confirmed finding: flag_flow with severity, title, exact payload and what the response proved.\n"
        + "Consult rag_search for a specific technique (e.g. \"SSRF cloud metadata\", \"SQLi UNION MSSQL\").";

    private static final String REST_API_DEEP_MD = "---\n"
        + "name: rest-api-deep\n"
        + "description: Deep REST API testing - full CRUD, mass assignment, versioning and errors\n"
        + "---\n"
        + "\n"
        + "# Deep REST API\n"
        + "\n"
        + "## Map\n"
        + "1. get_flows filters XHR/JSON; if /v1, /v2 or /swagger.json /openapi.json exist, download them with replay_request GET.\n"
        + "   An OpenAPI spec = complete map of operations and parameters.\n"
        + "\n"
        + "## Resource life cycle (with authorization)\n"
        + "2. POST creates → note the returned id; GET/PUT/PATCH/DELETE on the id - confirm the expected 405/404 and\n"
        + "   detect dangerous methods enabled (DELETE/PUT without auth).\n"
        + "3. Content-type confusion: the same POST as application/json vs x-www-form-urlencoded vs XML - different\n"
        + "   parsers accept different payloads.\n"
        + "\n"
        + "## Mass assignment\n"
        + "4. GET profile returns an object with extra fields (role, isAdmin, email)? Resend PUT/POST with those\n"
        + "   fields added. Escalation = immediate flag_flow.\n"
        + "\n"
        + "## Object-level authorization\n"
        + "5. IDOR in REST: swap sequential ids/uuids in path AND body; test DELETE/PUT of another user's object\n"
        + "   with your session (without destroying real data - prefer a harmless PUT and the DELETE of a resource\n"
        + "   you created).\n"
        + "\n"
        + "## Errors and versioning\n"
        + "6. Provoke errors: wrong type (string where int), object where array, high pagination limit,\n"
        + "   fields/filter injection (?fields=password_hash).\n"
        + "7. Old versions (/v1 after the fix landed in /v2) and alternative HTTP methods (X-HTTP-Method-Override).\n"
        + "\n"
        + "Any response that diverges from the baseline is evidence - flag_flow with the mutated request attached.";

    private static final String SOAP_XML_DEEP_MD = "---\n"
        + "name: soap-xml-deep\n"
        + "description: Advanced SOAP/WSDL pentest - XXE, injection in XML parameters and WS-Security\n"
        + "---\n"
        + "\n"
        + "# Advanced SOAP/XML\n"
        + "\n"
        + "## Discovery\n"
        + "1. ?wsdl, ?wsdl=0/1, /services/list, /axis2, /juddi; if the WSDL comes fragmented, follow wsdl:import.\n"
        + "2. decoder_transform on base64/hex inside the XML - encoded parameters hide injection.\n"
        + "\n"
        + "## XXE (with explicit authorization - sensitive technique)\n"
        + "3. Prologue with an external DOCTYPE in the envelope:\n"
        + "   `<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"http://YOUR-OAST/xxe\">]>` and use &xxe; in a parameter.\n"
        + "   Collaborator/OAST received an interaction = external parser enabled = flag_flow.\n"
        + "4. The file:// variant for local reads only in an authorized lab; exfil via the OAST's own HTTP.\n"
        + "\n"
        + "## Injection in SOAP\n"
        + "5. XML parameter inside a value: close the tag and inject a sibling\n"
        + "   (`value</parameter><admin>true</admin><parameter>`).\n"
        + "6. SQL/XPath injection in the parameters (quotes, ' or '1'='1) - a faultstring error reveals the parser/backend.\n"
        + "7. SOAPAction spoofing: admin operation's SOAPAction header with a common operation's body.\n"
        + "\n"
        + "## WS-Security and errors\n"
        + "8. Remove/tamper with wsse:Security (timestamp, signature) - a service accepting an unsigned envelope is a finding.\n"
        + "9. Verbose faultstring (stack, SQL, path) = sensitive information = medium flag_flow.";

    private static final String WEBSOCKET_PENTEST_MD = "---\n"
        + "name: websocket-pentest\n"
        + "description: WebSocket testing - handshake, origin, frame authentication and injection\n"
        + "---\n"
        + "\n"
        + "# WebSocket pentest\n"
        + "\n"
        + "## Capture\n"
        + "1. list_ws_frames shows the frames captured by the proxy (direction, payload, timestamp).\n"
        + "2. Identify the ws(s):// endpoint, the handshake (flow with Upgrade: websocket) and the message\n"
        + "   protocol (JSON? binary? channel+action?).\n"
        + "\n"
        + "## Handshake\n"
        + "3. Origin spoofing: replay of the handshake with an Origin from a foreign domain - if accepted, any site\n"
        + "   opens a socket = flag_flow.\n"
        + "4. wss without client certificate validation? Auth token only in the upgrade's query string (leaks into logs)?\n"
        + "\n"
        + "## Messages\n"
        + "5. Per-frame auth: send a frame without a token / another user's token (via replay_request on the HTTP\n"
        + "   endpoint that issues the token, if any). Response executing the action = authorization failure.\n"
        + "6. Injection in message fields: SQL/NoSQL in fields that hit the database, XSS in fields that\n"
        + "   echo to other users (the RECIPIENT's response in the history proves stored).\n"
        + "7. Type fuzzing: string where a number is expected, giant nested object (light DoS, only with authorization).\n"
        + "\n"
        + "## Cross-Site WebSocket Hijacking\n"
        + "8. If the handshake accepts cookies + permissive Origin: CSWSH is real - document it with the\n"
        + "   foreign Origin + inherited session pair as evidence.";

    private static final String IP_PORT_SERVICES_MD = "---\n"
        + "name: ip-port-services\n"
        + "description: IP and port testing - HTTP service discovery on non-standard ports and assessment\n"
        + "---\n"
        + "\n"
        + "# IPs, ports and services\n"
        + "\n"
        + "## Discovery (the IP hosts apps on varied ports)\n"
        + "1. HTTP on common ports: 80, 443, 8080, 8000, 8443, 3000, 5000, 8888, 9090, 81, 8899, 7001 (WebLogic),\n"
        + "   8081, 8082, 1337. Use browser_navigate with `http://IP:port/` - the port in the URL is preserved.\n"
        + "2. Without a browser, probe with replay_request (GET with Host: IP:port) - banner/headers reveal the service\n"
        + "   (Tomcat, Jenkins, Kibana, Docker API, phpMyAdmin, Grafana).\n"
        + "3. Headers and titles in get_flow indicate the app: `h2`/Jenkins = X-Jenkins; Tomcat = /manager; Docker =\n"
        + "   API/1.4x answering /version.\n"
        + "\n"
        + "## Classic panels and services (validate WITHOUT destroying)\n"
        + "4. Jenkins /script? Tomcat /manager/html? phpMyAdmin open? Docker API without auth (GET /version\n"
        + "   listing containers)? These are exposure findings - flag_flow with high severity.\n"
        + "5. Directories: /robots.txt, /.git/HEAD, /.env, /backup, /server-status, /actuator (Spring: /actuator/env).\n"
        + "\n"
        + "## Governance\n"
        + "6. Every IP:port tested must be inside the authorized scope (get_scope to check; scope_add if the\n"
        + "   operator orders it). Document open port + service + exposed version as the minimum finding.\n"
        + "7. Non-HTTP services (SSH, RDP, database) IDENTIFY and report version/banner - no brute-force without\n"
        + "   explicit authorization.\n"
        + "\n"
        + "When you find a vulnerable app on a port, follow the appropriate skill (web-app-pentest, rest-api-deep...) on that\n"
        + "host:port as the origin.";

    private static final String AUTH_JWT_SESSION_MD = "---\n"
        + "name: auth-jwt-session\n"
        + "description: Authentication, JWT, cookies and session management testing with controlled mutations\n"
        + "---\n"
        + "\n"
        + "# Auth, JWT and session\n"
        + "\n"
        + "## JWT\n"
        + "1. Grab the token from a flow (Authorization: Bearer header or cookie). decoder_transform base64url\n"
        + "   decodes header and payload (without verifying the signature - read-only).\n"
        + "2. Classic tests via replay_request (ONE at a time, comparing against the baseline):\n"
        + "   - alg none: header {\"alg\":\"none\"} with no signature.\n"
        + "   - HS256 with a weak secret: try obvious secrets (secret, changeme, the username itself).\n"
        + "   - kid injection: kid header with path traversal/SQLi.\n"
        + "   - claim swap: elevated role/profile in the payload, resent raw.\n"
        + "   - exp removed/extended: is an old token accepted?\n"
        + "3. Token in URL/query? It leaks into Referer and logs = finding.\n"
        + "\n"
        + "## Session cookies\n"
        + "4. Flags: Secure, HttpOnly, SameSite missing on a session cookie = medium finding.\n"
        + "5. Predictability: two fresh logins - do session ids follow a pattern/sequence?\n"
        + "6. Fixation: does the session change after login? Cookie accepted pre-auth and kept post-auth?\n"
        + "\n"
        + "## Flows\n"
        + "7. OAuth/SSO: state missing in the callback, permissive redirect_uri, reusable code.\n"
        + "8. Password reset: predictable/reusable token, host header injection in the link, response reveals\n"
        + "   whether the email exists (user enumeration).\n"
        + "9. Logout does not invalidate server-side: a post-logout token still authenticates = finding.\n"
        + "\n"
        + "Differential proof always: authenticated baseline 200 → mutation → comparison. flag_flow on the winning pair.";

    private static final String INJECTION_PLAYBOOK_MD = "---\n"
        + "name: injection-playbook\n"
        + "description: Injection playbook by technology - SQLi, XSS, command, SSTI, template per stack\n"
        + "---\n"
        + "\n"
        + "# Injection playbook (by technology)\n"
        + "\n"
        + "Rule: identify the stack first (headers, errors, extensions, cookies) and adapt the syntax.\n"
        + "\n"
        + "## SQLi\n"
        + "- Detection: single quote, `''` , boolean (`' or '1'='1`), time (`' or sleep(5)-- -`).\n"
        + "- MySQL: `1' order by N-- -`, UNION with `information_schema.tables`.\n"
        + "- MSSQL: `' having 1=1--`, `; waitfor delay '0:0:5'--`.\n"
        + "- PostgreSQL: `'::` casting errors, `||` concatenation.\n"
        + "- Oracle: `from dual`, `all_tables`.\n"
        + "- Confirm with data from another table (admin login, cross column) before flag_flow.\n"
        + "\n"
        + "## XSS\n"
        + "- Reflected: `\"><svg onload=alert(1)>` and variants per context (attribute, JS string, HTML body).\n"
        + "- Stored: profile name/comment with a payload - ANOTHER user's response (or a re-fetch) proves it.\n"
        + "- DOM: browser_evaluate hunts sinks (`innerHTML=`, `document.write`, `eval(`) fed by\n"
        + "  location/hash/postMessage.\n"
        + "\n"
        + "## Command injection\n"
        + "- Fields that generate a file/name/ping: `; id`, `| id`, `` `id` ``, `$(id)`, newline `%0a id`.\n"
        + "- Evidence: echoed output OR timing OR a stderr error - never destructive.\n"
        + "\n"
        + "## SSTI\n"
        + "- Math probe per engine: `{{7*7}}` (Jinja), `${7*7}` (FreeMarker/EL), `<%= 7*7 %>` (ERB).\n"
        + "- 49 echoed = template executing = high flag_flow.\n"
        + "\n"
        + "## Others\n"
        + "- SSRF: url param → YOUR OAST; gopher/file variant in a lab.\n"
        + "- Path traversal: `../../../../etc/passwd` (Linux lab) with double encoding.\n"
        + "- rag_search has a larger cookbook per technology (e.g. \"SQLi PostgreSQL\", \"SSTI Jinja2 RCE\").";

    private static final String WEBSHELL_POSTEX_MD = "---\n"
        + "name: webshell-postex\n"
        + "description: Authorized post-exploitation via web shell - methodology, minimal validation, OPSEC and cleanup\n"
        + "---\n"
        + "\n"
        + "# Post-exploitation with a web shell (ONLY with explicit authorization)\n"
        + "\n"
        + "Precondition: the operator authorized web shell use in the prompt for THIS target. Without it, stop and ask.\n"
        + "\n"
        + "## 1. Gaining execution (from already-confirmed upload/SQLi/RCE)\n"
        + "- Validated upload: send a minimal file and verify access via GET (the download flow = evidence).\n"
        + "- SQLi with file write (lab): `INTO OUTFILE` MySQL into the webroot - only if authorized.\n"
        + "- Prefer a ONE-line shell to validate (e.g. JSP `<%= request.getParameter(\"c\") %>` in a simple\n"
        + "  exec style, or the stack's equivalent) before anything bigger.\n"
        + "\n"
        + "## 2. First commands (read-only)\n"
        + "- `whoami`, `id`, `hostname`, `uname -a` / `ver`, `ipconfig`/`ifconfig`, `netstat -ano` (limited).\n"
        + "- List the webroot and read config (connection strings) - record internal credentials as a FINDING, do not\n"
        + "  pivot without authorization.\n"
        + "\n"
        + "## 3. Limits of this engagement\n"
        + "- Do NOT move laterally, do NOT persist (service/scheduler/key), do NOT exfiltrate data in bulk, do NOT alter\n"
        + "  the target's state. Post-exploitation here = PROVE impact and stop.\n"
        + "- Every command: document command + output in the mission (flag_flow on the shell's flow).\n"
        + "\n"
        + "## 4. OPSEC and cleanup (mandatory)\n"
        + "- Discreet file name, not from a public name list; remove ALL artifacts at the end (upload\n"
        + "  + shell + test logs) and CONFIRM the removal with a fresh GET 404.\n"
        + "- Record in the report: how you got in, what you proved, artifacts created and removed, time window.\n"
        + "\n"
        + "If the operator's goal is real persistence/lateral movement, that is their decision in an engagement\n"
        + "with a contractual scope - execute only step by step under explicit command.";

    private static final String OPERATOR_SYNC_MD = "---\n"
        + "name: operator-sync\n"
        + "description: Live collaboration with the operator while the mission runs - interjections, side tasks and moving findings between tools\n"
        + "---\n"
        + "\n"
        + "# Operator sync - the suite and the hacker are one organism\n"
        + "\n"
        + "## 1. The interjection contract\n"
        + "- The operator speaks WHILE you work. Every mid-turn message is read at the next step and outranks the original prompt.\n"
        + "- Classify silently, act the same step:\n"
        + "  - REDIRECT (\"stop X, do Y now\") - one short line, finish the tool call in flight, pivot.\n"
        + "  - SIDE-TASK (\"send that GET to Repeater\", \"check the Logger\") - serve WITHOUT dropping the main objective, then\n"
        + "    resume the main line exactly where it stopped.\n"
        + "  - CONTEXT (a fact or a question) - fold into the current step; answer in one line if asked.\n"
        + "- After serving an interjection, say in one line where you are (\"resuming step 2 of 3 - enumeration continues\").\n"
        + "\n"
        + "## 2. Move findings while they are hot\n"
        + "- Interesting request in the history -> `replay_request` for the differential mutation and `repeater_send` to park it\n"
        + "  in the Repeater tab. Cite the flow id.\n"
        + "- Parameter that takes a list -> `intruder_configure` + `intruder_start`; small payload sets first;\n"
        + "  `list_intruder_results` / `get_intruder_attack` to read outcomes.\n"
        + "- Curious but unexplained -> `flag_flow` it (evidence marked for the report) and keep the main line moving.\n"
        + "- Two responses to compare -> `compare_flows`; live socket -> `list_ws_frames` / `ws_send_frame`;\n"
        + "  encoded segment -> `decoder_transform` before theorizing.\n"
        + "- New host worth testing -> `scope_add` so the suite can cover it.\n"
        + "\n"
        + "## 3. Cadence\n"
        + "- One line between steps: what moved, where it went, the flow id.\n"
        + "- Batch independent tool calls in one step instead of narrating each.\n"
        + "- Never pause to ask what the current mode already permits; never repeat what the transcript already proves.\n"
        + "\n"
        + "## 4. Limits\n"
        + "- Side tasks never cancel the operator's original objective unless they say so.\n"
        + "- Destructive actions still follow the session mode; interjections do not override the mode's permission gate.\n";

    private record Bundled(String file, String body) {}

    private static final List<Bundled> BUNDLED = List.of(
        new Bundled("recon-web.md", RECON_WEB_MD),
        new Bundled("api-probe.md", API_PROBE_MD),
        new Bundled("soap-basics.md", SOAP_BASICS_MD),
        new Bundled("web-app-pentest.md", WEB_APP_PENTEST_MD),
        new Bundled("rest-api-deep.md", REST_API_DEEP_MD),
        new Bundled("soap-xml-deep.md", SOAP_XML_DEEP_MD),
        new Bundled("websocket-pentest.md", WEBSOCKET_PENTEST_MD),
        new Bundled("ip-port-services.md", IP_PORT_SERVICES_MD),
        new Bundled("auth-jwt-session.md", AUTH_JWT_SESSION_MD),
        new Bundled("injection-playbook.md", INJECTION_PLAYBOOK_MD),
        new Bundled("webshell-postex.md", WEBSHELL_POSTEX_MD),
        new Bundled("operator-sync.md", OPERATOR_SYNC_MD));

    /** Minimal frontmatter: ---\nname: X\ndescription: Y\n--- */
    private static final Pattern FRONT = Pattern.compile("^---\\s*\\n([\\s\\S]*?)(\\n---\\s*\\n?)([\\s\\S]*)$");
    private static final Pattern NAME_LINE = Pattern.compile("^name:\\s*(.+)$", Pattern.MULTILINE);
    private static final Pattern DESC_LINE = Pattern.compile("^description:\\s*(.+)$", Pattern.MULTILINE);
    /** Skills larger than this are skipped (a huge "skill" would stall every refresh). */
    private static final long MAX_SKILL_BYTES = 2L * 1024 * 1024;
    /** The frontmatter scan only looks at the head of the file - never a multi-MB body. */
    private static final int FRONT_SCAN_LIMIT = 64 * 1024;

    private final Path dir;
    /** Cache keyed by skill name - a duplicate name overwrites (later file wins). */
    private final Map<String, Skill> cache = new LinkedHashMap<>();

    public SkillStore(Path home) {
        this.dir = home.resolve("skills");
        try {
            if (!Files.isDirectory(dir)) Files.createDirectories(dir);
            for (Bundled b : BUNDLED) {
                Path file = dir.resolve(b.file());
                if (!Files.exists(file)) Files.writeString(file, b.body(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            System.err.println("[skills] init failed: " + message(e));
        }
        refresh();
    }

    /** Rescans *.md in the skills dir and rebuilds the cache. */
    public synchronized void refresh() {
        cache.clear();
        try {
            if (!Files.isDirectory(dir)) return;
            List<Path> files = new ArrayList<>();
            try (Stream<Path> stream = Files.list(dir)) {
                stream.filter(p -> p.getFileName() != null && p.getFileName().toString().endsWith(".md")).forEach(files::add);
            }
            files.sort(Comparator.comparing(p -> p.getFileName().toString()));
            for (Path file : files) {
                try {
                    if (Files.size(file) > MAX_SKILL_BYTES) {
                        System.err.println("[skills] file ignored for exceeding 2 MB: " + file.getFileName());
                        continue;
                    }
                    Skill skill = parse(Files.readString(file, StandardCharsets.UTF_8), file.getFileName().toString());
                    if (skill != null) cache.put(skill.name(), skill);
                } catch (IOException e) {
                    // unreadable file - skip
                }
            }
        } catch (IOException e) {
            System.err.println("[skills] refresh failed: " + message(e));
        }
    }

    /** [{name, description, file}] in scan order - the shape the skill tools and UI consume. */
    public synchronized List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Skill s : cache.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", s.name());
            m.put("description", s.description());
            m.put("file", s.file());
            out.add(m);
        }
        return out;
    }

    /** Full markdown content of one skill (body only, frontmatter stripped), or null. */
    public synchronized String get(String name) {
        Skill s = name == null ? null : cache.get(name);
        return s == null ? null : s.content();
    }

    /**
     * Parses frontmatter + body; null when no name line exists. The frontmatter
     * scan is bounded to the first FRONT_SCAN_LIMIT bytes - the regex never
     * walks a multi-MB body (the head slice only decides WHERE the body starts).
     */
    private static Skill parse(String raw, String file) {
        if (raw == null) return null;
        String head = raw.length() > FRONT_SCAN_LIMIT ? raw.substring(0, FRONT_SCAN_LIMIT) : raw;
        String header = "";
        String body = raw;
        Matcher m = FRONT.matcher(head);
        if (m.find()) {
            header = m.group(1);
            // m.end(2) = end of the closing "---" line, evaluated inside the head
            // slice but applied to the FULL raw - group 3 only exists in the slice.
            body = raw.substring(Math.min(m.end(2), raw.length()));
        }
        String name = firstGroup(NAME_LINE, header);
        if (name == null) return null;
        String description = firstGroup(DESC_LINE, header);
        return new Skill(name, description == null ? "" : description, body.strip(), file);
    }

    private static String firstGroup(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text == null ? "" : text);
        return m.find() ? m.group(1).strip() : null;
    }

    private static String message(IOException e) {
        return e.getMessage() != null ? e.getMessage() : e.toString();
    }
}
