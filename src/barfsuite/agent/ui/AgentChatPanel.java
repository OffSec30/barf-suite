package barfsuite.agent.ui;

import barfsuite.agent.AgentEventModel.SessionEvent;
import barfsuite.agent.AgentJson;
import barfsuite.agent.AgentSessionService;
import barfsuite.ui.Lang;

import javax.swing.*;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.text.JTextComponent;
import javax.swing.text.View;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.StyleSheet;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.AdjustmentEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.Locale;

/**
 * event-driven reducer over {@link barfsuite.agent.AgentEventModel} envelopes
 * (idempotent - replay hydrates, live events dedupe by eventId), rendering the
 * operator bubble, streaming text and thoughts, tool rows, finding cards,
 * permission/elicitation cards, the queue, transient steer toasts, the turn
 * status line and the token usage line.
 *
 * <p>Events arrive on background threads through the manager's subscribe; the
 * pipe marshals everything onto the EDT and drops envelopes from other
 * sessions (fast mission switching). Session switches reset the state and
 * replay {@code events(id)} under a per-session guard, then reconcile the
 * turn state against the manager's snapshot.
 */
public final class AgentChatPanel extends JPanel {
    public static final long serialVersionUID = 9128632834215482537L;

    /** Hooks into the rest of the tool (wired by AgentToolWindow). */
    public interface Hooks {
        /** A welcome suggestion was picked - put its prompt into the composer input. */
        void onSuggest(String text);
        /** "view in traffic" on a finding card (may be a no-op when traffic has no focus API). */
        void onOpenFlow(String flowId);
        /** Whether onOpenFlow can act: without it the button is not offered at all. */
        default boolean canOpenFlow() { return false; }
    }

    private final AgentSessionService sessions;
    private Hooks hooks;

    // ── reducer state ─────────────────────────────────────────────────────────
    private AgentSessionService.ManagerAccess manager;
    private String currentId;
    private final Map<AgentSessionService.ManagerAccess, Consumer<SessionEvent>> pipes = new ConcurrentHashMap<>();
    private final Map<AgentSessionService.ManagerAccess, Runnable> pipeUnsubs = new ConcurrentHashMap<>();
    private final Set<String> seen = new HashSet<>();
    private final Set<String> usageSeen = new HashSet<>();
    private final List<Entry> entries = new ArrayList<>();
    /** Entry lookup by the id the events carry (callId/messageId/partId): the
     *  per-event finders were O(n) scans on the EDT. */
    private final java.util.HashMap<String, Entry> entryIndex = new java.util.HashMap<>();

    private void indexEntry(Entry e, String key) {
        if (e != null && key != null) entryIndex.put(key, e);
    }

    private void resetEntryIndex() {
        entryIndex.clear();
    }
    private final Map<String, Draft> drafts = new LinkedHashMap<>();
    private final Map<String, PermCard> perms = new LinkedHashMap<>();
    private final Map<String, ElicitCard> elicits = new LinkedHashMap<>();
    private final List<Map<String, Object>> queue = new ArrayList<>();
    private final Map<String, Spaced> spaced = new LinkedHashMap<>();
    private boolean turnActive;     // kept for status logic parity
    private String turnStatus;
    private long usageIn, usageOut;
    private boolean usageAny;
    // A11 meter fallbacks: context-in estimate rides on USAGE_DELTA
    // (contextTokens, chars/4 of the exact payload); the out estimate accrues
    // from finalized assistant messages. Provider counts win when present.
    private long estContextTokens, estOutChars;
    /** Message ids already counted into estOutChars (replays never inflate it). */
    private final Set<String> accounted = new HashSet<>();
    private boolean stick = true;   // auto-scroll glued to the bottom
    private boolean force = false;  // land on the bottom after a switch

    // ── views ─────────────────────────────────────────────────────────────────
    private JViewport viewport;
    private final CardLayout cards = new CardLayout();
    private final JPanel root = new JPanel(cards);
    private final JPanel entriesBox = new Wide();
    private final JPanel draftsBox = new Wide();
    private final JPanel cardsBox = new Wide();
    private final JPanel tailBox = new Wide();
    private JScrollPane scroll;

    /** Shared one-shot throttle for stream-chunk repaints (UI pacing, not polling). */
    private final Timer repainter = new Timer(70, e -> flushDirty());
    private final LinkedHashSet<Runnable> dirty = new LinkedHashSet<>();

    public AgentChatPanel(AgentSessionService sessions) {
        this.sessions = sessions;
        repainter.setRepeats(false);
        toastTimer.setRepeats(false);
        buildUi();
    }

    public void setHooks(Hooks hooks) { this.hooks = hooks; }

    // ── lifecycle ─────────────────────────────────────────────────────────────

    /** Show the empty-state welcome (no active mission). */
    public void showEmpty() {
        manager = null;
        currentId = null;
        resetState();
    }

    /** Switch to a mission: reset + replay + reconcile. Same manager is a no-op. */
    public void showSession(AgentSessionService.ManagerAccess m) {
        if (m == null) { showEmpty(); return; }
        if (m.equals(manager) && m.id().equals(currentId)) return;
        manager = m;
        currentId = m.id();
        force = true;
        resetState();
        pipe(m);
        // Replay the persisted facts (oldest first), guarded by session.
        final String sid = currentId;
        List<SessionEvent> evs;
        try { evs = sessions.events(sid); } catch (RuntimeException ex) { evs = List.of(); }
        if (!sid.equals(currentId)) return; // a switch happened during the pull
        for (SessionEvent ev : evs) {
            seen.add(ev.eventId());
            apply(ev);
        }
        // Reconcile the turn with the engine's real state (orphan turn.started).
        try {
            Map<String, Object> snap = m.snapshot();
            String live = str(snap.get("liveStatus"));
            turnActive = "running".equals(live) || "waiting".equals(live);
            queue.clear();
            List<Object> q = list(snap.get("queue"));
            if (q != null) for (Object o : q) {
                Map<String, Object> mq = map(o);
                if (mq != null) queue.add(mq);
            }
        } catch (RuntimeException ignore) { }
        // The status line is live-turn chrome: a replay that ends mid-request
        // (crashed process, no terminal) must not resurrect it with no turn.
        if (!turnActive) turnStatus = null;
        refreshChrome();
    }

    /**
     * The operator wiped this mission's transcript ("clear chat"): the
     * session itself stays open - reset the reducer and leave a faint marker
     * where the conversation used to be. The next events replay on top of it.
     */
    public void showCleared(AgentSessionService.ManagerAccess m) {
        if (m == null) { showEmpty(); return; }
        manager = m;
        currentId = m.id();
        force = true;
        resetState();
        pipe(m);
        JLabel l = AgentTheme.faint(Lang.t("Chat cleared.", "Chat limpo."));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        entriesBox.add(Box.createVerticalStrut(24));
        entriesBox.add(AgentTheme.stretch(l));
        entriesBox.revalidate();
        entriesBox.repaint();
    }

    private void pipe(AgentSessionService.ManagerAccess m) {
        // Missions deleted since the last switch leave their consumers behind;
        // unsubscribe whatever the missions list no longer holds.
        java.util.Set<String> live = new java.util.HashSet<>();
        try { for (Map<String, Object> row : sessions.list()) live.add(String.valueOf(row.get("id"))); }
        catch (RuntimeException ignore) { }
        for (AgentSessionService.ManagerAccess key : pipes.keySet().toArray(new AgentSessionService.ManagerAccess[0])) {
            if (!live.contains(key.id())) {
                Runnable un = pipeUnsubs.remove(key);
                if (un != null) un.run();
                pipes.remove(key);
            }
        }
        pipes.computeIfAbsent(m, mgr -> {
            Consumer<SessionEvent> c = ev -> SwingUtilities.invokeLater(() -> onEvent(ev));
            pipeUnsubs.put(mgr, mgr.subscribe(c));
            return c;
        });
    }

    private void onEvent(SessionEvent ev) {
        if (currentId == null || !currentId.equals(ev.sessionId())) return; // stale session
        if (!seen.add(ev.eventId())) return;                                // live dup of a replayed envelope
        apply(ev);
        refreshChrome();
    }

    private void resetState() {
        seen.clear();
        usageSeen.clear();
        entries.clear();
        resetEntryIndex();
        drafts.clear();
        perms.clear();
        elicits.clear();
        queue.clear();
        spaced.clear();
        turnActive = false;
        turnStatus = null;
        usageIn = usageOut = 0;
        usageAny = false;
        estContextTokens = estOutChars = 0;
        accounted.clear();
        toastText = null;
        toastTimer.stop();
        entriesBox.removeAll();
        draftsBox.removeAll();
        cardsBox.removeAll();
        refreshChrome();
    }

    // ── the event reducer ─────────────────────────────────────────────────────

    private void apply(SessionEvent ev) {
        switch (ev.kind()) {
            case barfsuite.agent.AgentEventModel.TURN_STARTED -> {
                turnActive = true;
                turnStatus = null;
            }
            case barfsuite.agent.AgentEventModel.MODEL_REQUEST_STATUS ->
                    turnStatus = statusText(ev.str("status"), ev.num("attempt"), ev.str("error"));
            case barfsuite.agent.AgentEventModel.STREAM_CHUNK -> {
                String channel = ev.str("channel");
                if (channel == null || channel.isBlank()) channel = "text";
                String partId = ev.str("partId");
                if (partId == null || partId.isBlank())
                    partId = (ev.str("assistantMessageId") == null ? "x" : ev.str("assistantMessageId")) + "-" + channel;
                String delta = ev.str("delta") == null ? "" : ev.str("delta");
                Draft d = drafts.get(partId);
                if (d == null) {
                    d = new Draft(partId, channel);
                    d.assistantMessageId = ev.str("assistantMessageId");
                    d.text.append(delta);
                    drafts.put(partId, d);
                    d.view = d.isThought() ? new ThinkView(d.text, "think:" + d.partId) : new StreamTextView();
                    addSpaced(draftsBox, d.view.component(), "d:" + partId);
                } else {
                    if (!d.channel.equals(channel)) {
                        d.channel = channel;
                        d.text.setLength(0);
                    }
                    d.text.append(delta);
                    String amId = ev.str("assistantMessageId");
                    if (amId != null && !amId.isBlank()) d.assistantMessageId = amId;
                }
                // setText re-parses the HTML, so it rides the same throttle as
                // the relayout - at most one repaint per draft per tick, not
                // one per chunk.
                final Draft fd = d;
                if (!fd.pending) {
                    fd.pending = true;
                    schedule(() -> {
                        fd.pending = false;
                        fd.view.setText(fd.text.toString());
                        fd.view.relayout();
                    });
                }
            }
            case barfsuite.agent.AgentEventModel.MESSAGE_APPENDED -> {
                Object raw = ev.data().get("message");
                if (!(raw instanceof Map<?, ?>)) return;
                @SuppressWarnings("unchecked") Map<String, Object> msg = (Map<String, Object>) raw;
                upsertMessage(msg);
            }
            case barfsuite.agent.AgentEventModel.TOOL_LIFECYCLE -> {
                String callId = ev.str("toolCallId");
                ToolEntry e = findTool(callId);
                String phase = ev.str("phase");
                if (e == null) {
                    e = new ToolEntry(callId, ev.str("toolName"));
                    e.phase = phase;
                    e.input = map(ev.data().get("input"));
                    e.output = ev.str("output");
                    e.error = ev.str("error");
                    Number dur = ev.num("durationMs");
                    e.durationMs = dur == null ? -1 : dur.longValue();
                    e.build();
                    entries.add(e);
                    indexEntry(e, "t:" + callId);
                    addSpaced(entriesBox, e.view, "t:" + callId);
                } else {
                    if (phase != null) e.phase = phase;
                    Map<String, Object> in = map(ev.data().get("input"));
                    if (in != null && !in.isEmpty()) e.input = in;
                    String out = ev.str("output");
                    if (out != null) e.output = out;
                    String err = ev.str("error");
                    if (err != null) e.error = err;
                    Number dur = ev.num("durationMs");
                    if (dur != null) e.durationMs = dur.longValue();
                }
                e.refresh();
            }
            case barfsuite.agent.AgentEventModel.PERMISSION_LIFECYCLE -> {
                String phase = ev.str("phase");
                String rid = ev.str("requestId");
                if (barfsuite.agent.AgentEventModel.PL_REQUESTED.equals(phase)) {
                    PermCard c = perms.get(rid);
                    if (c == null) {
                        c = new PermCard(rid, ev.str("toolName"), ev.str("riskLevel"), ev.str("reason"),
                                map(ev.data().get("args")), ev.str("targetHost"));
                        perms.put(rid, c);
                        c.build();
                        addSpaced(cardsBox, c.view, "p:" + rid);
                        // The newest permission card takes the keyboard: focus
                        // sits on its Allow button, so Enter allows and ESC
                        // denies - no mouse needed to unblock the agent.
                        SwingUtilities.invokeLater(c::requestAllowFocus);
                    } else {
                        // The registry's requested event carries the args; the gate's
                        // own duplicate (no args) must not erase them. A late arrival
                        // (should not happen - the registry emits first) rebuilds.
                        c.toolName = ev.str("toolName");
                        c.riskLevel = ev.str("riskLevel");
                        c.reason = ev.str("reason");
                        boolean late = false;
                        Map<String, Object> args = map(ev.data().get("args"));
                        if (args != null && !args.isEmpty() && (c.args == null || c.args.isEmpty())) {
                            c.args = args;
                            late = true;
                        }
                        String host = ev.str("targetHost");
                        if (host != null && !host.isBlank() && c.targetHost == null) {
                            c.targetHost = host;
                            late = true;
                        }
                        if (late) c.rebuild();
                    }
                } else {
                    PermCard c = perms.remove(rid);
                    if (c != null) removeSpaced(cardsBox, "p:" + rid);
                }
            }
            case barfsuite.agent.AgentEventModel.ELICITATION_REQUEST -> {
                if (!"ask_user".equals(ev.str("source"))) return;
                List<Object> qs = list(ev.data().get("questions"));
                if (qs == null || qs.isEmpty()) return;
                String rid = ev.str("requestId");
                ElicitCard c = elicits.get(rid);
                if (c == null) {
                    c = new ElicitCard(rid, qs);
                    elicits.put(rid, c);
                    c.build();
                    addSpaced(cardsBox, c.view, "e:" + rid);
                    // Answering starts at the first option: Tab + SPACE picks,
                    // ENTER fires Respond once every question has an answer.
                    SwingUtilities.invokeLater(c::requestFirstChipFocus);
                }
            }
            case barfsuite.agent.AgentEventModel.ELICITATION_RESOLVED -> {
                ElicitCard c = elicits.remove(ev.str("requestId"));
                if (c != null) removeSpaced(cardsBox, "e:" + ev.str("requestId"));
            }
            case barfsuite.agent.AgentEventModel.QUEUE_UPDATED -> {
                queue.clear();
                List<Object> q = list(ev.data().get("queue"));
                if (q != null) for (Object o : q) {
                    Map<String, Object> mq = map(o);
                    if (mq != null) queue.add(mq);
                }
            }
            case barfsuite.agent.AgentEventModel.TURN_STEER -> {
                String state = ev.str("state");
                if ("submitting".equals(state)) toast(Lang.t("Steer recorded - joins the agent's next step...",
                        "Orientação registrada - entra no próximo passo do agente..."), false);
                else if ("steering".equals(state)) toast(Lang.t("Operator steered the turn...",
                        "Operador injetou orientação no turno..."), false);
                else if ("guided".equals(state)) toast(Lang.t("Steer accepted by the agent.", "Steer aceito pelo agente."), true);
                else if ("fellBack".equals(state)) toast(Lang.t("Steer didn't arrive in time - it went to the queue.",
                        "Steer não chegou a tempo - foi para a fila."), true);
            }
            case barfsuite.agent.AgentEventModel.TURN_TERMINAL -> {
                turnActive = false;
                turnStatus = null;
                toastText = null;
                toastTimer.stop();
                // Orphan drafts die with the turn (the terminal is the end-of-turn guarantee).
                for (Draft d : new ArrayList<>(drafts.values())) dropDraft(d);
                // A tool that was still executing never gets its completion
                // event: its spinner would pulse forever under the terminal
                // line. Mark those as interrupted.
                for (Entry e : new ArrayList<>(entries))
                    if (e instanceof ToolEntry t && ("started".equals(t.phase) || "scheduled".equals(t.phase))) {
                        t.phase = "interrupted";
                        t.refresh();
                    }
                TerminalEntry t = findTerminal(ev.eventId());
                if (t == null) {
                    t = new TerminalEntry(ev.eventId(), ev.str("status"), ev.str("error"));
                    t.build();
                    entries.add(t);
                    if (t.view != null) addSpaced(entriesBox, t.view, "x:" + ev.eventId());
                } else {
                    t.status = ev.str("status");
                    t.error = ev.str("error");
                    t.refresh();
                }
            }
            case barfsuite.agent.AgentEventModel.USAGE_DELTA -> {
                if (!usageSeen.add(ev.eventId())) return;
                Number in = ev.num("inputTokens"), out = ev.num("outputTokens");
                usageIn += in == null ? 0 : in.longValue();
                usageOut += out == null ? 0 : out.longValue();
                // A11: the request's chars/4 estimate (context sent) - the
                // fallback "in" when the provider sends no token counts.
                Number ctx = ev.num("contextTokens");
                estContextTokens += ctx == null ? 0 : ctx.longValue();
                usageAny = true;
            }
            default -> { }
        }
    }

    /** MESSAGE_APPENDED: user bubble or finalized assistant message with parts. */
    @SuppressWarnings("unchecked")
    private void upsertMessage(Map<String, Object> msg) {
        String id = str(msg.get("id"));
        String role = str(msg.get("role"));
        if ("user".equals(role)) {
            UserEntry e = findUser(id);
            String content = str(msg.get("content"));
            if (e == null) {
                e = new UserEntry(id, content);
                e.steered = Boolean.TRUE.equals(msg.get("steered"));
                e.build();
                entries.add(e);
                indexEntry(e, "m:" + id);
                addSpaced(entriesBox, e.view, "m:" + id);
            } else {
                e.text = content;
                if (msg.get("steered") instanceof Boolean b) e.steered = b;
                e.refresh();
            }
            return;
        }
        // assistant: reasoning parts → thinking panels, text parts → the body.
        List<Object> parts = list(msg.get("parts"));
        StringBuilder text = new StringBuilder();
        if (parts != null && !parts.isEmpty()) {
            for (Object o : parts) {
                if (!(o instanceof Map)) continue;
                Map<String, Object> part = (Map<String, Object>) o;
                String type = str(part.get("type"));
                String ptext = str(part.get("text"));
                if ("reasoning".equals(type) && !ptext.isBlank()) {
                    String pid = "think:" + str(part.get("partId"));
                    ThinkEntry t = findThink(pid);
                    if (t == null) t = findThinkByText(ptext); // same reasoning, different partId - reuse, don't duplicate
                    if (t == null) {
                        t = new ThinkEntry(pid, new StringBuilder(ptext));
                        t.build();
                        entries.add(t);
                        indexEntry(t, "think:" + pid);
                        addSpaced(entriesBox, t.view, pid);
                    } else {
                        t.text.setLength(0);
                        t.text.append(ptext);
                        t.refresh();
                    }
                } else if ("text".equals(type)) {
                    if (text.length() > 0) text.append("\n\n");
                    text.append(ptext);
                }
            }
        } else {
            String content = str(msg.get("content"));
            if (!content.isBlank()) text.append(content);
        }
        AssistantEntry a = findAssistant(id);
        // A11 meter: the assistant's output feeds the chars/4 estimate (the
        // fallback "out" when the provider sends no token counts) - counted
        // once per message id so replays and duplicate appends never inflate.
        if (!id.isBlank() && accounted.add(id)) {
            if (parts != null) {
                for (Object o : parts) {
                    if (o instanceof Map<?, ?> pm && "reasoning".equals(str(pm.get("type")))) {
                        estOutChars += str(pm.get("text")).length();
                    }
                }
            }
            estOutChars += text.length();
        }
        if (a == null) {
            a = new AssistantEntry(id, text.toString(), msg);
            a.build();
            entries.add(a);
            indexEntry(a, "m:" + id);
            addSpaced(entriesBox, a.view, "a:" + id);
        } else {
            a.setFrom(msg, text.toString());
            a.refresh();
        }
        // Drafts for this message finalize. A thought draft becomes a permanent
        // panel when the finalized message doesn't carry the same reasoning -
        // otherwise the live "Thinking" panel vanishes mid-turn.
        for (Draft d : new ArrayList<>(drafts.values())) {
            if (!id.isBlank() && id.equals(d.assistantMessageId)) finalizeDraft(d, msg);
        }
    }

    /** Drops a draft; a thought with text the finalized message doesn't repeat
     *  first becomes a permanent ThinkEntry, so thinking never just disappears. */
    private void finalizeDraft(Draft d, Map<String, Object> msg) {
        if (d.isThought()) {
            String body = d.text.toString();
            if (!body.isBlank() && !reasoningCovered(msg, d.partId, body)) {
                ThinkEntry t = new ThinkEntry("think:" + d.partId, new StringBuilder(body));
                t.build();
                entries.add(t);
                indexEntry(t, "think:" + d.partId);
                addSpaced(entriesBox, t.view, "think:" + d.partId);
            }
        }
        dropDraft(d);
    }

    /** True when the finalized message already shows this reasoning (same partId,
     *  identical text in a reasoning part, or an existing panel with that text). */
    private boolean reasoningCovered(Map<String, Object> msg, String partId, String body) {
        return partsCoverThought(msg.get("parts"), partId, body) || findThinkByText(body) != null;
    }

    /** Parts-level coverage of a thought draft (package-private for the
     *  thought-stream test): the message carries the same partId, or the same
     *  text in any reasoning part, or the thought text WAS the answer - the
     *  direct-chat channel rescue promotes the whole reasoning to the answer
     *  body and no reasoning part survives the move, so the same-partId check
     *  can never fire for it. Without this the live draft finalized into a
     *  "Thinking" panel printing the answer a second time. */
    static boolean partsCoverThought(Object parts, String partId, String body) {
        List<?> list = parts instanceof List<?> l ? l : List.of();
        StringBuilder answer = new StringBuilder();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> p)) continue;
            if ("reasoning".equals(str(p.get("type")))) {
                if (partId.equals(str(p.get("partId"))) || body.equals(str(p.get("text")))) return true;
            } else if ("text".equals(str(p.get("type")))) {
                if (answer.length() > 0) answer.append("\n\n");
                answer.append(str(p.get("text")));
            }
        }
        return answer.length() > 0 && answer.toString().equals(body);
    }

    // ── finders ───────────────────────────────────────────────────────────────

    private ToolEntry findTool(String callId) {
        if (callId == null) return null;
        Entry e = entryIndex.get("t:" + callId);
        return e instanceof ToolEntry t ? t : null;
    }

    private TerminalEntry findTerminal(String eventId) {
        for (Entry e : entries) if (e instanceof TerminalEntry t && t.eventId.equals(eventId)) return t;
        return null;
    }

    private UserEntry findUser(String id) {
        if (id == null) return null;
        Entry e = entryIndex.get("m:" + id);
        return e instanceof UserEntry u ? u : null;
    }

    private AssistantEntry findAssistant(String id) {
        if (id == null) return null;
        Entry e = entryIndex.get("m:" + id);
        return e instanceof AssistantEntry a ? a : null;
    }

    private ThinkEntry findThink(String id) {
        if (id == null) return null;
        Entry e = entryIndex.get("think:" + id);
        return e instanceof ThinkEntry t ? t : null;
    }

    /** First thinking panel whose text matches exactly - reasoning re-sent under
     *  a new partId would otherwise pile up duplicate panels. */
    private ThinkEntry findThinkByText(String body) {
        if (body == null || body.isBlank()) return null;
        for (Entry e : entries) if (e instanceof ThinkEntry t && body.equals(t.text.toString())) return t;
        return null;
    }

    private void dropDraft(Draft d) {
        drafts.remove(d.partId);
        removeSpaced(draftsBox, "d:" + d.partId);
        draftsBox.revalidate();
        draftsBox.repaint();
    }

    // ── spacing bookkeeping (gap after each entry, removed with it) ────────────

    /** Thinking panels the user collapsed, by state key - survives view swaps
     *  (a re-created draft or the finalized panel inherits the open/closed state). */
    private final java.util.Set<String> collapsedThinks = new java.util.HashSet<>();

    /** An entry's view plus its trailing gap - both go away together. */
    private record Spaced(JComponent view, Component strut) {}

    private void addSpaced(JPanel box, JComponent view, String key) {
        box.add(view);
        Component s = Box.createVerticalStrut(12);
        box.add(s);
        spaced.put(key, new Spaced(view, s));
    }

    private void removeSpaced(JPanel box, String key) {
        Spaced sp = spaced.remove(key);
        if (sp != null) { // the view too - dropping only the strut left ghost rows behind
            box.remove(sp.view());
            box.remove(sp.strut());
        }
    }

    // ── chrome (tail: queue, toast, status, usage) ────────────────────────────

    private String toastText;
    private final Timer toastTimer = new Timer(4000, e -> { toastText = null; refreshChrome(); });

    private void toast(String text, boolean flash) {
        toastText = text;
        toastTimer.stop();
        // Both kinds auto-clear; non-flash notices get the longer delay.
        toastTimer.setDelay(flash ? 4000 : 8000);
        toastTimer.start(); // one-shot
        refreshChrome();
    }

    /** Recompute hasContent, rebuild the tail labels and land on the bottom. */
    private void refreshChrome() {
        boolean hasContent = !entries.isEmpty() || !drafts.isEmpty() || !queue.isEmpty() || currentId != null;
        cards.show(root, hasContent ? "chat" : "welcome");

        tailBox.removeAll();
        if (!queue.isEmpty()) tailBox.add(queueCard());
        if (toastText != null) {
            JLabel t = new JLabel("↪ " + toastText);
            t.setFont(AgentTheme.UI);
            t.setForeground(AgentTheme.WARN);
            tailBox.add(AgentTheme.stretch(t));
        }
        String shown = turnStatus;
        if (shown != null && !perms.isEmpty()) shown = Lang.t("waiting for your approval...", "aguardando sua aprovação...");
        if (shown != null && !shown.isBlank()) {
            JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            line.setOpaque(false);
            line.setAlignmentX(Component.LEFT_ALIGNMENT);
            line.add(new JLabel(AgentTheme.liveDot(AgentTheme.ACCENT, true)));
            // A status wider than the column makes the FlowLayout wrap onto a
            // second row that paints past this one-row panel, straight over
            // the token line below - keep the status on a single row.
            java.awt.FontMetrics fm = tailBox.getFontMetrics(AgentTheme.UI);
            int maxW = Math.max(60, tailBox.getWidth() - 30);
            if (fm.stringWidth(shown) > maxW) {
                int cut = shown.length();
                while (cut > 1 && fm.stringWidth(shown.substring(0, cut) + "...") > maxW) cut--;
                shown = shown.substring(0, cut) + "...";
            }
            JLabel l = new JLabel(shown);
            l.setFont(AgentTheme.UI);
            l.setForeground(AgentTheme.ACCENT);
            line.add(l);
            tailBox.add(line);
        }
        // A11 meter: discreet session token line - provider counts win; the
        // chars/4 estimates (context sent / assistant output) fill in when the
        // provider sends no usage. English on purpose (no i18n for the meter).
        long inShown = usageIn > 0 ? usageIn : estContextTokens;
        long outShown = usageOut > 0 ? usageOut : estOutChars / 4;
        if (currentId != null && (usageAny || inShown > 0 || outShown > 0)) {
            JLabel u = AgentTheme.monoSmall(Lang.t("session tokens: ", "tokens da sessão: ") + barfsuite.ai.AiTypes.formatTokenCount(inShown)
                    + " in / " + barfsuite.ai.AiTypes.formatTokenCount(outShown) + " out");
            u.setForeground(AgentTheme.FAINT);
            tailBox.add(AgentTheme.stretch(u));
        }
        tailBox.add(Box.createVerticalStrut(4));
        tailBox.revalidate();
        tailBox.repaint();
        settleBottom();
    }

    private JComponent queueCard() {
        JPanel p = new AgentTheme.Card(AgentTheme.CARD, AgentTheme.BORDER);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel head = new JLabel(Lang.t("Queue (", "Fila (") + queue.size() + ")");
        head.setFont(AgentTheme.UI_SMALL.deriveFont(Font.BOLD));
        head.setForeground(AgentTheme.FAINT);
        head.setBorder(BorderFactory.createEmptyBorder(8, 10, 2, 10));
        head.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(head);
        for (Map<String, Object> q : queue) {
            String text = str(q.get("text"));
            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.setOpaque(false);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.setBorder(BorderFactory.createEmptyBorder(1, 14, 1, 10));
            // Plain label → raw text; esc() would paint literal entities here.
            JLabel item = new JLabel("· " + clip(text, 120));
            item.setFont(AgentTheme.UI);
            item.setForeground(AgentTheme.MUTED);
            item.setToolTipText(text);
            row.add(item, BorderLayout.CENTER);
            // ✕ pulls the queued message back out: removeQueued emits
            // QUEUE_UPDATED, which rebuilds this card without the item.
            String qid = str(q.get("queueItemId"));
            JButton drop = AgentTheme.button("", barfsuite.ui.Glyphs.cross(11, AgentTheme.FAINT),
                    AgentTheme.BtnStyle.PLAIN);
            drop.setFont(AgentTheme.UI_SMALL);
            drop.setMargin(new Insets(0, 4, 0, 4));
            drop.setToolTipText(Lang.t("Remove from the queue", "Remover da fila"));
            drop.addActionListener(e -> {
                if (manager == null || qid.isBlank()) return;
                manager.removeQueued(qid);
            });
            row.add(drop, BorderLayout.EAST);
            // Row height from the font metrics (ascent+descent) or the ✕,
            // whichever is taller, plus the border padding - the old fixed
            // 20px clipped at larger font sizes.
            int rowH = Math.max(item.getFontMetrics(item.getFont()).getHeight(), drop.getPreferredSize().height)
                    + row.getInsets().top + row.getInsets().bottom;
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, rowH));
            p.add(row);
        }
        p.add(Box.createVerticalStrut(8));
        return p;
    }

    private void settleBottom() {
        if (scroll == null || (!stick && !force)) return;
        force = false;
        SwingUtilities.invokeLater(() -> {
            JScrollBar sb = scroll.getVerticalScrollBar();
            sb.setValue(sb.getMaximum());
        });
    }

    // ── ui skeleton ───────────────────────────────────────────────────────────

    private void buildUi() {
        setLayout(new BorderLayout());
        setBackground(AgentTheme.BG);
        setOpaque(true);

        JPanel chatPage = new Wide();
        chatPage.setBorder(BorderFactory.createEmptyBorder(18, 28, 18, 28));
        chatPage.add(entriesBox);
        chatPage.add(draftsBox);
        chatPage.add(cardsBox);
        chatPage.add(Box.createVerticalStrut(8));
        chatPage.add(tailBox);
        chatPage.add(Box.createVerticalGlue());
        scroll = AgentTheme.scroll(chatPage, AgentTheme.BG);
        viewport = scroll.getViewport();
        scroll.getVerticalScrollBar().addAdjustmentListener((AdjustmentEvent e) -> {
            if (!e.getValueIsAdjusting()) return;
            JScrollBar sb = (JScrollBar) e.getAdjustable();
            // Stick only while the user is already near the bottom - scrolling
            // up to read history must not be yanked down by the next chunk.
            int distanceFromBottom = sb.getMaximum() - sb.getValue() - sb.getVisibleAmount();
            stick = distanceFromBottom < 40;
        });

        root.add(scroll, "chat");
        root.add(buildWelcome(), "welcome");
        root.setBackground(AgentTheme.BG);
        root.setOpaque(true);
        add(root, BorderLayout.CENTER);
        cards.show(root, "welcome");
    }

    /** Welcome: the brand mark, the hour's greeting and four suggested missions. */
    private JComponent buildWelcome() {
        JPanel page = new Wide();
        page.setLayout(new GridBagLayout());
        page.setBorder(BorderFactory.createEmptyBorder(18, 28, 18, 28));

        JPanel box = new JPanel();
        box.setOpaque(false);
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));

        // Mark inside a rounded, glowing tile.
        JPanel tile = new JPanel(new GridBagLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(barfsuite.ui.Theme.alpha(AgentTheme.ACCENT, 0x1F));
                g2.fill(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 14, 14));
                g2.setColor(barfsuite.ui.Theme.alpha(AgentTheme.ACCENT, 0x40));
                g2.draw(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 14, 14));
                g2.setColor(AgentTheme.GLOW);
                // Ring inset by a pixel - the old (-1,-1) ring clipped on the edges.
                g2.draw(new java.awt.geom.RoundRectangle2D.Float(1, 1, getWidth() - 3, getHeight() - 3, 16, 16));
                g2.dispose();
                super.paintComponent(g);
            }
        };
        tile.setOpaque(false);
        tile.setPreferredSize(new Dimension(58, 58));
        tile.setMaximumSize(new Dimension(58, 58));
        tile.setAlignmentX(Component.CENTER_ALIGNMENT);
        tile.add(new JLabel(AgentIcons.agent(30, AgentTheme.ACCENT)));
        box.add(tile);
        box.add(Box.createVerticalStrut(14));

        JLabel greet = new JLabel(AgentTheme.greeting());
        greet.setFont(AgentTheme.HEADING);
        greet.setForeground(AgentTheme.TEXT);
        greet.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(greet);
        box.add(Box.createVerticalStrut(6));

        String subText = Lang.t(
                "Describe the mission, pick a playbook or navigate the target - traffic stays under your control.",
                "Descreva a missão, escolha um playbook ou navegue no alvo - o tráfego fica sob seu controle.");
        JLabel sub = new JLabel("<html><div style=\"text-align:center;\">" + subText + "</div></html>") {
            @Override public Dimension getPreferredSize() {
                // Height follows the wrap at the real width - the old hard 60px
                // max clipped the second line on narrow windows.
                return htmlPref(this, Math.max(320, clamped(avail() - 100)));
            }
            @Override public Dimension getMaximumSize() {
                return getPreferredSize();
            }
        };
        sub.setFont(AgentTheme.UI);
        sub.setForeground(AgentTheme.MUTED);
        sub.setAlignmentX(Component.CENTER_ALIGNMENT);
        sub.setToolTipText(subText);
        box.add(sub);
        box.add(Box.createVerticalStrut(22));

        JPanel grid = new JPanel(new GridLayout(2, 2, 10, 10)) {
            @Override public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                d.width = Math.max(320, clamped(avail() - 60));
                return d;
            }
            @Override public Dimension getMaximumSize() {
                return new Dimension(Math.max(320, clamped(avail() - 60)), getPreferredSize().height);
            }
        };
        grid.setOpaque(false);
        for (String[] s : SUGGESTIONS) grid.add(new SuggestCard(s[0], s[1]));
        JPanel gridWrap = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
        gridWrap.setOpaque(false);
        gridWrap.add(grid);
        gridWrap.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(gridWrap);
        box.add(Box.createVerticalGlue());
        page.add(box);
        return page;
    }

    private static final String[][] SUGGESTIONS = {
            {Lang.t("Map the target", "Mapear alvo"),
             Lang.t("Navigate to the target, map the routes and enumerate the visible attack surfaces.",
                     "Navegue até o alvo, mapeie as rotas e enumere as superfícies de ataque visíveis.")},
            {Lang.t("Intercept the login", "Interceptar login"),
             Lang.t("Arm intercept at the request stage and pause the next login POST for my review.",
                     "Arme intercept no estágio de request e pause o próximo POST de login para eu revisar.")},
            {Lang.t("Replay with a payload", "Replay com payload"),
             Lang.t("Replay the last captured request with a test payload in the vulnerable parameter.",
                     "Replay o último request capturado com um payload de teste no parâmetro vulnerável.")},
            {Lang.t("Report", "Relatório"),
             Lang.t("Consolidate this mission's findings into a report with evidence from the captured flows.",
                     "Consolide os achados desta missão em um relatório com evidências dos flows capturados.")}
    };

    private final class SuggestCard extends AgentTheme.Card {
    public static final long serialVersionUID = -4202408279140562664L;
        SuggestCard(String title, String text) {
            super(AgentTheme.CARD, AgentTheme.BORDER);
            hover();
            setLayout(new BorderLayout(0, 3));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
            JLabel head = new JLabel("<html>" + AgentTheme.esc(title)
                    + " <span style=\"color:" + AgentTheme.hex(AgentTheme.FAINT) + "\">&#8599;</span></html>");
            head.setFont(AgentTheme.UI_BOLD);
            head.setForeground(AgentTheme.TEXT);
            add(head, BorderLayout.NORTH);
            // Pin the HTML to the card's inner width so wrapped lines claim height
            // (unpinned, GridLayout clips every line after the first).
            JLabel desc = new JLabel("<html>" + AgentTheme.esc(clip(text, 110)) + "</html>") {
                @Override public Dimension getPreferredSize() {
                    return htmlPref(this, suggestDescWidth());
                }
            };
            desc.setFont(AgentTheme.UI_SMALL);
            desc.setForeground(AgentTheme.MUTED);
            add(desc, BorderLayout.CENTER);
            addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (hooks != null) hooks.onSuggest(text);
                }
            });
        }

        @Override public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            d.width = (int) ((Math.max(320, clamped(avail() - 60)) - 10) / 2.0);
            return d;
        }
    }

    // ── width-tracking panel ──────────────────────────────────────────────────

    /** Column whose width follows the viewport so wrapped text reflows. */
    private class Wide extends JPanel {
    public static final long serialVersionUID = 6285421002562892752L;
        Wide() {
            setOpaque(false);
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        }

        @Override public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            d.width = avail();
            return d;
        }

        @Override public Dimension getMaximumSize() {
            Dimension d = getPreferredSize();
            return new Dimension(Integer.MAX_VALUE, d.height);
        }
    }

    private int avail() {
        // The scroll/viewport are this panel's children, not ancestors - resolve
        // the width from a column that lives inside the viewport (as availOf does).
        for (Container p = entriesBox.getParent(); p != null; p = p.getParent()) {
            if (p instanceof JViewport v) return Math.max(260, v.getWidth() - 56);
        }
        return 320;
    }

    private static int availOf(Component c) {
        for (Container p = c.getParent(); p != null; p = p.getParent()) {
            if (p instanceof JViewport) return Math.max(240, ((JViewport) p).getWidth() - 60);
        }
        return 300;
    }

    // ── stream throttle ───────────────────────────────────────────────────────

    private void schedule(Runnable r) {
        synchronized (dirty) {
            dirty.add(r);
        }
        if (!repainter.isRunning()) repainter.start();
    }

    private void flushDirty() {
        List<Runnable> batch;
        synchronized (dirty) {
            batch = new ArrayList<>(dirty);
            dirty.clear();
        }
        for (Runnable r : batch) r.run();
    }

    // ── entry model ───────────────────────────────────────────────────────────

    private abstract static class Entry {
        JComponent view;
        abstract void refresh();
    }

    /** Anything a stream.chunk draft renders into (thought panel or text view). */
    private interface DraftView {
        void setText(String s);
        void relayout();
        JComponent component();
    }

    /** stream.chunk buffer (per partId). */
    private static final class Draft {
        final String partId;
        String channel;
        final StringBuilder text = new StringBuilder();
        String assistantMessageId;
        DraftView view;
        /** A setText is queued on the throttle; more chunks only extend the text. */
        boolean pending;

        Draft(String partId, String channel) {
            this.partId = partId;
            this.channel = channel;
        }

        boolean isThought() { return "thought".equals(channel) || "reasoning".equals(channel); }
    }

    // ── text views ────────────────────────────────────────────────────────────

    /**
     * Make a text view selectable and copyable: focus to take a caret, visible
     * caret + theme selection tint, and a right-click "Copiar" (copies the
     * selection, or the whole text when nothing is selected). Ctrl+C also works
     * once the view has focus. Non-editable views default to unfocusable, which
     * silently blocked selection in the chat.
     */
    private static void makeCopyable(JTextComponent t) {
        t.setFocusable(true);
        t.setCaretColor(AgentTheme.TEXT);
        t.setSelectionColor(barfsuite.ui.Theme.alpha(AgentTheme.ACCENT, 0x50));
        t.setSelectedTextColor(AgentTheme.TEXT);
        JMenuItem copy = new JMenuItem(Lang.t("Copy", "Copiar"));
        copy.addActionListener(e -> {
            if (t.getSelectionStart() != t.getSelectionEnd()) {
                t.copy();
            } else {
                String all = t.getText();
                if (!all.isEmpty()) Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(all), null);
            }
        });
        JPopupMenu pm = new JPopupMenu();
        pm.add(copy);
        pm.addPopupMenuListener(new PopupMenuListener() {
            @Override public void popupMenuWillBecomeVisible(PopupMenuEvent e) {
                copy.setEnabled(t.getSelectionStart() != t.getSelectionEnd() || !t.getText().isEmpty());
            }
            @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent e) { }
            @Override public void popupMenuCanceled(PopupMenuEvent e) { }
        });
        t.setComponentPopupMenu(pm);
    }

    /** HTML-rendered text whose width tracks the viewport (wraps, reflows). */
    private static class TextView extends JComponent implements DraftView {
    public static final long serialVersionUID = -8454328656758180965L;
        final JTextPane pane;
        boolean caret;

        TextView() {
            setLayout(new BorderLayout());
            setOpaque(false);
            pane = new JTextPane();
            pane.setEditable(false);
            pane.setOpaque(false);
            pane.setBorder(BorderFactory.createEmptyBorder());
            pane.setMargin(new Insets(0, 0, 0, 0));
            pane.setEditorKit(darkKit());
            pane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
            // Honoring display properties also honours the L&F foreground
            // (#333333) over the CSS rule - dark text on the dark theme.
            pane.setForeground(AgentTheme.TEXT);
            makeCopyable(pane);
            add(pane, BorderLayout.CENTER);
        }

        @Override public void setText(String s) {
            pane.setText(wrap(s, caret));
            relayout();
        }

        @Override public void relayout() {
            revalidate();
            repaint();
        }

        @Override public JComponent component() { return this; }

        @Override public Dimension getPreferredSize() {
            int w = availOf(this);
            View v = pane.getUI().getRootView(pane);
            v.setSize(w, 0);
            int h = (int) Math.ceil(v.getPreferredSpan(View.Y_AXIS)) + 2;
            return new Dimension(w, h);
        }

        @Override public Dimension getMinimumSize() { return new Dimension(60, 18); }

        @Override public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    private static String wrap(String body, boolean caret) {
        String html = md(body);
        if (caret) html += " <span style=\"color:" + AgentTheme.hex(AgentTheme.ACCENT)
                + ";font-family:monospaced\">&#9612;</span>";
        return "<html><head></head><body>" + html + "</body></html>";
    }

    /** The console's dark HTML kit - same recipe as Theme.htmlKit, agent palette. */
    private static HTMLEditorKit darkKit() {
        HTMLEditorKit kit = new HTMLEditorKit();
        StyleSheet ss = new StyleSheet();
        ss.addRule("body { color: " + css(AgentTheme.TEXT) + "; font-family: Dialog; font-size: "
                + (barfsuite.ui.Theme.FONT_SIZE + 1) + "pt; }");
        ss.addRule("b, strong { color: " + css(AgentTheme.TEXT) + "; }");
        ss.addRule("a { color: " + css(AgentTheme.ACCENT) + "; }");
        ss.addRule("code { font-family: monospaced; color: " + css(AgentTheme.TOOL) + "; font-size: "
                + barfsuite.ui.Theme.FONT_SIZE + "pt; }");
        ss.addRule("pre { font-family: monospaced; color: " + css(AgentTheme.TEXT) + "; }");
        kit.setStyleSheet(ss);
        return kit;
    }

    private static String css(Color c) {
        return "#" + String.format("%06X", c.getRGB() & 0xFFFFFF);
    }

    /**
     * Lightweight markdown → clean HTML, line by line: headings (#..), lists,
     * tables, quotes, rules, code fences and inline (bold/italic/code/links).
     * Everything is escaped BEFORE the conversions - what the AI sends never
     * breaks the HTML nor leaks as a raw "##".
     */
    private static String md(String s) {
        String e = AgentTheme.esc(s == null ? "" : s);
        StringBuilder out = new StringBuilder();
        StringBuilder table = new StringBuilder();
        boolean inPre = false;
        String list = null;   // "ul" | "ol" | null - the open list, if any
        for (String line : e.split("\n", -1)) {
            String t = line.trim();
            if (t.startsWith("```")) {
                flushTable(table, out);
                if (list != null) { out.append("</").append(list).append(">"); list = null; }
                out.append(inPre ? "</pre>" : "<pre>");
                inPre = !inPre;
                continue;
            }
            if (inPre) { out.append(line).append('\n'); continue; }
            // A markdown table: pipe rows collected until a non-pipe line ends it.
            if (t.startsWith("|") && t.endsWith("|") && t.length() > 2) {
                if (list != null) { out.append("</").append(list).append(">"); list = null; }
                if (t.matches("\\|\\s*:?-{2,}\\s*(\\|\\s*:?-{2,}\\s*)*\\|?")) continue; // the dashes row
                table.append("<tr>");
                for (String cell : t.substring(1, t.length() - 1).split("\\|", -1)) {
                    table.append("<td>").append(inline(cell.trim())).append("</td>");
                }
                table.append("</tr>");
                continue;
            }
            flushTable(table, out);
            if (t.isEmpty()) {
                if (list != null) { out.append("</").append(list).append(">"); list = null; }
                continue;
            }
            if (t.matches("-{3,}|\\*{3,}|_{3,}")) {
                if (list != null) { out.append("</").append(list).append(">"); list = null; }
                out.append("<hr>");
                continue;
            }
            if (t.matches("#{1,6}\\s+.+")) {
                if (list != null) { out.append("</").append(list).append(">"); list = null; }
                int level = t.indexOf(' '); // 1-6 hashes → the first space's index
                String txt = t.substring(level + 1);
                out.append(level <= 2 ? "<big><b>" : "<b>").append(inline(txt))
                        .append(level <= 2 ? "</b></big>" : "</b>").append("<br>");
                continue;
            }
            if (t.matches("[-*•]\\s+.+")) {
                if (!"ul".equals(list)) {
                    if (list != null) out.append("</").append(list).append(">");
                    out.append("<ul>");
                    list = "ul";
                }
                out.append("<li>").append(inline(t.substring(2))).append("</li>");
                continue;
            }
            if (t.matches("\\d+\\.\\s+.+")) {
                if (!"ol".equals(list)) {
                    if (list != null) out.append("</").append(list).append(">");
                    out.append("<ol>");
                    list = "ol";
                }
                out.append("<li>").append(inline(t.substring(t.indexOf(' ') + 1))).append("</li>");
                continue;
            }
            if (t.startsWith("&gt;")) {
                if (list != null) { out.append("</").append(list).append(">"); list = null; }
                out.append("<i style=\"color:").append(css(AgentTheme.MUTED)).append("\">")
                        .append(inline(t.substring(4).trim())).append("</i><br>");
                continue;
            }
            if (list != null) { out.append("</").append(list).append(">"); list = null; }
            out.append(inline(t)).append("<br>");
        }
        flushTable(table, out);
        if (list != null) out.append("</").append(list).append(">");
        if (inPre) out.append("</pre>");
        return out.toString();
    }

    /** Emits the collected pipe rows as one bordered table, the first row as the header. */
    private static void flushTable(StringBuilder table, StringBuilder out) {
        if (table.length() == 0) return;
        String[] rows = table.toString().split("(?<=</tr>)");
        StringBuilder html = new StringBuilder("<table border=\"1\" cellpadding=\"3\" cellspacing=\"0\">");
        boolean first = true;
        for (String row : rows) {
            if (row.trim().isEmpty()) continue;
            html.append(first
                    ? row.replace("<td>", "<th>").replace("</td>", "</th>")
                    : row).append('\n');
            first = false;
        }
        html.append("</table><br>");
        out.append(html);
        table.setLength(0);
    }

    private static String inline(String e) {
        e = e.replaceAll("`([^`]+)`", "<code>$1</code>");
        e = e.replaceAll("\\*\\*([^*]+)\\*\\*", "<b>$1</b>");
        e = e.replaceAll("__([^_]+)__", "<b>$1</b>");
        e = e.replaceAll("\\*(\\S(?:[^*]*\\S)?)\\*", "<i>$1</i>");
        e = e.replaceAll("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)", "<a href=\"$2\">$1</a>");
        return e;
    }

    // ── user bubble ───────────────────────────────────────────────────────────

    private final class UserEntry extends Entry {
        final String id;
        String text;
        boolean steered;
        JPanel view;

        UserEntry(String id, String text) { this.id = id; this.text = text == null ? "" : text; }

        /** The bubble html: the steer marker rides above a steered message. */
        private String html() {
            String warn = String.format("#%06X", AgentTheme.WARN.getRGB() & 0xFFFFFF);
            return "<html>" + (steered
                    ? "<span style=\"color:" + warn + "\">&#8618; steered into the live turn</span><br>"
                    : "") + md(text) + "</html>";
        }

        void build() {
            view = new JPanel(new BorderLayout()) {
                @Override public Dimension getPreferredSize() {
                    Dimension d = super.getPreferredSize();
                    d.width = avail();
                    return d;
                }
                @Override public Dimension getMaximumSize() {
                    return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
                }
            };
            view.setOpaque(false);
            JLabel bubble = new JLabel(html()) {
                @Override public Dimension getPreferredSize() {
                    // EVERY user bubble measures its wrap at the real column
                    // width (htmlPref): the HTML view's natural span is
                    // unreliable (it can come back as the narrow width the view
                    // was last laid out at), which squeezed long operator
                    // messages into a vertical strip. Text flows horizontally,
                    // queued, steered or plain.
                    int maxW = Math.max(200, (int) (avail() * 0.62));
                    return htmlPref(this, maxW);
                }
            };
            bubble.setFont(AgentTheme.UI);
            bubble.setForeground(AgentTheme.TEXT);
            bubble.setVerticalAlignment(SwingConstants.TOP);
            JPanel pad = new JPanel(new BorderLayout()) {
                @Override protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    int w = getWidth() - 1, h = getHeight() - 1;
                    g2.setPaint(new GradientPaint(0, 0, AgentTheme.TINT_USER, w, h, AgentTheme.TINT_THOUGHT));
                    g2.fill(new java.awt.geom.RoundRectangle2D.Float(0, 0, w, h, AgentTheme.RADIUS, AgentTheme.RADIUS));
                    // Hairline derived from TEXT so a light theme follows along.
                    g2.setColor(barfsuite.ui.Theme.alpha(AgentTheme.TEXT, 0x1A));
                    g2.draw(new java.awt.geom.RoundRectangle2D.Float(0, 0, w, h, AgentTheme.RADIUS, AgentTheme.RADIUS));
                    g2.dispose();
                    super.paintComponent(g);
                }
            };
            pad.setOpaque(false);
            pad.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
            // JLabels don't select - a right-click copies the message verbatim.
            JMenuItem copyMsg = new JMenuItem(Lang.t("Copy message", "Copiar mensagem"));
            copyMsg.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(UserEntry.this.text), null));
            JPopupMenu pmMsg = new JPopupMenu();
            pmMsg.add(copyMsg);
            pad.setComponentPopupMenu(pmMsg);
            pad.add(bubble, BorderLayout.CENTER);
            view.add(pad, BorderLayout.EAST);
        }

        @Override void refresh() {
            if (view == null) { build(); return; }
            for (Component c : view.getComponents()) {
                if (c instanceof JPanel jp && jp.getComponentCount() > 0
                        && jp.getComponent(0) instanceof JLabel l) {
                    l.setText(html());
                }
            }
            view.revalidate();
            view.repaint();
        }
    }

    // ── assistant message ─────────────────────────────────────────────────────

    private final class AssistantEntry extends Entry {
        final String id;
        final StringBuilder text = new StringBuilder();
        boolean error;
        boolean interrupted;
        long durationMs = -1;
        String model;
        TextView tv;
        JPanel box;
        JLabel footer;

        AssistantEntry(String id, String initial, Map<String, Object> msg) {
            this.id = id;
            text.append(initial);
            applyFlags(msg);
        }

        void applyFlags(Map<String, Object> msg) {
            error = Boolean.TRUE.equals(msg.get("error"));
            interrupted = Boolean.TRUE.equals(msg.get("interrupted"));
            Number dur = num(msg.get("durationMs"));
            durationMs = dur == null ? -1 : dur.longValue();
            model = str(msg.get("model"));
        }

        void setFrom(Map<String, Object> msg, String newText) {
            applyFlags(msg);
            text.setLength(0);
            text.append(newText);
        }

        void build() {
            box = new JPanel(new BorderLayout(0, 2)) {
                @Override public Dimension getPreferredSize() {
                    Dimension d = super.getPreferredSize();
                    d.width = avail();
                    return d;
                }
                @Override public Dimension getMaximumSize() {
                    return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
                }
            };
            box.setOpaque(error);
            box.setBackground(barfsuite.ui.Theme.alpha(AgentTheme.ERROR, 0x1A));
            box.setBorder(error
                    ? BorderFactory.createLineBorder(barfsuite.ui.Theme.alpha(AgentTheme.ERROR, 0x66))
                    : null);
            tv = new TextView();
            box.add(tv, BorderLayout.CENTER);
            footer = new JLabel();
            footer.setFont(AgentTheme.UI_SMALL);
            footer.setForeground(AgentTheme.FAINT);
            box.add(footer, BorderLayout.SOUTH);
            view = box;
            refresh();
        }

        @Override void refresh() {
            if (box == null) { build(); return; }
            tv.setText(text.toString());
            StringBuilder f = new StringBuilder();
            if (interrupted) f.append(Lang.t("\u25A0 interrupted by the operator", "\u25A0 interrompido pelo operador"));
            if (durationMs >= 0) {
                if (f.length() > 0) f.append("  ·  ");
                if (model != null && !model.isBlank()) f.append(model).append(" · ");
                f.append(String.format(Locale.ROOT, "%.1fs", durationMs / 1000.0));
            }
            footer.setVisible(f.length() > 0);
            footer.setText(f.toString());
            box.revalidate();
            box.repaint();
        }
    }

    // ── thinking (live draft or replayed reasoning part) ──────────────────────

    private final class ThinkEntry extends Entry {
        final String id;
        final StringBuilder text;
        ThinkView tv;

        ThinkEntry(String id, StringBuilder text) {
            this.id = id;
            this.text = text;
        }

        void build() {
            tv = new ThinkView(text, id);
            // The view's constructor never seeds its body from the shared
            // text: restored missions and finished turns rendered an empty
            // Thinking body even though the reasoning was on disk.
            tv.setText(text.toString());
            view = tv;
        }

        @Override void refresh() {
            if (tv == null) { build(); return; }
            tv.setText(text.toString());
        }
    }

    /** "◈ Thinking" collapsible - live reasoning, muted violet italic. */
    private final class ThinkView extends JPanel implements DraftView {
    public static final long serialVersionUID = -3974134491518639041L;
        final StringBuilder text;
        private final String stateKey;
        boolean open;
        private final JTextArea body;
        private final JScrollPane bodyScroll;
        private final JLabel showLabel;

        ThinkView(StringBuilder shared, String stateKey) {
            this.text = shared;
            this.stateKey = stateKey;
            this.open = stateKey == null || !collapsedThinks.contains(stateKey);
            setLayout(new BorderLayout());
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
            setBorder(new javax.swing.border.AbstractBorder() {
                @Override public Insets getBorderInsets(Component c, Insets in) { in.set(1, 1, 1, 1); return in; }
                @Override public Insets getBorderInsets(Component c) { return getBorderInsets(c, new Insets(0, 0, 0, 0)); }
                @Override public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g2.setColor(AgentTheme.BORDER);
                    g2.draw(new java.awt.geom.RoundRectangle2D.Float(x, y, w - 1, h - 1, AgentTheme.RADIUS, AgentTheme.RADIUS));
                    g2.dispose();
                }
            });

            JPanel head = new JPanel(new BorderLayout()) {
                @Override protected void paintComponent(Graphics g) {
                    if (isEnabled()) { /* hover tint handled by children */ }
                    super.paintComponent(g);
                }
            };
            head.setOpaque(false);
            head.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
            head.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            JPanel headLeft = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            headLeft.setOpaque(false);
            JLabel tag = new JLabel(Lang.t("\u25C8 Thinking", "\u25C8 Pensando"));
            tag.setFont(AgentTheme.UI_SMALL);
            tag.setForeground(AgentTheme.MUTED);
            headLeft.add(tag);
            headLeft.add(new PulseDot(AgentTheme.FAINT));
            head.add(headLeft, BorderLayout.WEST);
            showLabel = new JLabel(Lang.t("hide", "ocultar"));
            showLabel.setFont(AgentTheme.UI_SMALL);
            showLabel.setForeground(AgentTheme.FAINT);
            head.add(showLabel, BorderLayout.EAST);
            add(head, BorderLayout.NORTH);

            body = new JTextArea();
            body.setEditable(false);
            body.setOpaque(false);
            makeCopyable(body);
            body.setLineWrap(true);
            body.setWrapStyleWord(true);
            body.setFont(AgentTheme.UI.deriveFont(Font.ITALIC, (float) AgentTheme.UI_SMALL.getSize()));
            body.setForeground(AgentTheme.THOUGHT);
            bodyScroll = new JScrollPane(body,
                    ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                    ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            bodyScroll.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(1, 0, 0, 0, AgentTheme.BORDER_SOFT),
                    BorderFactory.createEmptyBorder(4, 10, 4, 8)));
            bodyScroll.setOpaque(false);
            bodyScroll.getViewport().setOpaque(false);
            bodyScroll.getVerticalScrollBar().setUI(new AgentTheme.DarkScrollBar());
            // Same budget the open formula grants the body - keeps short thoughts
            // from growing a scrollbar their content doesn't need.
            bodyScroll.setPreferredSize(new Dimension(100, Math.min(260, 44 + body.getPreferredSize().height)));
            add(bodyScroll, BorderLayout.CENTER);

            MouseAdapter toggle = new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) { setOpen(!open); }
            };
            head.addMouseListener(toggle);
            applyOpen();
        }

        @Override public void setText(String s) {
            body.setText(s);
            if (open) SwingUtilities.invokeLater(() -> {
                JScrollBar sb = bodyScroll.getVerticalScrollBar();
                // Stick to the bottom only while the operator is already near
                // it: yanking the view down on every chunk made the start of
                // the reasoning unreadable while it streamed.
                int dist = sb.getMaximum() - sb.getValue() - sb.getVisibleAmount();
                if (dist < 40) sb.setValue(sb.getMaximum());
            });
        }

        @Override public void relayout() {
            revalidate();
            repaint();
        }

        @Override public JComponent component() { return this; }

        void setOpen(boolean o) {
            open = o;
            if (stateKey != null) {
                if (o) collapsedThinks.remove(stateKey);
                else collapsedThinks.add(stateKey);
            }
            applyOpen();
        }

        private void applyOpen() {
            bodyScroll.setVisible(open);
            showLabel.setText(open ? Lang.t("hide", "ocultar") : Lang.t("show", "mostrar"));
            revalidate();
            repaint();
        }

        /** Wrapped height of the body measured at a width, cached per text so
         *  repeated layout passes in one tick return one stable number. */
        private int measuredW = -1, measuredLen = -1, measuredHash = -1, measuredH = -1;

        private int wrappedBodyHeight(int w) {
            int hash = text.hashCode();
            if (w != measuredW || text.length() != measuredLen || hash != measuredHash) {
                measuredHash = hash;
                // Measure through the text view, never by mutating the body:
                // a setSize here fires a revalidate inside a layout pass and
                // the wrap oscillating at the boundary shakes the transcript.
                javax.swing.text.View v = body.getUI().getRootView(body);
                v.setSize(w, Short.MAX_VALUE);
                measuredH = (int) Math.ceil(v.getPreferredSpan(javax.swing.text.View.Y_AXIS));
                measuredW = w;
                measuredLen = text.length();
            }
            return measuredH;
        }

        @Override public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            d.width = avail();
            // Grows with the interface font; identical height at the 13px reference.
            if (!open) {
                d.height = barfsuite.ui.Ui.tall(24);
            } else {
                // 36 covers head + scroll borders; 30 left the viewport a couple of
                // pixels short and made short thoughts scroll. Measured at the
                // real column width (zero on a replay's first pass would stick
                // the panel at one line forever).
                int w = Math.max(60, d.width - 22);
                d.height = Math.min(260, 44 + wrappedBodyHeight(w));
            }
            return d;
        }

        @Override public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    /** A pulsing dot drawn in a fixed cell - ring + core, sized like AgentTheme.liveDot. */
    private static final class PulseDot extends JComponent {
    public static final long serialVersionUID = -1229285813816851094L;
        private final Color color;
        PulseDot(Color color) {
            this.color = color;
            setPreferredSize(new Dimension(12, 14));
            setOpaque(false);
            AgentTheme.registerPulse(this); // register once, at construction - not in paint
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            float phase = (float) ((System.nanoTime() / 130_000_000L) % 10) / 10f;
            float alpha = 0.35f + 0.65f * Math.abs(phase * 2f - 1f);
            g2.setColor(barfsuite.ui.Theme.alpha(color, (int) (alpha * 90)));
            g2.fillOval(2, 3, 9, 9); // ring
            g2.setColor(barfsuite.ui.Theme.alpha(color, (int) (alpha * 255)));
            g2.fillOval(3, 4, 7, 7); // core
            g2.dispose();
        }
    }

    // ── streaming text (draft) ────────────────────────────────────────────────

    private final class StreamTextView extends TextView {
    public static final long serialVersionUID = -986729264609351033L;
        StreamTextView() { caret = true; }
    }

    // ── tool rows ─────────────────────────────────────────────────────────────

    private final class ToolEntry extends Entry {
        final String callId;
        final String toolName;
        String phase = "scheduled";
        Map<String, Object> input;
        String output;
        String error;
        long durationMs = -1;
        boolean autoOpened;
        JComponent view;

        ToolEntry(String callId, String toolName) {
            this.callId = callId;
            this.toolName = toolName == null ? "" : toolName;
        }

        boolean isRunning() { return "started".equals(phase); }

        void build() {
            view = "flag_flow".equals(toolName) ? new FindingView(this) : new ToolRowView(this);
        }

        @Override void refresh() {
            if (view == null) build();
            if (view instanceof ToolRowView tr) {
                if (tr.entry.isRunning() && !autoOpened) {
                    autoOpened = true;
                    tr.setOpen(true);
                } else if (autoOpened && "completed".equals(phase)) {
                    tr.setOpen(false);
                }
                // A tool that failed after the auto-open collapsed again must
                // come back open: the error body is the reason it failed.
                else if (autoOpened && "failed".equals(phase)) tr.setOpen(true);
                tr.headerRefresh();
            } else if (view instanceof FindingView fv) {
                fv.refresh();
            }
        }
    }

    private final class ToolRowView extends JPanel {
    public static final long serialVersionUID = 646965995265865316L;
        final ToolEntry entry;
        private final JPanel header;
        private final JLabel glyph = new JLabel();
        private final JLabel name = new JLabel();
        private final JLabel args = new JLabel();
        private final JLabel dur = new JLabel();
        private final JLabel chev = new JLabel("▸");
        private final JTextArea body = new JTextArea();
        private final JScrollPane bodyScroll;
        private final JButton more = new JButton(Lang.t("show all", "mostrar tudo"));
        private String fullBody = "";
        private boolean open;

        ToolRowView(ToolEntry entry) {
            this.entry = entry;
            setLayout(new BorderLayout());
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);

            header = new JPanel(new BorderLayout(6, 0)) {
                @Override protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    int w = getWidth() - 1, h = getHeight() - 1;
                    if ("failed".equals(entry.phase)) {
                        g2.setColor(AgentTheme.TINT_BAD);
                        g2.fill(new java.awt.geom.RoundRectangle2D.Float(0, 0, w, h, AgentTheme.RADIUS_SMALL, AgentTheme.RADIUS_SMALL));
                        g2.setColor(barfsuite.ui.Theme.alpha(AgentTheme.ERROR, 0x66));
                        g2.draw(new java.awt.geom.RoundRectangle2D.Float(0, 0, w, h, AgentTheme.RADIUS_SMALL, AgentTheme.RADIUS_SMALL));
                    }
                    g2.dispose();
                    super.paintComponent(g);
                }
            };
            header.setOpaque(false);
            header.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 6));
            header.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

            JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 1));
            left.setOpaque(false);
            name.setFont(AgentTheme.MONO_SMALL);
            args.setFont(AgentTheme.MONO_SMALL);
            args.setForeground(AgentTheme.MUTED);
            left.add(glyph);
            left.add(name);
            left.add(args);
            header.add(left, BorderLayout.CENTER);

            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 1));
            right.setOpaque(false);
            dur.setFont(AgentTheme.MONO_SMALL);
            dur.setForeground(AgentTheme.FAINT);
            chev.setFont(AgentTheme.UI_SMALL);
            chev.setForeground(AgentTheme.FAINT);
            right.add(dur);
            right.add(chev);
            header.add(right, BorderLayout.EAST);
            add(header, BorderLayout.NORTH);

            body.setEditable(false);
            body.setLineWrap(true);
            body.setWrapStyleWord(true);
            body.setFont(AgentTheme.MONO_SMALL);
            body.setForeground(AgentTheme.TEXT);
            body.setOpaque(false);
            bodyScroll = new JScrollPane(body,
                    ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                    ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            bodyScroll.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, AgentTheme.BORDER_SOFT));
            bodyScroll.getViewport().setBackground(AgentTheme.BG);
            bodyScroll.setOpaque(true);
            bodyScroll.getVerticalScrollBar().setUI(new AgentTheme.DarkScrollBar());
            bodyScroll.setPreferredSize(new Dimension(100, 180));
            bodyScroll.setVisible(false);
            add(bodyScroll, BorderLayout.CENTER);

            more.setFont(AgentTheme.UI_SMALL);
            more.setFocusable(false);
            more.setContentAreaFilled(false);
            more.setBorderPainted(false);
            more.setForeground(AgentTheme.ACCENT);
            more.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            more.addActionListener(e -> showAllDialog());
            more.setVisible(false);
            add(more, BorderLayout.SOUTH);

            header.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) { setOpen(!open); }
                @Override public void mouseEntered(MouseEvent e) { chev.setForeground(AgentTheme.TEXT); }
                @Override public void mouseExited(MouseEvent e) { chev.setForeground(AgentTheme.FAINT); }
            });
        }

        void setOpen(boolean o) {
            open = o;
            boolean hasBody = !fullBody.isBlank();
            bodyScroll.setVisible(o && hasBody);
            chev.setText(o ? "▾" : "▸");
            revalidate();
            repaint();
            if (o && hasBody) settleBottom();
        }

        void headerRefresh() {
            String p = entry.phase;
            if ("started".equals(p)) {
                glyph.setIcon(AgentTheme.liveDot(AgentTheme.ACCENT, true));
                glyph.setText(null);
            } else {
                glyph.setIcon(null);
                switch (p == null ? "" : p) {
                    case "scheduled" -> { glyph.setText("○"); glyph.setForeground(AgentTheme.FAINT); }
                    case "completed" -> { glyph.setText("✓"); glyph.setForeground(AgentTheme.OK); }
                    case "failed" -> { glyph.setText("✖"); glyph.setForeground(AgentTheme.ERROR); }
                    default -> { glyph.setText("■"); glyph.setForeground(AgentTheme.MUTED); }
                }
            }
            name.setText(entry.toolName);
            name.setForeground("failed".equals(p) ? AgentTheme.ERROR : AgentTheme.TEXT);
            // HTML + esc(): args carry raw <, &, quotes - unescaped they inject
            // markup, and on a plain label esc() would paint literal entities.
            // &nbsp; keeps the gap two plain spaces would lose inside the HTML.
            args.setText(entry.input == null || entry.input.isEmpty()
                    ? "" : "<html>&nbsp;&nbsp;" + AgentTheme.esc(primaryArgs(entry.input)) + "</html>");
            // The row clips the args at narrow widths and the cap hides the
            // tail: the full invocation lives in the tooltip (the SQL payload
            // the operator sent has no other path back in the transcript).
            String fullArgs = entry.input == null || entry.input.isEmpty() ? null : primaryArgs(entry.input);
            args.setToolTipText(fullArgs == null || fullArgs.isBlank() ? null : AgentTheme.esc(fullArgs));
            dur.setText(entry.durationMs >= 0 && "completed".equals(p)
                    ? String.format(Locale.ROOT, "%.1fs", entry.durationMs / 1000.0) : "");
            String source = entry.output != null ? entry.output : entry.error != null ? entry.error : "";
            fullBody = prettyOutput(source);
            boolean hasBody = !fullBody.isBlank();
            String shown = capLines(fullBody, 1500);
            more.setVisible(hasBody && !fullBody.equals(shown));
            body.setText(shown);
            body.setCaretPosition(0);
            if (open && !hasBody) {
                open = false;
                bodyScroll.setVisible(false);
                chev.setText("▸");
            } else if (open) {
                bodyScroll.setVisible(true);
                int lines;
                try { lines = body.getLineCount(); } catch (RuntimeException ex) { lines = 8; }
                bodyScroll.setPreferredSize(new Dimension(100, Math.min(220, Math.max(40, lines * body.getFontMetrics(body.getFont()).getHeight() + 10))));
            }
            header.repaint();
            revalidate();
            repaint();
        }

        private void showAllDialog() {
            Window w = SwingUtilities.getWindowAncestor(AgentChatPanel.this);
            JDialog d = new JDialog(w, entry.toolName + Lang.t(" - full output", " - saída completa"),
                    Dialog.ModalityType.APPLICATION_MODAL);
            JTextArea ta = new JTextArea(fullBody, 30, 90);
            ta.setEditable(false);
            ta.setFont(AgentTheme.MONO_SMALL);
            ta.setForeground(AgentTheme.TEXT);
            ta.setBackground(AgentTheme.BG);
            ta.setCaretColor(AgentTheme.ACCENT);
            ta.setLineWrap(true);
            ta.setWrapStyleWord(true);
            JScrollPane sp = AgentTheme.scroll(ta, AgentTheme.BG);
            sp.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            JButton close = AgentTheme.button(Lang.t("Close", "Fechar"), null, AgentTheme.BtnStyle.GHOST);
            close.addActionListener(ev -> d.dispose());
            JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            btns.setBackground(AgentTheme.BG);
            btns.add(close);
            JPanel rootP = new JPanel(new BorderLayout());
            rootP.setBackground(AgentTheme.BG);
            rootP.add(sp, BorderLayout.CENTER);
            rootP.add(btns, BorderLayout.SOUTH);
            d.setContentPane(rootP);
            d.setSize(760, 560);
            d.setLocationRelativeTo(AgentChatPanel.this);
            // ESC closes the dialog: map the key once on the root pane's action.
            d.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                    .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "agent.chat.fulloutput.close");
            d.getRootPane().getActionMap().put("agent.chat.fulloutput.close", new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) { d.dispose(); }
            });
            d.setVisible(true);
        }

        @Override public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            d.width = avail();
            return d;
        }

        @Override public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    // ── finding card (flag_flow) ──────────────────────────────────────────────

    private final class FindingView extends JPanel {
    public static final long serialVersionUID = -2520819144773505054L;
        final ToolEntry entry;
        private final AgentTheme.Card card;
        private final JLabel title = new JLabel();
        private final JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        private final PayloadPeek payload = new PayloadPeek();
        private final NotePeek note = new NotePeek();

        FindingView(ToolEntry entry) {
            this.entry = entry;
            setOpaque(false);
            setLayout(new BorderLayout());
            setAlignmentX(Component.LEFT_ALIGNMENT);

            String sev = sevOf(entry.input);
            card = new AgentTheme.Card(AgentTheme.sevTint(sev), alpha(AgentTheme.sevColor(sev), 0x38));
            card.setLayout(new BorderLayout());
            add(card, BorderLayout.CENTER);

            JPanel head = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
            head.setOpaque(false);
            head.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, AgentTheme.BORDER_SOFT),
                    BorderFactory.createEmptyBorder(2, 10, 2, 8)));
            head.add(new JLabel(AgentIcons.alert(14, AgentTheme.ERROR)));
            title.setFont(AgentTheme.UI_BOLD);
            title.setForeground(AgentTheme.TEXT);
            head.add(title);
            head.add(AgentTheme.sevBadge(sev));
            head.add(right);
            card.add(head, BorderLayout.NORTH);

            JPanel bodyBox = new JPanel();
            bodyBox.setLayout(new BoxLayout(bodyBox, BoxLayout.Y_AXIS));
            bodyBox.setOpaque(false);
            bodyBox.setBorder(BorderFactory.createEmptyBorder(6, 10, 8, 10));
            bodyBox.add(payload);
            bodyBox.add(Box.createVerticalStrut(4));
            bodyBox.add(note);
            card.add(bodyBox, BorderLayout.CENTER);
        }

        void refresh() {
            Map<String, Object> in = entry.input;
            String t = in == null ? null : str(in.get("title"));
            // HTML label so the esc() protection of a user-supplied title renders.
            title.setText("<html>" + AgentTheme.esc(t == null || t.isBlank() ? Lang.t("Finding", "Achado") : t) + "</html>");
            // A title echoed from a page can carry "<html><img src=http://…>":
            // the tooltip manager renders that as HTML and the operator's
            // machine fetches the beacon on hover. Escaped, it is just text.
            title.setToolTipText(t == null || t.isBlank() ? null : AgentTheme.esc(t));
            String sev = sevOf(in);
            card.fill(AgentTheme.sevTint(sev)).line(alpha(AgentTheme.sevColor(sev), 0x38));
            boolean running = "scheduled".equals(entry.phase) || "started".equals(entry.phase);
            boolean failed = "failed".equals(entry.phase);
            right.removeAll();
            if (running) {
                JPanel w = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
                w.setOpaque(false);
                w.add(new PulseDot(AgentTheme.ERROR));
                JLabel s = new JLabel(Lang.t("flagging...", "sinalizando..."));
                s.setFont(AgentTheme.UI_SMALL);
                s.setForeground(AgentTheme.FAINT);
                w.add(s);
                right.add(w);
            } else if (failed) {
                JLabel s = new JLabel(Lang.t("failed", "falhou"));
                s.setFont(AgentTheme.UI_SMALL);
                s.setForeground(AgentTheme.ERROR);
                right.add(s);
            } else if (hooks != null && hooks.canOpenFlow()) {
                String flowId = in == null ? "" : str(in.get("id"));
                JButton b = AgentTheme.button(Lang.t("view in traffic", "ver no tráfego"),
                        AgentIcons.flow(12, AgentTheme.MUTED), AgentTheme.BtnStyle.GHOST);
                b.setFont(AgentTheme.UI_SMALL);
                b.setToolTipText(Lang.t("Open the highlighted flow in the Traffic tab", "Abrir o flow destacado na aba Tráfego"));
                b.addActionListener(e -> hooks.onOpenFlow(flowId));
                right.add(b);
            }
            payload.setPayload(in == null ? null : str(in.get("payload")), sev);
            note.setNote(in == null ? null : str(in.get("note")));
            revalidate();
            repaint();
        }

        @Override public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            d.width = avail();
            return d;
        }

        @Override public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    /** One-line payload preview that expands to the full block. */
    private final class PayloadPeek extends JPanel {
    public static final long serialVersionUID = -5861930120810534021L;
        private String text;
        private String sev = "info";
        private boolean open;
        private final JPanel wrap = new JPanel(new BorderLayout());

        PayloadPeek() {
            super(new BorderLayout());
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
            add(wrap, BorderLayout.CENTER);
        }

        void setPayload(String text, String sev) {
            this.text = text;
            this.sev = sev;
            render();
        }

        private void render() {
            wrap.removeAll();
            if (text == null || text.isBlank()) {
                revalidate();
                repaint();
                return;
            }
            boolean single = !text.contains("\n") && text.length() <= 88;
            if (open || single) {
                JPanel block = new JPanel(new BorderLayout()) {
                    @Override protected void paintComponent(Graphics g) {
                        Graphics2D g2 = (Graphics2D) g.create();
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        g2.setColor(AgentTheme.sevTint(sev));
                        g2.fill(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 6, 6));
                        g2.setColor(alpha(AgentTheme.sevColor(sev), 0x30));
                        g2.draw(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 6, 6));
                        g2.dispose();
                        super.paintComponent(g);
                    }
                };
                block.setOpaque(false);
                JPanel cap = new JPanel(new BorderLayout());
                cap.setOpaque(false);
                cap.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, AgentTheme.BORDER_SOFT),
                        BorderFactory.createEmptyBorder(1, 8, 1, 8)));
                JLabel tag = new JLabel(Lang.t("payload used", "payload usado"));
                tag.setFont(AgentTheme.UI_SMALL.deriveFont(Font.BOLD, 9f));
                tag.setForeground(AgentTheme.FAINT);
                cap.add(tag, BorderLayout.WEST);
                if (!single) {
                    JButton fold = new JButton(Lang.t("collapse", "recolher"));
                    fold.setFont(AgentTheme.UI_SMALL);
                    fold.setForeground(AgentTheme.FAINT);
                    fold.setFocusable(false);
                    fold.setContentAreaFilled(false);
                    fold.setBorderPainted(false);
                    fold.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    fold.addActionListener(e -> { open = false; render(); });
                    cap.add(fold, BorderLayout.EAST);
                }
                block.add(cap, BorderLayout.NORTH);
                JTextArea ta = new JTextArea(text);
                ta.setEditable(false);
                ta.setFocusable(false);
                ta.setLineWrap(true);
                ta.setWrapStyleWord(true);
                ta.setFont(AgentTheme.MONO_SMALL);
                ta.setForeground(AgentTheme.TEXT);
                ta.setOpaque(false);
                JScrollPane sp = new JScrollPane(ta,
                        ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
                sp.setBorder(BorderFactory.createEmptyBorder(2, 8, 4, 8));
                sp.setOpaque(false);
                sp.getViewport().setOpaque(false);
                sp.getVerticalScrollBar().setUI(new AgentTheme.DarkScrollBar());
                // Measure the wrapped height at the real width - the raw pref with
                // lineWrap is taken at width 0 and clips lines.
                int wrapW = Math.max(80, avail() - 36); // body insets 10+10, scroll padding 8+8
                ta.setSize(wrapW, Short.MAX_VALUE);
                sp.setPreferredSize(new Dimension(100, Math.min(160, Math.max(28, ta.getPreferredSize().height + 10))));
                block.add(sp, BorderLayout.CENTER);
                wrap.add(block, BorderLayout.CENTER);
            } else {
                JButton row = new JButton() {
                    @Override protected void paintComponent(Graphics g) {
                        Graphics2D g2 = (Graphics2D) g.create();
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        // CARD, not BG: the row sits on the severity-tinted card and a
                        // page-black fill would punch a dark hole in it.
                        g2.setColor(AgentTheme.CARD);
                        g2.fill(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 6, 6));
                        g2.setColor(AgentTheme.BORDER);
                        g2.draw(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 6, 6));
                        g2.dispose();
                        super.paintComponent(g);
                    }
                };
                row.setLayout(new BorderLayout(8, 0));
                row.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
                row.setFocusable(false);
                row.setContentAreaFilled(false);
                row.setBorderPainted(false);
                row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                row.setToolTipText(Lang.t("View full payload", "Ver payload completo"));
                JLabel tag = new JLabel("payload");
                tag.setFont(AgentTheme.UI_SMALL.deriveFont(Font.BOLD, 9f));
                tag.setForeground(AgentTheme.FAINT);
                row.add(tag, BorderLayout.WEST);
                String one = text.replaceAll("\\s+", " ");
                // Plain label, raw text - matches the raw JTextArea body; esc()
                // would paint literal entities here.
                JLabel code = new JLabel(clip(one, 90));
                code.setFont(AgentTheme.MONO_SMALL);
                code.setForeground(AgentTheme.TEXT);
                row.add(code, BorderLayout.CENTER);
                JLabel chev = new JLabel("▾");
                chev.setFont(AgentTheme.UI_SMALL);
                chev.setForeground(AgentTheme.FAINT);
                row.add(chev, BorderLayout.EAST);
                row.addActionListener(e -> { open = true; render(); });
                wrap.add(row, BorderLayout.CENTER);
            }
            revalidate();
            repaint();
        }

        @Override public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    /** Evidence text: clamped to two lines with "show more"/"show less". */
    private final class NotePeek extends JPanel {
    public static final long serialVersionUID = -7694836782505895333L;
        private String text;
        private boolean open;
        private final JTextArea ta = new JTextArea();
        private final JButton toggle = new JButton();

        NotePeek() {
            super();
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
            ta.setEditable(false);
            ta.setFocusable(false);
            ta.setLineWrap(true);
            ta.setWrapStyleWord(true);
            ta.setFont(AgentTheme.UI_SMALL);
            ta.setForeground(AgentTheme.MUTED);
            ta.setOpaque(false);
            ta.setAlignmentX(Component.LEFT_ALIGNMENT);
            toggle.setFont(AgentTheme.UI_SMALL);
            toggle.setForeground(AgentTheme.ACCENT);
            toggle.setContentAreaFilled(false);
            toggle.setBorderPainted(false);
            toggle.setFocusable(false);
            toggle.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            toggle.setAlignmentX(Component.LEFT_ALIGNMENT);
            toggle.addActionListener(e -> { open = !open; render(); });
        }

        void setNote(String text) {
            this.text = text;
            open = false;
            render();
        }

        private void render() {
            removeAll();
            if (text == null || text.isBlank()) {
                revalidate();
                repaint();
                return;
            }
            ta.setText(text);
            // Notes without newlines still wrap at the real width - count the
            // wrapped rows so the two-row clamp and "show more" engage for them.
            int rows = Math.max(1, Math.max(text.split("\n", -1).length, wrappedRows()));
            boolean longNote = text.length() > 180 || rows > 2;
            ta.setRows(open || !longNote ? rows : 2);
            add(ta);
            if (longNote) {
                toggle.setText(open ? Lang.t("show less", "ver menos") : Lang.t("show more", "ver tudo"));
                add(toggle);
            }
            revalidate();
            repaint();
        }

        /** Rows the note really occupies once wrapped at the card width. */
        private int wrappedRows() {
            int keep = ta.getRows();
            ta.setRows(0); // view-based pref: the wrapped height at the real width
            int w = Math.max(80, avail() - 20); // FindingView body insets: 10 + 10
            ta.setSize(w, Short.MAX_VALUE);
            int rows = Math.max(1, (int) Math.ceil(ta.getPreferredSize().height / (double) ta.getFontMetrics(ta.getFont()).getHeight()));
            ta.setRows(keep);
            return rows;
        }

        @Override public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    // ── terminal notes ────────────────────────────────────────────────────────

    private final class TerminalEntry extends Entry {
        final String eventId;
        String status;
        String error;

        TerminalEntry(String eventId, String status, String error) {
            this.eventId = eventId;
            this.status = status;
            this.error = error;
        }

        void build() {
            if ("success".equals(status)) { view = null; return; } // success is silent
            boolean limitHit = "failed".equals(status) && error != null && error.startsWith("Limit of");
            String text = limitHit
                    ? "\u25A0 " + Lang.t("Turn ended - ", "Turno encerrado - ")
                      + (error == null ? Lang.t("iteration limit", "limite de iterações") : error)
                      + Lang.t(". Flagged findings remain in the traffic.", ". Os achados sinalizados permanecem no tráfego.")
                    : "failed".equals(status)
                      ? "\u2716 " + Lang.t("Turn failed: ", "Turno falhou: ")
                      + (error == null || error.isBlank() ? Lang.t("unknown error", "erro desconhecido") : error)
                      : Lang.t("\u25A0 Turn interrupted by the operator.", "\u25A0 Turno interrompido pelo operador.");
            String shown = capChars(text, 2000);
            JLabel l = new JLabel("<html>" + AgentTheme.esc(shown) + "</html>");
            l.setFont(AgentTheme.UI);
            l.setForeground("failed".equals(status) && !limitHit ? AgentTheme.ERROR : AgentTheme.FAINT);
            if (!shown.equals(text)) l.setToolTipText(text); // clamp hides the tail - hover for everything
            view = l;
        }

        @Override void refresh() {
            JComponent old = view;
            build();
            if (old == view) return;
            // The spaced map owns this key's view + gap: pull the old pair out
            // and re-add the new view at the same slot, so a status flip that
            // drops (or later restores) the view leaves no ghost gap behind.
            int idx = old != null ? entriesBox.getComponentZOrder(old) : -1;
            Spaced sp = spaced.remove("x:" + eventId);
            if (sp != null) entriesBox.remove(sp.strut());
            if (idx >= 0) entriesBox.remove(old);
            if (view != null) {
                if (idx >= 0) {
                    entriesBox.add(view, Math.min(idx, entriesBox.getComponentCount()));
                    Component s = Box.createVerticalStrut(12);
                    entriesBox.add(s, Math.min(idx + 1, entriesBox.getComponentCount()));
                    spaced.put("x:" + eventId, new Spaced(view, s));
                } else {
                    addSpaced(entriesBox, view, "x:" + eventId);
                }
            }
            entriesBox.revalidate();
            entriesBox.repaint();
        }
    }

    // ── permission card ───────────────────────────────────────────────────────

    /**
     * The operator decides with eyes open: besides toolName/risk/reason the card
     * carries the FULL args of the call (one-line summary + expandable mono JSON
     * block) and the derived target host - which also scopes the "Always" grant
     * (this host only, or the whole tool when the call has no target).
     */
    private final class PermCard {
        final String requestId;
        String toolName;
        String riskLevel;
        String reason;
        /** Full tool args the operator is approving (null on legacy events without args). */
        Map<String, Object> args;
        /** Destination host derived by the registry (null when the args carry no target). */
        String targetHost;
        AgentTheme.Card view;
        /** The primary action, focused when the card enters (keyboard approval). */
        JButton allowBtn;

        PermCard(String requestId, String toolName, String riskLevel, String reason,
                 Map<String, Object> args, String targetHost) {
            this.requestId = requestId;
            this.toolName = toolName == null ? "" : toolName;
            this.riskLevel = riskLevel == null ? "" : riskLevel;
            this.reason = reason == null ? "" : reason;
            this.args = args == null || args.isEmpty() ? null : args;
            this.targetHost = targetHost == null || targetHost.isBlank() ? null : targetHost;
        }

        void build() {
            view = AgentTheme.card(AgentTheme.CARD, AgentTheme.BORDER);
            view.setLayout(new BorderLayout());
            view.setAlignmentX(Component.LEFT_ALIGNMENT);

            Color riskTone = switch (riskLevel) {
                case "high" -> AgentTheme.ERROR;
                case "medium" -> AgentTheme.WARN;
                default -> AgentTheme.OK;
            };
            JPanel head = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
            head.setOpaque(false);
            head.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, AgentTheme.BORDER_SOFT),
                    BorderFactory.createEmptyBorder(2, 10, 2, 8)));
            head.add(new JLabel(AgentIcons.alert(14, AgentTheme.WARN)));
            JLabel t = new JLabel(Lang.t("Permission requested", "Permissão solicitada"));
            t.setFont(AgentTheme.UI_BOLD);
            t.setForeground(AgentTheme.TEXT);
            head.add(t);
            head.add(AgentTheme.chip(toolName, AgentTheme.MUTED));
            String rawRisk = riskLevel.isBlank() ? "low" : riskLevel;
            String riskShown = switch (rawRisk) {
                case "high" -> Lang.t("high", "alto");
                case "medium" -> Lang.t("medium", "médio");
                case "low" -> Lang.t("low", "baixo");
                default -> rawRisk;
            };
            head.add(AgentTheme.chip(Lang.t("risk: ", "risco: ") + riskShown, riskTone));
            view.add(head, BorderLayout.NORTH);

            JPanel body = new JPanel();
            body.setOpaque(false);
            body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
            body.setBorder(BorderFactory.createEmptyBorder(8, 12, 10, 12));
            // Pin the HTML to the body width so a wrapped reason claims height.
            JLabel why = new JLabel("<html>" + AgentTheme.esc(reason) + "</html>") {
                @Override public Dimension getPreferredSize() {
                    return htmlPref(this, Math.max(240, avail() - 24));
                }
            };
            why.setFont(AgentTheme.UI);
            why.setForeground(AgentTheme.MUTED);
            why.setAlignmentX(Component.LEFT_ALIGNMENT);
            body.add(why);
            if (args != null) {
                body.add(Box.createVerticalStrut(8));
                body.add(new ArgsPeek(args));
            }
            body.add(Box.createVerticalStrut(8));
            // What "Always" will cover - matches the registry's signed grant.
            JLabel scope = new JLabel("<html>" + AgentTheme.esc(scopeNote()) + "</html>") {
                @Override public Dimension getPreferredSize() {
                    return htmlPref(this, Math.max(240, avail() - 24));
                }
            };
            scope.setFont(AgentTheme.UI_SMALL);
            scope.setForeground(AgentTheme.FAINT);
            scope.setAlignmentX(Component.LEFT_ALIGNMENT);
            body.add(scope);
            body.add(Box.createVerticalStrut(8));
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
            buttons.setOpaque(false);
            buttons.setAlignmentX(Component.LEFT_ALIGNMENT);
            JButton allow = AgentTheme.button(Lang.t("Allow", "Permitir"), null, AgentTheme.BtnStyle.OK);
            allow.addActionListener(e -> respond(true, false));
            JButton always = AgentTheme.button(alwaysLabel(), null, AgentTheme.BtnStyle.GHOST);
            always.setToolTipText(alwaysTip());
            always.addActionListener(e -> respond(true, true));
            JButton deny = AgentTheme.button(Lang.t("Deny", "Negar"), null, AgentTheme.BtnStyle.DANGER);
            deny.addActionListener(e -> respond(false, false));
            buttons.add(allow);
            buttons.add(always);
            buttons.add(deny);
            allowBtn = allow;
            // ESC on any card button denies: nothing runs and the turn keeps
            // going - the safe direction, never an accidental approval. With
            // focus on Allow (set when the card enters), ENTER = Allow and
            // ESC = Deny; no suite-wide default button exists to leak into.
            javax.swing.Action escDeny = new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) { respond(false, false); }
            };
            for (JButton b : new JButton[]{allow, always, deny}) {
                b.getInputMap(JComponent.WHEN_FOCUSED)
                        .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "agent.perm.esc");
                b.getActionMap().put("agent.perm.esc", escDeny);
            }
            body.add(buttons);
            view.add(body, BorderLayout.CENTER);
        }

        /** The keyboard lands on Allow when the card enters (EDT caller). */
        void requestAllowFocus() { requestAllowFocus(0); }

        private void requestAllowFocus(int retry) {
            if (allowBtn == null || !perms.containsValue(this)) return;
            if (allowBtn.isShowing()) { allowBtn.requestFocusInWindow(); return; }
            // The card may not be laid out yet - retry within this event's wake-ups.
            if (retry < 5) SwingUtilities.invokeLater(() -> requestAllowFocus(retry + 1));
        }

        /** The grant this decision creates: host-scoped when a target was derived, tool-wide otherwise. */
        private String alwaysLabel() {
            return targetHost == null
                    ? Lang.t("Always (this tool - any target)", "Sempre (esta ferramenta - qualquer alvo)")
                    : Lang.t("Always (this target host)", "Sempre (este host alvo)");
        }

        private String scopeNote() {
            return targetHost == null
                    ? Lang.t("\"Always\" approves every future call of this tool in this session - on any target.",
                             "\"Sempre\" aprova toda chamada futura desta ferramenta nesta sessão - em qualquer alvo.")
                    : Lang.t("\"Always\" approves future calls of this tool in this session - to this target host only.",
                             "\"Sempre\" aprova chamadas futuras desta ferramenta nesta sessão - apenas para este host alvo.");
        }

        private String alwaysTip() {
            return targetHost == null
                    ? Lang.t("Approves every future call of this tool for this session (any target).",
                             "Aprova toda chamada futura desta ferramenta nesta sessão (qualquer alvo).")
                    : Lang.t("Approves future calls of this tool to this host (" + targetHost
                             + ") for this session only.",
                             "Aprova chamadas futuras desta ferramenta para este host (" + targetHost
                             + ") apenas nesta sessão.");
        }

        /** Swaps the view in place when args/targetHost arrive after the first render. */
        void rebuild() {
            if (view == null) { build(); return; }
            Container parent = view.getParent();
            int idx = parent != null ? parent.getComponentZOrder(view) : -1;
            Spaced sp = spaced.remove("p:" + requestId);
            if (sp != null && parent != null) parent.remove(sp.strut());
            if (idx >= 0 && parent != null) parent.remove(view);
            build();
            if (idx >= 0 && parent != null) {
                parent.add(view, Math.min(idx, parent.getComponentCount()));
                Component s = Box.createVerticalStrut(12);
                parent.add(s, Math.min(idx + 1, parent.getComponentCount()));
                spaced.put("p:" + requestId, new Spaced(view, s));
            } else {
                addSpaced(cardsBox, view, "p:" + requestId);
            }
            if (parent != null) {
                parent.revalidate();
                parent.repaint();
            }
        }

        private void respond(boolean accept, boolean alwaysAllow) {
            if (manager == null || currentId == null) return;
            manager.respond(AgentJson.obj(
                    "sessionId", currentId,
                    "requestId", requestId,
                    "action", accept ? "accept" : "deny",
                    "alwaysAllow", alwaysAllow));
        }
    }

    /**
     * Full args of a permission request: a one-line summary row ("POST
     * https://alvo/api - 4 args") that expands to the whole JSON (mono, wrapped,
     * capped height with scroll) - nothing is approved that was not shown.
     */
    private final class ArgsPeek extends JPanel {
    public static final long serialVersionUID = -4738291047362901557L;
        private final Map<String, Object> args;
        private boolean open;
        private final JPanel wrap = new JPanel(new BorderLayout());

        ArgsPeek(Map<String, Object> args) {
            super(new BorderLayout());
            this.args = args;
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
            add(wrap, BorderLayout.CENTER);
            render();
        }

        /** "POST https://alvo/api - 4 args": method + URL/target when the args carry them. */
        private String summary() {
            String method = str(args.get("method"));
            String url = str(args.get("url"));
            if (url.isBlank()) url = str(args.get("target"));
            if (url.isBlank()) url = str(args.get("host"));
            StringBuilder s = new StringBuilder();
            if (!method.isBlank()) s.append(method).append(' ');
            if (!url.isBlank()) s.append(url);
            String head = s.toString().trim();
            String count = args.size()
                    + (args.size() == 1 ? Lang.t(" arg", " arg") : Lang.t(" args", " args"));
            return head.isBlank() ? count : head + Lang.t(" - ", " - ") + count;
        }

        private void render() {
            wrap.removeAll();
            String sum = summary().replaceAll("\\s+", " ").trim();
            if (open) {
                JPanel block = new JPanel(new BorderLayout()) {
                    @Override protected void paintComponent(Graphics g) {
                        Graphics2D g2 = (Graphics2D) g.create();
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        g2.setColor(AgentTheme.BG);
                        g2.fill(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 6, 6));
                        g2.setColor(AgentTheme.BORDER);
                        g2.draw(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 6, 6));
                        g2.dispose();
                        super.paintComponent(g);
                    }
                };
                block.setOpaque(false);
                JPanel cap = new JPanel(new BorderLayout());
                cap.setOpaque(false);
                cap.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, AgentTheme.BORDER_SOFT),
                        BorderFactory.createEmptyBorder(1, 8, 1, 8)));
                JLabel tag = new JLabel(Lang.t("arguments sent", "argumentos enviados"));
                tag.setFont(AgentTheme.UI_SMALL.deriveFont(Font.BOLD, 9f));
                tag.setForeground(AgentTheme.FAINT);
                cap.add(tag, BorderLayout.WEST);
                JButton fold = new JButton(Lang.t("collapse", "recolher"));
                fold.setFont(AgentTheme.UI_SMALL);
                fold.setForeground(AgentTheme.FAINT);
                fold.setFocusable(false);
                fold.setContentAreaFilled(false);
                fold.setBorderPainted(false);
                fold.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                fold.addActionListener(e -> { open = false; render(); });
                cap.add(fold, BorderLayout.EAST);
                block.add(cap, BorderLayout.NORTH);

                JTextArea ta = new JTextArea(capLines(JsonPretty.print(args), 1500));
                ta.setEditable(false);
                ta.setLineWrap(true);
                ta.setWrapStyleWord(true);
                ta.setFont(AgentTheme.MONO_SMALL);
                ta.setForeground(AgentTheme.TEXT);
                ta.setOpaque(false);
                makeCopyable(ta);
                JScrollPane sp = new JScrollPane(ta,
                        ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
                sp.setBorder(BorderFactory.createEmptyBorder(2, 8, 4, 8));
                sp.setOpaque(false);
                sp.getViewport().setOpaque(false);
                sp.getVerticalScrollBar().setUI(new AgentTheme.DarkScrollBar());
                // Measure the wrapped height at the real width - the raw pref with
                // lineWrap is taken at width 0 and clips lines.
                int wrapW = Math.max(80, avail() - 40); // card body insets 12+12, scroll padding 8+8
                ta.setSize(wrapW, Short.MAX_VALUE);
                sp.setPreferredSize(new Dimension(100, Math.min(220, Math.max(40, ta.getPreferredSize().height + 10))));
                block.add(sp, BorderLayout.CENTER);
                wrap.add(block, BorderLayout.CENTER);
            } else {
                JButton row = new JButton() {
                    @Override protected void paintComponent(Graphics g) {
                        Graphics2D g2 = (Graphics2D) g.create();
                        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                        g2.setColor(AgentTheme.CARD);
                        g2.fill(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 6, 6));
                        g2.setColor(AgentTheme.BORDER);
                        g2.draw(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth() - 1, getHeight() - 1, 6, 6));
                        g2.dispose();
                        super.paintComponent(g);
                    }
                };
                row.setLayout(new BorderLayout(8, 0));
                row.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
                row.setFocusable(false);
                row.setContentAreaFilled(false);
                row.setBorderPainted(false);
                row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                row.setToolTipText(Lang.t("Show the full arguments", "Mostrar os argumentos completos"));
                JLabel tag = new JLabel(Lang.t("args", "args"));
                tag.setFont(AgentTheme.UI_SMALL.deriveFont(Font.BOLD, 9f));
                tag.setForeground(AgentTheme.FAINT);
                row.add(tag, BorderLayout.WEST);
                // Plain label, raw text - matches the raw mono block; esc() would
                // paint literal entities here.
                JLabel code = new JLabel(clip(sum, 90));
                code.setFont(AgentTheme.MONO_SMALL);
                code.setForeground(AgentTheme.TEXT);
                row.add(code, BorderLayout.CENTER);
                JLabel chev = new JLabel("▾");
                chev.setFont(AgentTheme.UI_SMALL);
                chev.setForeground(AgentTheme.FAINT);
                row.add(chev, BorderLayout.EAST);
                row.addActionListener(e -> { open = true; render(); });
                wrap.add(row, BorderLayout.CENTER);
            }
            revalidate();
            repaint();
        }

        @Override public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    // ── elicitation card (ask_user) ───────────────────────────────────────────

    private final class ElicitCard {
        final String requestId;
        final List<Question> questions = new ArrayList<>();
        final Map<String, String> answers = new LinkedHashMap<>();
        final Map<String, List<JToggleButton>> optionButtons = new LinkedHashMap<>();
        AgentTheme.Card view;
        JButton respondBtn;
        /** The card's first option chip, focused when the card enters (keyboard answering). */
        JToggleButton firstChip;

        ElicitCard(String requestId, List<Object> rawQuestions) {
            this.requestId = requestId;
            for (Object o : rawQuestions) {
                if (!(o instanceof Map)) continue;
                @SuppressWarnings("unchecked") Map<String, Object> q = (Map<String, Object>) o;
                List<Option> opts = new ArrayList<>();
                List<Object> rawOpts = list(q.get("options"));
                if (rawOpts != null) for (Object oo : rawOpts) {
                    if (!(oo instanceof Map)) continue;
                    @SuppressWarnings("unchecked") Map<String, Object> om = (Map<String, Object>) oo;
                    opts.add(new Option(str(om.get("label")), str(om.get("description"))));
                }
                questions.add(new Question(str(q.get("header")), str(q.get("question")), opts));
            }
        }

        void build() {
            view = AgentTheme.card(AgentTheme.CARD, AgentTheme.BORDER);
            view.setLayout(new BorderLayout());
            view.setAlignmentX(Component.LEFT_ALIGNMENT);
            optionButtons.clear();

            JPanel head = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
            head.setOpaque(false);
            head.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, AgentTheme.BORDER_SOFT),
                    BorderFactory.createEmptyBorder(2, 10, 2, 8)));
            head.add(new JLabel(AgentIcons.help(14, AgentTheme.ACCENT)));
            JLabel t = new JLabel(Lang.t("The agent needs a decision from you", "O agente precisa de uma decisão sua"));
            t.setFont(AgentTheme.UI_BOLD);
            t.setForeground(AgentTheme.TEXT);
            head.add(t);
            view.add(head, BorderLayout.NORTH);

            JPanel body = new JPanel();
            body.setOpaque(false);
            body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
            body.setBorder(BorderFactory.createEmptyBorder(8, 12, 10, 12));
            for (Question q : questions) {
                JPanel qRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
                qRow.setOpaque(false);
                qRow.setAlignmentX(Component.LEFT_ALIGNMENT);
                JComponent chip = AgentTheme.chip(q.header, AgentTheme.TOOL);
                qRow.add(chip);
                // Long questions wrap instead of the old 24px hard cap: pin the
                // HTML to the space left of the chip and let its height follow.
                JLabel qt = new JLabel("<html>" + AgentTheme.esc(q.question) + "</html>") {
                    @Override public Dimension getPreferredSize() {
                        return htmlPref(this, Math.max(40, avail() - 24 - chip.getPreferredSize().width - 6));
                    }
                };
                qt.setFont(AgentTheme.UI);
                qt.setForeground(AgentTheme.TEXT);
                qRow.add(qt);
                body.add(qRow);

            JPanel opts = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
            opts.setOpaque(false);
            opts.setAlignmentX(Component.LEFT_ALIGNMENT);
            List<JToggleButton> btns = new ArrayList<>();
            for (Option o : q.options) {
                JToggleButton tb = AgentTheme.toggleChip(o.label, o.description, AgentTheme.ACCENT);
                tb.addActionListener(e -> {
                    answers.put(q.header, o.label);
                    syncOptionMarks();
                    respondBtn.setEnabled(allAnswered());
                });
                btns.add(tb);
                opts.add(tb);
                if (firstChip == null) firstChip = tb;
            }
                optionButtons.put(q.header, btns);
                body.add(opts);
                body.add(Box.createVerticalStrut(6));
            }
            JPanel foot = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
            foot.setOpaque(false);
            foot.setAlignmentX(Component.LEFT_ALIGNMENT);
            respondBtn = AgentTheme.button(Lang.t("Respond", "Responder"), null, AgentTheme.BtnStyle.PRIMARY);
            respondBtn.setEnabled(allAnswered());
            respondBtn.addActionListener(e -> {
                if (manager == null || currentId == null) return;
                manager.respond(AgentJson.obj(
                        "sessionId", currentId,
                        "requestId", requestId,
                        "action", "accept",
                        "answers", new LinkedHashMap<>(answers)));
            });
            JButton cancel = AgentTheme.button(Lang.t("Cancel", "Cancelar"), null, AgentTheme.BtnStyle.GHOST);
            cancel.addActionListener(e -> cancelElicit());
            foot.add(respondBtn);
            foot.add(cancel);
            body.add(foot);
            view.add(body, BorderLayout.CENTER);
            syncOptionMarks();
            // ESC on the card's controls cancels the ask: the questions go back
            // unanswered - the safe outcome. Respond itself stays an explicit
            // Enter on the focused button (it unlocks once everything is answered).
            javax.swing.Action escCancel = new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) { cancelElicit(); }
            };
            List<JComponent> escOn = new ArrayList<>(List.of(respondBtn, cancel));
            for (List<JToggleButton> btns : optionButtons.values()) escOn.addAll(btns);
            for (JComponent c : escOn) {
                c.getInputMap(JComponent.WHEN_FOCUSED)
                        .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "agent.elicit.esc");
                c.getActionMap().put("agent.elicit.esc", escCancel);
            }
        }

        /** The keyboard lands on the first option chip when the card enters (EDT caller). */
        void requestFirstChipFocus() { requestFirstChipFocus(0); }

        private void requestFirstChipFocus(int retry) {
            if (firstChip == null || !elicits.containsValue(this)) return;
            if (firstChip.isShowing()) { firstChip.requestFocusInWindow(); return; }
            if (retry < 5) SwingUtilities.invokeLater(() -> requestFirstChipFocus(retry + 1));
        }

        private void cancelElicit() {
            if (manager == null || currentId == null) return;
            manager.respond(AgentJson.obj(
                    "sessionId", currentId,
                    "requestId", requestId,
                    "action", "cancel"));
        }

        private boolean allAnswered() {
            for (Question q : questions) {
                String a = answers.get(q.header);
                if (a == null || a.isBlank()) return false;
            }
            return true;
        }

        /** Reflect the current answers on the option chips (● / ○ prefix). */
        private void syncOptionMarks() {
            for (Map.Entry<String, List<JToggleButton>> en : optionButtons.entrySet()) {
                String chosen = answers.get(en.getKey());
                for (JToggleButton tb : en.getValue()) {
                    String label = tb.getClientProperty("agent.optionLabel") == null
                            ? tb.getText().replaceFirst("^[●○] ", "")
                            : String.valueOf(tb.getClientProperty("agent.optionLabel"));
                    tb.putClientProperty("agent.optionLabel", label);
                    boolean sel = label.equals(chosen);
                    tb.setSelected(sel);
                    tb.setText((sel ? "● " : "○ ") + label);
                }
            }
        }
    }

    private static final class Question {
        final String header;
        final String question;
        final List<Option> options;
        Question(String header, String question, List<Option> options) {
            this.header = header == null ? "" : header;
            this.question = question == null ? "" : question;
            this.options = options;
        }
    }

    private record Option(String label, String description) {}

    // ── helpers ────────────────────────────────────────────────────────────────

    /** model.request.status → the accent status line. */
    private static String statusText(String status, Number attempt, String error) {
        if (status == null) return null;
        return switch (status) {
            case barfsuite.agent.AgentEventModel.MR_STARTED -> Lang.t("waiting for the model...", "aguardando modelo...");
            case barfsuite.agent.AgentEventModel.MR_RETRY -> Lang.t("retry ", "tentativa ") + (attempt == null ? 1 : attempt.intValue())
                    + (error != null && !error.isBlank() ? " - " + error : "");
            case barfsuite.agent.AgentEventModel.MR_STALLED ->
                    error != null && !error.isBlank() ? error + Lang.t(" - adjusting...", " - ajustando...")
                            : Lang.t("response off-protocol - retrying...", "resposta fora do protocolo - repetindo...");
            case barfsuite.agent.AgentEventModel.MR_FAILED -> Lang.t("model unavailable - trying...", "modelo indisponível - tentando...");
            case barfsuite.agent.AgentEventModel.MR_COMPLETED -> null;
            default -> null;
        };
    }

    /** {"url":"x","method":"GET"} → url=x · method=GET. */
    static String primaryArgs(Map<String, Object> input) {
        if (input == null || input.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Object> e : input.entrySet()) {
            String s;
            Object v = e.getValue();
            if (v instanceof String sv) s = sv.length() > 60 ? sv.substring(0, 57) + "..." : sv;
            else s = AgentJson.value(v);
            parts.add(e.getKey() + "=" + s);
        }
        String joined = String.join(" · ", parts);
        return joined.length() > 160 ? joined.substring(0, 157) + "..." : joined;
    }

    /** JSON bodies print indented for reading (≤40k chars). */
    static String prettyOutput(String content) {
        if (content == null) return "";
        if (content.isEmpty() || content.length() > 40_000) return content;
        String t = content.trim();
        if (!t.startsWith("{") && !t.startsWith("[")) return content;
        Object v = t.startsWith("{") ? AgentJson.parseObject(t) : AgentJson.parseArray(t);
        return v == null ? content : JsonPretty.print(v);
    }

    /** Tiny indenting printer for JSON-safe values (no deps). */
    private static final class JsonPretty {
        static String print(Object v) {
            StringBuilder sb = new StringBuilder();
            print(v, 0, sb);
            return sb.toString();
        }

        private static void print(Object v, int indent, StringBuilder sb) {
            String pad = "  ".repeat(indent);
            String padIn = "  ".repeat(indent + 1);
            if (v instanceof Map<?, ?> m) {
                if (m.isEmpty()) { sb.append("{}"); return; }
                sb.append("{\n");
                int i = 0;
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    sb.append(padIn).append('"').append(AgentJson.escape(String.valueOf(e.getKey()))).append("\": ");
                    print(e.getValue(), indent + 1, sb);
                    if (++i < m.size()) sb.append(',');
                    sb.append('\n');
                }
                sb.append(pad).append('}');
            } else if (v instanceof List<?> l) {
                if (l.isEmpty()) { sb.append("[]"); return; }
                sb.append("[\n");
                for (int i = 0; i < l.size(); i++) {
                    sb.append(padIn);
                    print(l.get(i), indent + 1, sb);
                    if (i < l.size() - 1) sb.append(',');
                    sb.append('\n');
                }
                sb.append(pad).append(']');
            } else {
                sb.append(AgentJson.value(v));
            }
        }
    }

    private static String sevOf(Map<String, Object> input) {
        String s = input == null ? null : str(input.get("severity"));
        return s == null || s.isBlank() ? "medium" : s.toLowerCase();
    }

    private static Color alpha(Color c, int a) {
        return barfsuite.ui.Theme.alpha(c, a);
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, Math.max(0, max - 1)) + "...";
    }

    /** Inner text width of a welcome suggestion card (same basis as the grid columns). */
    private int suggestDescWidth() {
        return Math.max(60, (int) ((Math.max(320, clamped(avail() - 60)) - 10) / 2.0) - 20);
    }

    /**
     * The welcome column never asks for more than its laid-out parent: a
     * preferred width that grows with the viewport loops against the layout
     * pass, oscillating until the subtitle and cards clip instead of wrap.
     */
    private int clamped(int width) {
        Container p = getParent();
        if (p != null && p.getWidth() > 0) width = Math.min(width, p.getWidth());
        return width;
    }

    /** Preferred size of an HTML label pinned to a width - height follows the wrap. */
    private static Dimension htmlPref(JLabel l, int w) {
        if (l.getClientProperty("html") instanceof View v) { // BasicHTML keeps the view under "html"
            v.setSize(w, 0);
            return new Dimension(w, (int) Math.ceil(v.getPreferredSpan(View.Y_AXIS)));
        }
        return l.getPreferredSize();
    }

    private static String capLines(String s, int maxLines) {
        if (s == null) return "";
        String[] lines = s.split("\n", -1);
        if (lines.length <= maxLines) return s;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < maxLines; i++) sb.append(lines[i]).append('\n');
        sb.append("... (").append(AgentTheme.number(lines.length - maxLines))
                .append(Lang.t(" lines remaining)", " linhas restantes)"));
        return sb.toString();
    }

    /**
     * Character clamp for single-line entries - one huge error blob froze
     * repaint; the label shows a bounded tail with a count, the tooltip the
     * full text.
     */
    private static String capChars(String s, int max) {
        if (s == null || s.length() <= max) return s;
        return s.substring(0, max) + "... ("
                + AgentTheme.number(s.length() - max) + Lang.t(" more)", " restantes)");
    }

    private static String str(Object v) { return v == null ? "" : String.valueOf(v); }

    private static Number num(Object v) { return v instanceof Number n ? n : null; }

    private static Map<String, Object> map(Object v) {
        if (v instanceof Map<?, ?> m) {
            @SuppressWarnings("unchecked") Map<String, Object> mm = (Map<String, Object>) m;
            return mm;
        }
        return null;
    }

    private static List<Object> list(Object v) {
        if (v instanceof List<?> l) {
            @SuppressWarnings("unchecked") List<Object> ll = (List<Object>) l;
            return ll;
        }
        return null;
    }
}
