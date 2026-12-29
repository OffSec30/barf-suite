package barfsuite.agent;

import barfsuite.ai.AiTypes;
import barfsuite.agent.ui.AgentSettingsPanel;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The settings dialog is one constructor call away from the tool window
 * ({@code AgentToolWindow.showSettings}), so the whole contract is: one
 * constructor step must leave EVERY key editor field created AND reachable in
 * the panel's component tree. A constructor that dies part-way - or a card
 * that is built but never added - shows the operator an empty dark dialog
 * with nothing in the log, because the abort happens during construction.
 * These cases pin the assembly itself: fields exist, sit in the hierarchy,
 * carry the selected provider's values, and the page holds all five cards.
 */
public final class AgentSettingsPanelTest {

    /** A delegate with no disk, no network and no boot-registered stores. */
    private static final class StubBridge implements AgentSettingsPanel.Delegate {
        List<AiTypes.Provider> providers = new ArrayList<>();

        @Override public List<AiTypes.Provider> loadProviders() { return new ArrayList<>(providers); }
        @Override public void saveProviders(List<AiTypes.Provider> all, String defaultId) { providers = new ArrayList<>(all); }
        @Override public String defaultProviderId() { return null; }
        @Override public SessionMode defaultMode() { return SessionMode.SEGURO; }
        @Override public void saveDefaultMode(SessionMode mode) { }
        @Override public int maxIterations() { return 30; }
        @Override public void saveMaxIterations(int max) { }
        @Override public List<Map<String, Object>> memories() { return List.of(); }
        @Override public boolean deleteMemory(String id) { return false; }
        @Override public void ingestRag(Path file) { }
        @Override public void clearBrowserData() { }
        // The defaults below would reach RagStore/MemoryStore statics registered
        // at boot; a stub without them is a constructor that touches nothing.
        @Override public Map<String, Object> ragStats() { return Map.of("chunks", 0L, "sources", 0L, "mode", "OFF"); }
        @Override public List<Map<String, Object>> ragSources() { return List.of(); }
        @Override public boolean deleteRagSource(String source) { return false; }
        @Override public int clearRag() { return 0; }
        @Override public int reingestRag() { return 0; }
        @Override public boolean updateMemory(String id, String content) { return false; }
        @Override public int clearMemories() { return 0; }
    }

    /** Reads a private widget field; a renamed field is an assembly contract broken. */
    private static Component widget(AgentSettingsPanel panel, String name) {
        try {
            Field f = AgentSettingsPanel.class.getDeclaredField(name);
            f.setAccessible(true);
            return (Component) f.get(panel);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("field " + name + " disappeared from AgentSettingsPanel: " + e);
        }
    }

    private static int count(Class<?> type, Container root) {
        int n = 0;
        for (Component c : root.getComponents()) {
            if (type.isInstance(c)) n++;
            if (c instanceof Container child) n += count(type, child);
        }
        return n;
    }

    public void run() {
        Harness.suite("agent settings panel assembly");

        Harness.test("every key editor field is created and added to the panel's hierarchy", () -> {
            AgentSettingsPanel panel = new AgentSettingsPanel(new StubBridge());
            for (String name : new String[] { "nameField", "baseUrlField", "modelField", "tokenField" }) {
                Component c = widget(panel, name);
                Expect.notNull(c, "field " + name);
                Expect.isTrue(SwingUtilities.isDescendingFrom(c, panel),
                        "field " + name + " inside the panel's component tree");
            }
        });

        Harness.test("the loaded provider fills the editor fields on construction", () -> {
            StubBridge bridge = new StubBridge();
            bridge.providers.add(new AiTypes.Provider("p1", "Recon Gate", AiTypes.ProviderKind.OPENAI_COMPATIBLE,
                    "https://api.example.com/v1", "", "gpt-x", true));
            AgentSettingsPanel panel = new AgentSettingsPanel(bridge);
            Expect.equal(((JTextField) widget(panel, "nameField")).getText(), "Recon Gate", "the name field");
            Expect.equal(((JTextField) widget(panel, "baseUrlField")).getText(), "https://api.example.com/v1",
                    "the base url field");
            Expect.equal(((JTextField) widget(panel, "modelField")).getText(), "gpt-x", "the model field");
            Expect.equal(String.valueOf(((JPasswordField) widget(panel, "tokenField")).getPassword()), "",
                    "the token field starts empty so the saved key survives");
            Component listColumn = widget(panel, "listColumn");
            Expect.isTrue(SwingUtilities.isDescendingFrom(listColumn, panel), "the provider list column in the tree");
            // One row for the provider plus the vertical glue the rebuild leaves.
            Expect.equal(((Container) listColumn).getComponentCount(), 2, "one provider row (+ glue) in the list column");
        });

        Harness.test("the page assembles every card even with no provider configured", () -> {
            AgentSettingsPanel panel = new AgentSettingsPanel(new StubBridge());
            Expect.isTrue(count(JTextField.class, panel) >= 4, "the four editor text fields");
            Expect.isTrue(count(JPasswordField.class, panel) == 1, "the token field");
            Expect.isTrue(count(JTextArea.class, panel) >= 1, "the connection-test verdict area");
            Expect.isTrue(count(JScrollPane.class, panel) >= 4, "page scroll, provider list, memory and RAG panes");
            Expect.isTrue(count(JButton.class, panel) >= 10, "save, presets, models, test, remove, sections' buttons");
            Expect.notNull(widget(panel, "providerCount"), "the provider counter");
            Expect.notNull(widget(panel, "iterField"), "the iterations field");
            Expect.equal(((JTextField) widget(panel, "iterField")).getText(), "30", "iterations come from the delegate");
        });
    }
}
