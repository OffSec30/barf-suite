package barfsuite.dashboard;

import barfsuite.core.Bytes;
import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.LogEntry;
import barfsuite.core.ScanTask;
import barfsuite.core.SiteProgress;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.List;

/**
 * The dashboard's dear views - the site tree, the sites table - walk
 * thousands of rows to redraw. A stamp of what they show lets a tick skip the
 * walk when nothing has moved, and the scan log's row stamp moves only when
 * its rows do.
 */
public final class RefreshStampTest {

    public void run() {
        Harness.suite("dashboard refresh stamps");

        Harness.test("the first ask moves, and an unchanged one does not", () -> {
            ScanTask t = task();
            ViewStamp s = new ViewStamp();
            Expect.isTrue(s.moved(t, 10, 0, 3), "nothing drawn yet: draw");
            Expect.isFalse(s.moved(t, 10, 0, 3), "the same task, traffic and sites: skip the walk");
        });

        Harness.test("new traffic moves the stamp", () -> {
            ScanTask t = task();
            ViewStamp s = new ViewStamp();
            s.moved(t, 10, 0, 3);
            Expect.isFalse(s.moved(t, 10, 0, 3), "no new rows: skip");
            Expect.isTrue(s.moved(t, 11, 0, 3), "a row arrived: walk");
        });

        Harness.test("new findings move the stamp, and a view that never reads them stays still", () -> {
            ScanTask t = task();
            ViewStamp s = new ViewStamp();
            s.moved(t, 10, 0, 3);
            Expect.isFalse(s.moved(t, 10, 0, 3), "no findings: skip");
            Expect.isTrue(s.moved(t, 10, 1, 3), "a finding was reported: walk");
            Expect.isFalse(s.moved(t, 10, 1, 3), "the same findings: skip");
            ViewStamp tree = new ViewStamp();
            tree.moved(t, 10, 0, 3);
            Expect.isFalse(tree.moved(t, 10, 0, 3), "the tree reads no findings: a finding moves it not");
        });

        Harness.test("a site's new state or locations move the stamp", () -> {
            ScanTask t = task();
            ViewStamp s = new ViewStamp();
            SiteProgress sp = new SiteProgress();
            sp.add("http://127.0.0.1:3000", "http://127.0.0.1:3000/");
            s.moved(t, 10, 0, sp.version());
            sp.set("http://127.0.0.1:3000", SiteProgress.Status.CRAWLING);
            Expect.isTrue(s.moved(t, 10, 0, sp.version()), "the site started crawling: walk");
            sp.locations("http://127.0.0.1:3000", 40);
            Expect.isTrue(s.moved(t, 10, 0, sp.version()), "the site found pages: walk");
            Expect.isFalse(s.moved(t, 10, 0, sp.version()), "no site change since: skip");
        });

        Harness.test("another task moves the stamp even with the same figures", () -> {
            ViewStamp s = new ViewStamp();
            s.moved(task(), 10, 0, 3);
            Expect.isTrue(s.moved(task(), 10, 0, 3), "another task object: walk");
        });

        Harness.test("a cleared view redraws for the task that comes back", () -> {
            ScanTask t = task();
            ViewStamp s = new ViewStamp();
            s.moved(t, 10, 0, 3);
            s.moved(null, -1, -1, -1);   // the view was cleared
            Expect.isTrue(s.moved(t, 10, 0, 3), "the same task after a clear: walk");
        });

        Harness.test("the scan log's stamp moves with its rows", () -> {
            DashboardTool.ScanLogModel m = new DashboardTool.ScanLogModel();
            Expect.equal(m.version(), 0L, "an empty log");
            HttpService svc = HttpService.parse("http://127.0.0.1:3000/");
            m.add(new LogEntry("crawl", svc, new HttpMessage(Bytes.bytes("GET /a HTTP/1.1\r\nHost: 127.0.0.1:3000\r\n\r\n"))));
            long one = m.version();
            Expect.isTrue(one > 0, "a row arrived");
            m.add(new LogEntry("crawl", svc, new HttpMessage(Bytes.bytes("GET /b HTTP/1.1\r\nHost: 127.0.0.1:3000\r\n\r\n"))));
            Expect.isTrue(m.version() > one, "another row");
            long two = m.version();
            m.addAll(List.of());
            Expect.equal(m.version(), two, "an empty batch adds nothing");
            m.addAll(List.of(new LogEntry("crawl", svc,
                    new HttpMessage(Bytes.bytes("GET /c HTTP/1.1\r\nHost: 127.0.0.1:3000\r\n\r\n")))));
            Expect.isTrue(m.version() > two, "a batch of rows");
        });
    }

    private static ScanTask task() { return new ScanTask(ScanTask.Type.LIVE_ACTIVE, "Crawl of 127.0.0.1", "Crawl"); }
}
