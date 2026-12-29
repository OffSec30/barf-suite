package barfsuite.logger;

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

/** The logger table's row cap: the oldest go, the table events keep their place, the setting is followed. */
public final class LoggerModelCapTest {

    private static final HttpService SVC = new HttpService("example.com", 80, false);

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
        Harness.suite("logger model cap");

        Harness.test("the log starts with the reference cap", () -> {
            LoggerTool tool = new LoggerTool();
            LoggerTool.Model m = tool.new Model();
            Expect.equal(m.maxEntries(), LoggerTool.DEFAULT_MAX_ENTRIES, "5,000 rows unless the setting says otherwise");
        });

        Harness.test("past the cap the oldest entries go", () -> {
            LoggerTool tool = new LoggerTool();
            LoggerTool.Model m = tool.new Model();
            m.setMaxEntries(3);
            Events ev = new Events();
            m.addTableModelListener(ev);
            for (String p : new String[] { "/a", "/b", "/c", "/d", "/e" }) m.add(entry(p));
            Expect.equal(m.getRowCount(), 3, "capped rows");
            Expect.equal(m.at(0).url(), "http://example.com/c", "the two oldest went");
            Expect.equal(m.at(2).url(), "http://example.com/e", "the newest stays");
            Expect.equal(ev.deletes.size(), 2, "one delete event per eviction");
            TableModelEvent last = ev.deletes.get(ev.deletes.size() - 1);
            Expect.isTrue(last.getFirstRow() == 0 && last.getLastRow() == 0, "the head row went");
        });

        Harness.test("a cap of 0 keeps everything", () -> {
            LoggerTool tool = new LoggerTool();
            LoggerTool.Model m = tool.new Model();
            m.setMaxEntries(0);
            for (int i = 0; i < 50; i++) m.add(entry("/p" + i));
            Expect.equal(m.getRowCount(), 50, "uncapped rows");
        });

        Harness.test("a restored log longer than the cap keeps its newest end", () -> {
            LoggerTool tool = new LoggerTool();
            LoggerTool.Model m = tool.new Model();
            m.setMaxEntries(3);
            List<LogEntry> restored = new ArrayList<>();
            for (int i = 0; i < 6; i++) restored.add(entry("/r" + i));
            Events ev = new Events();
            m.addTableModelListener(ev);
            m.reload(restored);
            Expect.equal(m.getRowCount(), 3, "capped rows");
            Expect.equal(m.at(0).url(), "http://example.com/r3", "the head is the fourth");
            Expect.isTrue(ev.deletes.isEmpty(), "the rebuild says so in one data change, not deletes");
        });

        Harness.test("shrink the cap and the log trims at once", () -> {
            LoggerTool tool = new LoggerTool();
            LoggerTool.Model m = tool.new Model();
            for (int i = 0; i < 10; i++) m.add(entry("/p" + i));
            Expect.equal(m.getRowCount(), 10, "all rows first");
            m.setMaxEntries(4);
            Expect.equal(m.maxEntries(), 4, "the new cap");
            Expect.equal(m.getRowCount(), 4, "the oldest six went");
            Expect.equal(m.at(0).url(), "http://example.com/p6", "the head is the seventh");
        });
    }
}
