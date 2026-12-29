package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * The tab list the agent browser syncs from /json/list: only page targets
 * count (an extension, a service worker or the browser target cannot be
 * attached to the way a tab can), a target without a debugging socket is
 * passed over, a target id appears once, and the browser's own order is kept -
 * the order the tab index the tools name reads in. A body that does not parse
 * is read as every tab having closed.
 */
public final class AgentBrowserTabsTest {

    public void run() {
        Harness.suite("agent browser tab list parsing");

        Harness.test("only pages are kept, extensions and workers are not", () -> {
            var pages = AgentBrowserController.parseTargets("""
                    [{"type":"page","id":"t1","webSocketDebuggerUrl":"ws://127.0.0.1:1/devtools/page/t1",
                      "url":"http://target.local/login","title":"Login"},
                     {"type":"service_worker","id":"w1","webSocketDebuggerUrl":"ws://127.0.0.1:1/devtools/worker/w1",
                      "url":"http://target.local/sw.js","title":""},
                     {"type":"background_page","id":"e1","webSocketDebuggerUrl":"ws://127.0.0.1:1/devtools/page/e1",
                      "url":"chrome-extension://abc/bg.html","title":"Ext"},
                     {"type":"browser","id":"b1"},
                     {"type":"iframe","id":"i1","webSocketDebuggerUrl":"ws://127.0.0.1:1/devtools/page/i1",
                      "url":"http://target.local/frame","title":"Frame"}]
                    """);
            Expect.equal(pages.size(), 1, "one page among five targets");
            Expect.isTrue(pages.containsKey("t1"), "the page's target id");
            Expect.equal(pages.get("t1")[0], "ws://127.0.0.1:1/devtools/page/t1", "its socket");
            Expect.equal(pages.get("t1")[1], "http://target.local/login", "its address");
            Expect.equal(pages.get("t1")[2], "Login", "its title");
        });

        Harness.test("order follows the browser's listing", () -> {
            var pages = AgentBrowserController.parseTargets("""
                    [{"type":"page","id":"z9","webSocketDebuggerUrl":"ws://x/z9","url":"http://a/","title":"a"},
                     {"type":"page","id":"a1","webSocketDebuggerUrl":"ws://x/a1","url":"http://b/","title":"b"},
                     {"type":"page","id":"m5","webSocketDebuggerUrl":"ws://x/m5","url":"http://c/","title":"c"}]
                    """);
            Expect.equal(String.join(",", pages.keySet()), "z9,a1,m5", "listed order, not sorted");
        });

        Harness.test("a closed tab is gone from the next listing", () -> {
            var before = AgentBrowserController.parseTargets("""
                    [{"type":"page","id":"keep","webSocketDebuggerUrl":"ws://x/keep","url":"http://a/","title":"a"},
                     {"type":"page","id":"gone","webSocketDebuggerUrl":"ws://x/gone","url":"http://b/","title":"b"}]
                    """);
            Expect.equal(before.size(), 2, "two tabs open");
            var after = AgentBrowserController.parseTargets("""
                    [{"type":"page","id":"keep","webSocketDebuggerUrl":"ws://x/keep","url":"http://a/","title":"a"}]
                    """);
            Expect.isFalse(after.containsKey("gone"), "the closed tab's id no longer listed");
            Expect.equal(after.get("keep")[1], "http://a/", "the surviving tab still there");
        });

        Harness.test("a target id is one tab even if the browser names it twice", () -> {
            var pages = AgentBrowserController.parseTargets("""
                    [{"type":"page","id":"d1","webSocketDebuggerUrl":"ws://x/d1","url":"http://old/","title":"old"},
                     {"type":"page","id":"d1","webSocketDebuggerUrl":"ws://x/d1","url":"http://new/","title":"new"}]
                    """);
            Expect.equal(pages.size(), 1, "one entry");
            Expect.equal(pages.get("d1")[1], "http://new/", "the last listing wins");
        });

        Harness.test("a page without a debugging socket cannot be attached to and is passed over", () -> {
            var pages = AgentBrowserController.parseTargets("""
                    [{"type":"page","id":"nosock","url":"http://a/","title":"a"}]
                    """);
            Expect.isTrue(pages.isEmpty(), "nothing to connect to");
        });

        Harness.test("a body that does not parse reads as every tab closed", () -> {
            Expect.isTrue(AgentBrowserController.parseTargets("not json").isEmpty(), "garbage");
            Expect.isTrue(AgentBrowserController.parseTargets("[]").isEmpty(), "no targets");
            Expect.isTrue(AgentBrowserController.parseTargets("").isEmpty(), "nothing at all");
        });
    }
}
