package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * The agent's navigate used to force https:// on bare hosts, so pentest targets
 * that are http-only (lab hosts, IPs with a port) failed on every attempt and
 * the model looped. The contract: explicit allowlisted schemes (http, https,
 * ws, wss) are kept as spelled, bare host / host:port default to http, and
 * every other scheme returns null (the caller shows the refusal).
 *
 * <p>file: and ftp: used to be on the allowlist and are deliberately gone now:
 * a prompt-injected page (or model) could point the agent's browser at local
 * files (file:///etc/passwd, file:///C:/Users/…) or exfiltrate via ftp:// -
 * reading local disk is not part of any web mission, so normalizeUrl returns
 * null for both.
 */
public final class AgentBrowserUrlTest {

    public void run() {
        Harness.suite("agent browser URL normalization");

        Harness.test("bare host defaults to http (pentest targets are http-only)", () -> {
            Expect.equal(AgentBrowserController.normalizeUrl("target.local"), "http://target.local",
                    "bare host → http://");
            Expect.equal(AgentBrowserController.normalizeUrl("192.168.1.10:8080/app"), "http://192.168.1.10:8080/app",
                    "IP with port keeps the port");
            Expect.equal(AgentBrowserController.normalizeUrl("localhost:8080"), "http://localhost:8080",
                    "host:port is not parsed as a scheme");
        });

        Harness.test("explicit scheme wins in both directions", () -> {
            Expect.equal(AgentBrowserController.normalizeUrl("https://secure.local"), "https://secure.local",
                    "https spelled by the model is kept");
            Expect.equal(AgentBrowserController.normalizeUrl("HTTP://target.local"), "HTTP://target.local",
                    "uppercase scheme is allowed and kept");
        });

        Harness.test("surrounding whitespace is trimmed", () -> {
            Expect.equal(AgentBrowserController.normalizeUrl("  target.local  "), "http://target.local",
                    "trimmed before prefixing");
        });

        Harness.test("websocket schemes are kept", () -> {
            Expect.equal(AgentBrowserController.normalizeUrl("ws://x"), "ws://x",
                    "ws is on the allowlist");
            Expect.equal(AgentBrowserController.normalizeUrl("WSS://x"), "WSS://x",
                    "wss is on the allowlist in any case");
        });

        Harness.test("file:// is rejected (prompt-injection local read)", () -> {
            Expect.isNull(AgentBrowserController.normalizeUrl("file:///c:/x"),
                    "file drive path returns null");
            Expect.isNull(AgentBrowserController.normalizeUrl("file:///etc/passwd"),
                    "file unix path returns null");
            Expect.isNull(AgentBrowserController.normalizeUrl("file://server/share"),
                    "file UNC path returns null");
            Expect.isNull(AgentBrowserController.normalizeUrl("FILE://x"),
                    "uppercase file: returns null too");
        });

        Harness.test("ftp:// is rejected (out-of-band exfiltration)", () -> {
            Expect.isNull(AgentBrowserController.normalizeUrl("ftp://x"),
                    "ftp returns null");
            Expect.isNull(AgentBrowserController.normalizeUrl("FTPS://x"),
                    "ftps was never allowlisted and returns null");
        });

        Harness.test("dangerous schemes are rejected with null", () -> {
            Expect.isNull(AgentBrowserController.normalizeUrl("javascript:alert(1)"),
                    "javascript: returns null");
            Expect.isNull(AgentBrowserController.normalizeUrl("data:text/html,x"),
                    "data: returns null");
            Expect.isNull(AgentBrowserController.normalizeUrl("vbscript:x"),
                    "any non-allowlisted scheme returns null");
        });
    }
}
