package barfsuite.proxy;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The pump that minds the built-in browser's new tabs, fed synthetic CDP
 * messages in memory: a page target opening on the browser's own new-tab page
 * is attached and sent to the start page, the same tab is not sent again while
 * it stays there, a page that is not the new-tab page (and anything that is
 * not a page) is left alone, a closed tab's state goes with it, and the
 * attach's answer is what sends the navigation - over the session the attach
 * made, after which the session is let go.
 */
public final class NewTabPagePumpTest {

    private static final String START_PAGE = "http://barfsuite/";

    /** Writes the way the browser's channel does: every message ends with a zero byte; every frame is kept. */
    private static final class CapturedOut extends OutputStream {
        final List<String> frames = new ArrayList<>();
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();

        @Override public synchronized void write(int b) {
            if (b != 0) { buf.write(b); return; }
            frames.add(buf.toString(StandardCharsets.UTF_8));
            buf.reset();
        }
    }

    private static NewTabPage.Source from(String... messages) {
        Iterator<String> it = List.of(messages).iterator();
        return () -> it.hasNext() ? it.next() : null;
    }

    private static String created(String id, String type, String url) {
        return "{\"method\":\"Target.targetCreated\",\"params\":{\"targetInfo\":{\"type\":\"" + type
                + "\",\"targetId\":\"" + id + "\",\"url\":\"" + url + "\",\"title\":\"\"}}}";
    }

    private static String destroyed(String id) {
        return "{\"method\":\"Target.targetDestroyed\",\"params\":{\"targetId\":\"" + id + "\"}}";
    }

    /** Runs the pump over the messages and returns what it wrote to the browser. */
    private static List<String> pumped(NewTabPage.Live mine, String... messages) {
        CapturedOut out = new CapturedOut();
        mine.to = out;
        NewTabPage.Live before = NewTabPage.live;
        NewTabPage.live = mine;
        try {
            NewTabPage.pump(mine, out, from(messages), START_PAGE);
        } catch (IOException e) {
            throw new RuntimeException(e);
        } finally {
            NewTabPage.live = before;
        }
        return out.frames;
    }

    /** The id of the one attach request the pump sent. */
    private static int attachRequestId(List<String> frames) {
        for (String f : frames) {
            if (!f.contains("Target.attachToTarget")) continue;
            Matcher m = Pattern.compile("\"id\":(\\d+)").matcher(f);
            if (m.find()) return Integer.parseInt(m.group(1));
        }
        throw new AssertionError("no attach request found in " + frames);
    }

    public void run() {
        Harness.suite("new-tab page pump");

        Harness.test("every new tab is told of first", () -> {
            List<String> frames = pumped(new NewTabPage.Live());
            Expect.equal(frames.size(), 1, "only the discovery request so far");
            Expect.isTrue(frames.get(0).contains("Target.setDiscoverTargets"), "asked for every target");
        });

        Harness.test("a tab on the browser's own new-tab page is attached and sent to the start page", () -> {
            NewTabPage.Live mine = new NewTabPage.Live();
            List<String> frames = pumped(mine, created("tab1", "page", "chrome://newtab/"));
            Expect.isTrue(frames.stream().anyMatch(f -> f.contains("Target.attachToTarget") && f.contains("tab1")),
                    "the tab is attached: " + frames);
            Expect.isTrue(mine.pages.get("tab1").equals("chrome://newtab/"), "and remembered with its address");
            // The attach's answer is what sends the navigation, over the session it made.
            int id = attachRequestId(frames);
            List<String> all = pumped(mine,
                    created("tab1", "page", "chrome://newtab/"),
                    "{\"id\":" + id + ",\"result\":{\"sessionId\":\"s1\"}}");
            String navigate = all.stream().filter(f -> f.contains("Page.navigate")).findFirst().orElse("");
            Expect.isTrue(navigate.contains("\"sessionId\":\"s1\""), "over the attach's session");
            Expect.isTrue(navigate.contains(START_PAGE), "to the start page");
            Expect.isTrue(all.stream().anyMatch(f -> f.contains("Target.detachFromTarget") && f.contains("s1")),
                    "and the session is let go");
        });

        Harness.test("the same tab is not sent again while it stays on the new-tab page", () -> {
            NewTabPage.Live mine = new NewTabPage.Live();
            List<String> frames = pumped(mine,
                    created("tab1", "page", "chrome://newtab/"),
                    created("tab1", "page", "chrome://newtab/"),
                    created("tab1", "page", "chrome://newtab/"));
            long attaches = frames.stream().filter(f -> f.contains("Target.attachToTarget")).count();
            Expect.equal(attaches, 1L, "one send, however many times the browser says the tab opened");
        });

        Harness.test("a page that is not the new-tab page is left alone", () -> {
            NewTabPage.Live mine = new NewTabPage.Live();
            List<String> frames = pumped(mine,
                    created("tab2", "page", "http://target.local/login"),
                    created("tab3", "page", "chrome-search://local-ntp/"));   // the page the address bar's new tab resolves to
            Expect.isTrue(frames.stream().noneMatch(f -> f.contains("Target.attachToTarget") && f.contains("tab2")),
                    "a site's page is not touched");
            Expect.isTrue(frames.stream().anyMatch(f -> f.contains("Target.attachToTarget") && f.contains("tab3")),
                    "the browser's local new tab is");
            Expect.isTrue(mine.pages.get("tab2").equals("http://target.local/login"), "the site's page still remembered");
        });

        Harness.test("what is not a page is not a tab", () -> {
            NewTabPage.Live mine = new NewTabPage.Live();
            List<String> frames = pumped(mine,
                    created("w1", "service_worker", "http://target.local/sw.js"),
                    created("e1", "background_page", "chrome-extension://abc/bg.html"));
            Expect.isTrue(frames.stream().noneMatch(f -> f.contains("Target.attachToTarget")),
                    "nothing attached");
            Expect.isTrue(mine.pages.isEmpty(), "and none remembered as pages");
        });

        Harness.test("a closed tab's state goes with it", () -> {
            NewTabPage.Live mine = new NewTabPage.Live();
            List<String> frames = pumped(mine,
                    created("tab1", "page", "chrome://newtab/"),
                    destroyed("tab1"));
            Expect.isTrue(mine.pages.isEmpty(), "no longer a page of this browser");
            long attaches = frames.stream().filter(f -> f.contains("Target.attachToTarget")).count();
            Expect.equal(attaches, 1L, "its send already happened; nothing follows the tab out");
        });

        Harness.test("a tab that moved on and opened a new-tab page again counts again", () -> {
            NewTabPage.Live mine = new NewTabPage.Live();
            List<String> frames = pumped(mine,
                    created("tab1", "page", "chrome://newtab/"),
                    "{\"method\":\"Target.targetInfoChanged\",\"params\":{\"targetInfo\":{\"type\":\"page\",\"targetId\":\"tab1\",\"url\":\"http://target.local/\",\"title\":\"\"}}}",
                    created("tab1", "page", "chrome://newtab/"));
            long attaches = frames.stream().filter(f -> f.contains("Target.attachToTarget")).count();
            Expect.equal(attaches, 2L, "the tab's second new-tab page is sent too");
        });
    }
}
