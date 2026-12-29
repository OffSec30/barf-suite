package barfsuite.proxy;

import barfsuite.core.Bytes;
import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.LogEntry;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.ArrayList;
import java.util.List;
import javax.swing.event.TableModelEvent;
import javax.swing.event.TableModelListener;

/** The history table's row cap: the oldest go, the table events keep their place, the setting is followed. */
public final class HistoryModelCapTest {

    private static final HttpService SVC = new HttpService("example.com", 443, true);

    private static LogEntry entry(String path) {
        return new LogEntry("proxy", SVC, new HttpMessage(Bytes.bytes("GET " + path + " HTTP/1.1\r\nHost: example.com\r\n\r\n")));
    }

    /** The DELETE events the model fired, first and last row of each. */
    private static final class Events implements TableModelListener {
        final List<TableModelEvent> deletes = new ArrayList<>();
        @Override public void tableChanged(TableModelEvent e) {
            if (e.getType() == TableModelEvent.DELETE) deletes.add(e);
        }
    }

    public void run() {
        Harness.suite("history model cap");

        Harness.test("past the cap the oldest entries go", () -> {
            HistoryModel m = new HistoryModel("proxy");
            m.setMaxEntries(3);
            m.add(entry("/a"));
            m.add(entry("/b"));
            m.add(entry("/c"));
            m.add(entry("/d"));
            m.add(entry("/e"));
            Expect.equal(m.getRowCount(), 3, "capped rows");
            Expect.equal(m.at(0).pathAndQuery(), "/c", "the two oldest went");
            Expect.equal(m.at(2).pathAndQuery(), "/e", "the newest stays");
        });

        Harness.test("a cap of 0 keeps everything", () -> {
            HistoryModel m = new HistoryModel("proxy");
            m.setMaxEntries(0);
            for (int i = 0; i < 50; i++) m.add(entry("/p" + i));
            Expect.equal(m.getRowCount(), 50, "uncapped rows");
        });

        Harness.test("eviction says which rows went, so the table keeps its place", () -> {
            HistoryModel m = new HistoryModel("proxy");
            m.setMaxEntries(4);
            Events ev = new Events();
            m.addTableModelListener(ev);
            for (int i = 0; i < 6; i++) m.add(entry("/p" + i));
            Expect.equal(ev.deletes.size(), 2, "one delete event per eviction");
            TableModelEvent last = ev.deletes.get(ev.deletes.size() - 1);
            Expect.isTrue(last.getFirstRow() == 0 && last.getLastRow() == 0, "the head row went");
        });

        Harness.test("the cap counts the whole list, the events count what the view shows", () -> {
            HistoryModel m = new HistoryModel("proxy");
            m.setMaxEntries(3);
            m.setFilter(e -> !e.pathAndQuery().equals("/hide"));
            Events ev = new Events();
            m.addTableModelListener(ev);
            m.add(entry("/a"));
            m.add(entry("/hide"));   // in the list, out of the view
            m.add(entry("/b"));
            m.add(entry("/c"));      // the list is 4 over a cap of 3: /a goes, and it showed
            m.add(entry("/d"));      // /hide goes too, but it never showed: no event
            Expect.equal(m.getRowCount(), 3, "the view keeps b, c and d");
            Expect.equal(ev.deletes.size(), 1, "one delete event, for the one shown row that went");
            TableModelEvent e = ev.deletes.get(0);
            Expect.isTrue(e.getFirstRow() == 0 && e.getLastRow() == 0, "the shown head went");
            Expect.equal(m.at(0).pathAndQuery(), "/b", "b is the head now");
            Expect.equal(m.at(2).pathAndQuery(), "/d", "d follows");
        });

        Harness.test("headTrim says what a cap would drop without touching anything", () -> {
            List<LogEntry> all = new ArrayList<>(List.of(entry("/a"), entry("/b"), entry("/c"), entry("/b")));
            int[] none = HistoryModel.headTrim(all, e -> true, 0);
            Expect.isTrue(none[0] == 0 && none[1] == 0, "no cap drops nothing");
            int[] allOfIt = HistoryModel.headTrim(all, e -> true, 4);
            Expect.isTrue(allOfIt[0] == 0 && allOfIt[1] == 0, "under the cap drops nothing");
            int[] whole = HistoryModel.headTrim(all, e -> true, 2);
            Expect.isTrue(whole[0] == 2 && whole[1] == 2, "everything shown drops twice");
            int[] partial = HistoryModel.headTrim(all, e -> e.pathAndQuery().equals("/b"), 2);
            Expect.isTrue(partial[0] == 2 && partial[1] == 1, "one of the two dropped rows shows");
        });

        Harness.test("a restored history longer than the cap keeps its newest end", () -> {
            HistoryModel m = new HistoryModel("proxy");
            m.setMaxEntries(3);
            List<LogEntry> restored = new ArrayList<>();
            for (int i = 0; i < 6; i++) restored.add(entry("/r" + i));
            Events ev = new Events();
            m.addTableModelListener(ev);
            m.reload(restored);
            Expect.equal(m.getRowCount(), 3, "capped rows");
            Expect.equal(m.at(0).pathAndQuery(), "/r3", "the head is the fourth");
            Expect.isTrue(ev.deletes.isEmpty(), "the rebuild says so in one data change, not deletes");
        });

        Harness.test("new models take the shell's default cap, and the setting is followed", () -> {
            HistoryModel.setDefaultMaxEntries(2);
            try {
                HistoryModel m = new HistoryModel("proxy");
                Expect.equal(m.maxEntries(), 2, "the model starts with the default");
                m.add(entry("/a"));
                m.add(entry("/b"));
                m.add(entry("/c"));
                Expect.equal(m.getRowCount(), 2, "the default was applied");
                m.setMaxEntries(4);
                Expect.equal(m.maxEntries(), 4, "the model follows its own cap too");
                HistoryModel other = new HistoryModel("proxy");
                Expect.equal(other.maxEntries(), 2, "a later model still starts with the default");
            } finally {
                HistoryModel.setDefaultMaxEntries(HistoryModel.DEFAULT_MAX_ENTRIES);
            }
        });
    }
}
