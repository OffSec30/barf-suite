package barfsuite.proxy;

import barfsuite.core.Settings;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.List;

/**
 * What the proxy adds to the TLS pass-through list by itself is for this
 * session only, and only what a user added by hand is stored.
 */
public final class TlsPassThroughSessionTest {

    public void run() {
        Harness.suite("TLS pass through, automatic entries");

        Harness.test("automatic add-on is a preference that starts switched off", () -> {
            TlsPassThrough.clearSessionEntries();
            Settings s = new Settings();
            s.remove(TlsPassThrough.AUTO_ADD_KEY);
            Expect.isFalse(TlsPassThrough.autoAdd(s), "off unless the user switched it on");
            s.setBool(TlsPassThrough.AUTO_ADD_KEY, true);
            Expect.isTrue(TlsPassThrough.autoAdd(s), "and stays as the user set it");
            s.remove(TlsPassThrough.AUTO_ADD_KEY);
        });

        Harness.test("an automatic entry is active for the session but never stored", () -> {
            TlsPassThrough.clearSessionEntries();
            Settings s = new Settings();
            s.remove(TlsPassThrough.LIST_KEY);
            try {
                Expect.isTrue(TlsPassThrough.addForSession(s, "Pinned.example.com:8443"), "added for the session");
                Expect.isFalse(TlsPassThrough.addForSession(s, "pinned.example.com:8443"),
                        "a second automatic add is refused");
                // it matches, like any entry of the list
                Expect.isTrue(TlsPassThrough.matches(TlsPassThrough.entries(s), "pinned.example.com", 8443),
                        "the session entry is active");
                // and it is not in what is stored
                Expect.isFalse(s.get(TlsPassThrough.LIST_KEY, "").contains("Pinned.example.com"),
                        "the stored list does not have it");
                Expect.equal(TlsPassThrough.entries(s), List.of("Pinned.example.com:8443"),
                        "the session entry is all there is");
            } finally { s.remove(TlsPassThrough.LIST_KEY); }
        });

        Harness.test("the proxy's own call is the automatic one; the panel's is stored", () -> {
            TlsPassThrough.clearSessionEntries();
            Settings s = new Settings();
            s.remove(TlsPassThrough.LIST_KEY);
            try {
                // the proxy's own add now names its intent: addAuto is the
                // session-only path, exactly what ProxyServer calls
                Expect.isTrue(ProxyServerAutoAddSim.add(s, "pinned.example.com"), "the proxy's add is automatic");
                Expect.isFalse(s.get(TlsPassThrough.LIST_KEY, "").contains("pinned.example.com"),
                        "and it is not stored");
                // a call from anywhere else is by hand, stored as before
                Expect.isTrue(TlsPassThrough.add(s, "by-hand.example.com"), "a manual add is stored");
                Expect.isTrue(s.get(TlsPassThrough.LIST_KEY, "").contains("by-hand.example.com"),
                        "the stored list has it");
            } finally { s.remove(TlsPassThrough.LIST_KEY); }
        });

        Harness.test("an automatic entry the panel removes is retired at once", () -> {
            TlsPassThrough.clearSessionEntries();
            Settings s = new Settings();
            s.remove(TlsPassThrough.LIST_KEY);
            try {
                TlsPassThrough.addForSession(s, "pinned.example.com:8443");
                Expect.isTrue(TlsPassThrough.matches(TlsPassThrough.entries(s), "pinned.example.com", 8443),
                        "active before");
                // the panel's remove flow sets the whole list, without that entry
                TlsPassThrough.setEntries(s, TlsPassThrough.entries(s).stream()
                        .filter(e -> !e.equalsIgnoreCase("pinned.example.com:8443")).toList());
                Expect.isFalse(TlsPassThrough.matches(TlsPassThrough.entries(s), "pinned.example.com", 8443),
                        "retired with the session entry gone");
            } finally { s.remove(TlsPassThrough.LIST_KEY); }
        });

        Harness.test("setting the list keeps automatic entries out of the store", () -> {
            TlsPassThrough.clearSessionEntries();
            Settings s = new Settings();
            s.remove(TlsPassThrough.LIST_KEY);
            try {
                TlsPassThrough.add(s, "manual.example.com");
                TlsPassThrough.addForSession(s, "auto.example.com");
                // the panel saves back what it shows, automatic entries included
                TlsPassThrough.setEntries(s, TlsPassThrough.entries(s));
                Expect.isTrue(TlsPassThrough.matches(TlsPassThrough.entries(s), "auto.example.com", 443),
                        "the automatic entry stays active");
                Expect.isFalse(s.get(TlsPassThrough.LIST_KEY, "").contains("auto.example.com"),
                        "but is still not stored");
                Expect.isTrue(s.get(TlsPassThrough.LIST_KEY, "").contains("manual.example.com"),
                        "the manual entry is stored as before");
            } finally { s.remove(TlsPassThrough.LIST_KEY); }
        });
    }
}
