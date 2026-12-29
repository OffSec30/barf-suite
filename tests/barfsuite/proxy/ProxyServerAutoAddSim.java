package barfsuite.proxy;

import barfsuite.core.Settings;

/**
 * Stands in for the proxy's own automatic add in the tests. The proxy calls
 * {@link TlsPassThrough#addAuto} on TLS negotiation failure - session-only,
 * never persisted - and this sim mirrors that exact call.
 */
final class ProxyServerAutoAddSim {

    private ProxyServerAutoAddSim() {}

    static boolean add(Settings s, String entry) {
        return TlsPassThrough.addAuto(s, entry);
    }
}
