#!/usr/bin/env bash
# End-to-end check of a built BarfSuite.app on a Mac, as the release workflow
# runs it: the app starts with a new project, the proxy carries HTTP and HTTPS,
# a scan through the REST API crawls with the browser and finds a reflected XSS
# in a small local target, and when the app is killed the engine and every
# browser it started go with it.
#
# It turns on the REST API (loopback, no key) in this user's settings, so it is
# meant for a throwaway machine such as a CI runner. The target and the REST API
# each take a free port picked when the test starts; the proxy keeps the app's
# default 8080, so that port must be free. Usage:
#   tools/smoke-test-macos.sh [path/to/BarfSuite.app]
set -euo pipefail
DIR="$(cd "$(dirname "$0")/.." && pwd)"
APP="${1:-$DIR/build/mac/BarfSuite.app}"
JAVA="$APP/Contents/runtime/Contents/Home/bin/java"
WORK="$(mktemp -d)"
APP_PID=""; TARGET_PID=""
cleanup() {
    [ -n "$APP_PID" ] && kill -9 "$APP_PID" 2>/dev/null || true
    [ -n "$TARGET_PID" ] && kill "$TARGET_PID" 2>/dev/null || true
    rm -rf "$WORK"
}
trap cleanup EXIT
fail() { echo "FAIL: $*" >&2; exit 1; }
ok() { echo "ok   $*"; }

# The proxy listens on the app's default port, so nothing else may hold it:
# if another process does, the test below would drive that process instead
# of the app and could pass against a foreign server.
if lsof -nP -iTCP:8080 -sTCP:LISTEN >/dev/null 2>&1; then
    fail "port 8080 is already in use; the test drives the app's proxy on its default port, which must be free"
fi

[ -x "$APP/Contents/MacOS/BarfSuite" ] || fail "no app at $APP"
codesign --verify --deep --strict "$APP" && ok "signature verifies"
"$APP/Contents/app/browser/chrome-mac/Chromium.app/Contents/MacOS/Chromium" --version | grep -q Chromium && ok "bundled browser runs"
"$APP/Contents/app/browser/chromedriver" --version | grep -q ChromeDriver && ok "bundled driver runs"

# A target with a reflected parameter and a link only JavaScript creates.
cat > "$WORK/target.py" <<'EOF'
import http.server, sys, urllib.parse
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        u = urllib.parse.urlparse(self.path)
        q = urllib.parse.parse_qs(u.query).get('q', [''])[0]
        if u.path == '/':
            body = ('<html><body><a href="/search?q=hello">search</a><div id="x"></div>'
                    '<script>var a=document.createElement("a");a.href="/js-only-page";a.textContent="js";'
                    'document.getElementById("x").appendChild(a);</script></body></html>')
        elif u.path == '/search':
            body = '<html><body>Results for: ' + q + '</body></html>'
        elif u.path == '/js-only-page':
            body = '<html><body>reached by script</body></html>'
        else:
            self.send_response(404); self.end_headers(); return
        self.send_response(200); self.send_header('Content-Type', 'text/html'); self.end_headers()
        self.wfile.write(body.encode())
    def log_message(self, *a):
        with open(sys.argv[1], 'a') as f: f.write(getattr(self, 'path', '') + '\n')
srv = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H)
with open(sys.argv[2], 'w') as f: f.write(str(srv.server_address[1]))
srv.serve_forever()
EOF
python3 "$WORK/target.py" "$WORK/target.log" "$WORK/target.port" &
TARGET_PID=$!
for _ in $(seq 1 60); do [ -s "$WORK/target.port" ] && break; sleep 1; done
[ -s "$WORK/target.port" ] || fail "the test target did not start"
TARGET_PORT="$(cat "$WORK/target.port")"
for _ in $(seq 1 60); do curl -fs -o /dev/null "http://127.0.0.1:$TARGET_PORT/" && break; sleep 1; done
curl -fs -o /dev/null "http://127.0.0.1:$TARGET_PORT/" || fail "the test target did not start"

# The REST port is the rest.url setting, so the app takes whatever free port
# the test picked; no fixed port to collide with.
REST_PORT="$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()')"

cat > "$WORK/Prefs.java" <<'EOF'
public class Prefs { public static void main(String[] a) throws Exception {
    var p = java.util.prefs.Preferences.userRoot().node("barfsuite.v1");
    p.put("rest.running", "true"); p.put("rest.noKey", "true");
    p.put("rest.url", "http://127.0.0.1:" + a[0]); p.flush(); } }
EOF
"$JAVA" "$WORK/Prefs.java" "$REST_PORT"

# A project on the command line skips the startup dialog.
"$APP/Contents/MacOS/BarfSuite" "$WORK/smoke.bsuite" >"$WORK/app.log" 2>&1 &
APP_PID=$!
REST="http://127.0.0.1:$REST_PORT/v0.1"
for _ in $(seq 1 90); do curl -fs "$REST/" >/dev/null 2>&1 && break; sleep 2; done
curl -fs "$REST/" >/dev/null || { cat "$WORK/app.log"; fail "the app did not start its REST API"; }
ok "app started (pid $APP_PID)"

# The REST API answers before the window is built, and the proxy listener
# starts with the window, so wait for it rather than assume it is there.
via=""
for _ in $(seq 1 60); do
    via="$(curl -s -o /dev/null -w '%{http_code}' -x http://127.0.0.1:8080 "http://127.0.0.1:$TARGET_PORT/" || true)"
    [ "$via" = 200 ] && break
    sleep 1
done
if [ "$via" != 200 ]; then
    echo "--- the app's own output"; cat "$WORK/app.log" || true
    echo "--- listening ports"; lsof -nP -iTCP -sTCP:LISTEN 2>/dev/null || true
    fail "HTTP through the proxy (last answer: ${via:-none})"
fi
ok "HTTP through the proxy"
curl -fs -x http://127.0.0.1:8080 http://barfsuite/cert/der -o "$WORK/ca.der"
openssl x509 -inform der -in "$WORK/ca.der" -out "$WORK/ca.pem"
[ "$(curl -s -o /dev/null -w '%{http_code}' --cacert "$WORK/ca.pem" -x http://127.0.0.1:8080 https://example.com/)" = 200 ] \
    || fail "HTTPS through the proxy, trusting its CA"
ok "HTTPS through the proxy, trusting its CA"
curl -fs "$REST/history?limit=50" | grep -q 'https://example.com/' || fail "history holds the HTTPS request"
ok "history holds the requests"

curl -fs -X POST "$REST/scan" -d "{\"urls\":[\"http://127.0.0.1:$TARGET_PORT/\"],\"audit\":true}" -o /dev/null
status=""
for _ in $(seq 1 120); do
    status="$(curl -fs "$REST/scan/1" || true)"
    case "$status" in *'"succeeded"'*|*'"failed"'*) break ;; esac
    sleep 5
done
case "$status" in *'"succeeded"'*) ok "scan finished" ;; *) fail "scan did not finish: ${status:0:300}" ;; esac
curl -fs "$REST/issues" | grep -q 'Cross Site Scripting' || fail "the reflected XSS was not reported"
ok "reflected XSS found"
grep -q '^/js-only-page' "$WORK/target.log" || fail "the browser crawl did not reach the page only script links to"
ok "browser crawl reached the script-only page"

ENGINE="$(pgrep -f "$HOME/.barfsuite/engine/zap-" || true)"
[ -n "$ENGINE" ] || fail "no engine process found"
kill -9 "$APP_PID"; APP_PID=""
for _ in $(seq 1 30); do
    left="$(pgrep -f "$HOME/.barfsuite/engine/zap-|BarfSuite.app/Contents/app/browser" || true)"
    [ -z "$left" ] && break
    sleep 1
done
[ -z "$left" ] || { ps -o pid,command -p $left; fail "processes outlived the app"; }
ok "engine and browsers ended with the app"
echo "smoke test passed"
