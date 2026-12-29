package barfsuite.ui;

import barfsuite.core.*;

import javax.swing.*;
import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Save and restore the project as a single zip, as the original did. */
public final class StateIO {
    private StateIO() {}

    /** Project file extension. */
    public static final String EXT = ".bsuite";
    /** The extensions project files had before the suite was renamed; they still open. */
    public static final String OLD_EXT = ".osuite";
    public static final String OLDER_EXT = ".otrap";

    /** Whether a file name is a project file's, under the present extension or an old one. */
    public static boolean isProjectName(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(java.util.Locale.ROOT);   // ROOT: a Turkish locale must not bend the extension check
        return n.endsWith(EXT) || n.endsWith(OLD_EXT) || n.endsWith(OLDER_EXT);
    }

    /** A timestamped default project name, matching the startup dialog. */
    public static String defaultProjectFileName() {
        return "project-" + java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + EXT;
    }

    private static File withExtension(File f) {
        if (isProjectName(f.getName())) return f;
        return new File(f.getParentFile(), f.getName() + EXT);
    }

    public static void saveDialog(SuiteContext ctx, java.awt.Component parent) {
        JFileChooser fc = new barfsuite.ui.FileChooser();
        fc.setDialogTitle(Lang.t("Save state", "Salvar estado"));
        // Reuse the project file this session is bound to; otherwise pre-fill a
        // timestamped name (like the startup "new project" option does), so a
        // temporary session never has to have a name typed from scratch.
        if (ctx.projectFile() != null) fc.setSelectedFile(ctx.projectFile());
        else fc.setSelectedFile(new File(defaultProjectFileName()));
        if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) return;
        File f = withExtension(fc.getSelectedFile());
        if (f.exists()) {
            int r = JOptionPane.showConfirmDialog(parent,
                    Lang.t("This file already exists. Overwrite it?", "Este arquivo já existe. Sobrescrevê-lo?"), Lang.t("confirm", "confirmar"), JOptionPane.YES_NO_OPTION);
            if (r != JOptionPane.YES_OPTION) return;
        }
        try {
            saveOrBind(ctx, f, SaveOptions.fromSettings(ctx));
            ctx.setProjectFile(f);   // bind the session, so later saves reuse it
            ctx.alert("suite", "state saved to " + f.getName());
        } catch (Exception e) {
            JOptionPane.showMessageDialog(parent, Ui.failure("Could not save the project", "Não foi possível salvar o projeto", e),
                    Lang.t("error", "erro"), JOptionPane.ERROR_MESSAGE);
        }
    }

    public static void restoreDialog(SuiteContext ctx, java.awt.Component parent) {
        JFileChooser fc = new barfsuite.ui.FileChooser();
        fc.setDialogTitle(Lang.t("Restore state", "Restaurar estado"));
        if (fc.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return;
        final File file = fc.getSelectedFile();
        // The trust decision sits with the open, as at startup: what a foreign
        // file may bring is widened only when the box is ticked, for this open
        // alone. Off by default - trusting is the exception, not the path.
        JCheckBox trust = new JCheckBox(Lang.t("Trust this project file", "Confiar neste arquivo de projeto"), false);
        JPanel body = Ui.vbox(Ui.label(Lang.t("Open ", "Abrir ") + file.getName() + "?"), trust);
        if (JOptionPane.showConfirmDialog(parent, body, Lang.t("Restore state", "Restaurar estado"),
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.OK_OPTION) return;
        if (trust.isSelected()) trustOnce(file);
        restoreAsync(ctx, parent, file, n -> {
            ctx.alert("suite", "restored " + n + " items from " + file.getName());
            JOptionPane.showMessageDialog(parent,
                    Lang.t("Restore completed. ", "Restauração concluída. ") + n + Lang.t(" history items loaded.", " itens de histórico carregados."),
                    Lang.t("Restore state", "Restaurar estado"), JOptionPane.INFORMATION_MESSAGE);
        });
    }

    // One writer at a time: the autosave timer, a finished scan and an explicit
    // save can all ask for a write, and none may interleave with another.
    private static final Object SAVE_LOCK = new Object();
    private static volatile boolean autosaving;
    private static volatile long savedStamp = -1;   // the session change stamp the file holds

    /**
     * What a write keeps. The session's own project is written with
     * {@link #fromSettings}; a saved copy can narrow it further.
     */
    public static final class SaveOptions {
        /** Only history entries and issues inside the target scope. */
        public boolean inScopeOnly;
        /** The tools whose history is kept, by tool tag; null keeps every tool. */
        public java.util.Set<String> tools;
        /** Keep the scan cards from the dashboard. */
        public boolean includeTasks = true;
        /** Keep the full body of audit probe responses. */
        public boolean keepAuditBodies;
        /** Largest response body kept, in bytes; 0 for no cap. */
        public int bodyCapBytes;

        /** The options the project's settings ask for. */
        public static SaveOptions fromSettings(SuiteContext ctx) {
            SaveOptions o = new SaveOptions();
            o.keepAuditBodies = barfsuite.core.ProjectOptions.keepAuditBodies(ctx.settings());
            o.bodyCapBytes = barfsuite.core.ProjectOptions.bodyCapBytes(ctx.settings());
            return o;
        }
    }

    /**
     * Save the session to the project file it is bound to, in the background,
     * if anything has changed since the file was last written. Does nothing for
     * a temporary session or while another autosave runs. A failure is reported
     * once in the event log; a success is silent apart from {@code onSaved},
     * which gets the file's size in bytes on the event thread.
     */
    public static void autosave(SuiteContext ctx, java.util.function.LongConsumer onSaved) {
        File f = ctx.projectFile();
        if (f == null || autosaving) return;
        final long stamp = ctx.changeStamp();
        if (stamp == savedStamp) return;
        autosaving = true;
        Thread t = new Thread(() -> {
            try {
                save(ctx, f);
                savedStamp = stamp;
                if (onSaved != null) {
                    final long size = f.length();
                    SwingUtilities.invokeLater(() -> onSaved.accept(size));
                }
            } catch (Exception e) {
                Debug.error("could not save the project (autosave)", e);
                ctx.alert("suite", "Could not save the project to " + f.getName() + ": " + Ui.failureReason(e));
            } finally {
                autosaving = false;
            }
        }, "project-autosave");
        t.setDaemon(true);
        t.start();
    }

    /**
     * A restart (a scale or theme change replaces this JVM) writes the session
     * to its project file first, exactly as exiting does; without this,
     * everything since the last autosave was lost on the way past. A temporary
     * session with no project file has nothing to write.
     */
    public static void saveBeforeRestart(SuiteContext ctx) {
        File project = ctx.projectFile();
        if (project == null) return;
        try {
            save(ctx, project);
        } catch (Exception e) {
            Debug.error("could not save the project before restarting", e);
            ctx.alert("suite", "could not save the project before restarting: "
                    + Ui.failureReason(e) + "; unsaved work will be lost");
        }
    }

    public static void autosave(SuiteContext ctx) { autosave(ctx, null); }

    /** Write the session to {@code file} with the options its settings ask for. */
    public static void save(SuiteContext ctx, File file) throws IOException {
        save(ctx, file, SaveOptions.fromSettings(ctx));
    }

    /**
     * Write the session to {@code file}. When the session is already recording
     * into this file (a v7 project opened or created this run), saving is cheap:
     * the history is already on disk per exchange, so only a fresh session-state
     * snapshot is appended and flushed. Otherwise the project is written to a new
     * single-file store beside its final name and atomic-moved into place, so a
     * crash part-way through never leaves a truncated project behind.
     */
    public static void save(SuiteContext ctx, File file, SaveOptions options) throws IOException {
        final SaveOptions o = options == null ? SaveOptions.fromSettings(ctx) : options;
        // The file carries the mark of the installation that saved it: only
        // that mark lets the same installation take the file as it is on
        // reopen, so it is stamped here rather than assumed from startup.
        installId(ctx.settings());
        synchronized (SAVE_LOCK) {
            ProjectStore live = ctx.store().diskStore();
            if (live != null && sameFile(live.path().toFile(), file)) {
                // Bound v7 project: the entries are already appended as they were
                // recorded; a save is just the small mutable session state plus fsync.
                live.appendSnapshot(sessionStateBytes(ctx, o));
                live.sync();
                // Every changed snapshot leaves the one before it as dead space. Once that is a good part of
                // the file, write the file out afresh, as is done when a bloated project is opened.
                long dead = live.deadSnapshotBytes();
                if (dead > 8L * 1024 * 1024 && dead > live.size() / 4) {
                    try { bindNew(ctx, file, o); }
                    catch (IOException e) { Debug.error("could not compact the project file", e); }
                }
                return;
            }
            // A unique temporary name: a crashed run's leftover, or a second
            // process saving the same project, must not share one file.
            File tmp = new File(file.getParentFile(), file.getName() + ".saving-" + java.util.UUID.randomUUID());
            ProjectStore target = new ProjectStore(tmp.toPath(), 32L * 1024 * 1024);
            try {
                writeAllTo(ctx, target, o);
                target.sync();
            } finally {
                try { target.close(); } catch (IOException ignore) {}
            }
            try {
                java.nio.file.Files.move(tmp.toPath(), file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                java.nio.file.Files.move(tmp.toPath(), file.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } finally {
                tmp.delete();
            }
        }
    }

    /**
     * Save to {@code file}: a cheap snapshot when the session is already bound to
     * it, otherwise write the project there and bind the session to it (a Save As
     * onto a new file), so from then on its saves are cheap too.
     */
    public static void saveOrBind(SuiteContext ctx, File file, SaveOptions options) throws IOException {
        ProjectStore live = ctx.store().diskStore();
        if (live != null && sameFile(live.path().toFile(), file)) save(ctx, file, options);
        else bindNew(ctx, file, options);
    }

    private static boolean sameFile(File a, File b) {
        if (a == null || b == null) return false;
        try { return a.getCanonicalFile().equals(b.getCanonicalFile()); }
        catch (IOException e) { return a.getAbsoluteFile().equals(b.getAbsoluteFile()); }
    }

    /**
     * Create a new single-file project at {@code file} and bind the session to
     * it, so from now on every exchange is appended to this file as it is
     * recorded and saving is a cheap snapshot flush. Any traffic recorded before
     * the project was chosen is migrated into the new file.
     *
     * <p>The new store is built at a temporary name and moved over
     * {@code file} only once complete, so a crash part-way through leaves the
     * previous file exactly as it was. (Building in place - as this once did -
     * deleted the target first, so the same crash left an empty project.)
     */
    public static void bindNew(SuiteContext ctx, File file, SaveOptions options) throws IOException {
        final SaveOptions o = options == null ? SaveOptions.fromSettings(ctx) : options;
        synchronized (SAVE_LOCK) {
            ProjectStore live = ctx.store().diskStore();
            boolean replacing = live != null && sameFile(live.path().toFile(), file);
            File tmp = new File(file.getParentFile(), file.getName() + ".new-" + java.util.UUID.randomUUID());
            List<LogEntry> migrated = new ArrayList<>();
            List<WebSocketMessage> frames = new ArrayList<>();
            java.nio.channels.FileChannel lock = null;
            boolean bound = false;
            try {
                // Hold the file's write lock across the whole swap, so a second
                // instance cannot bind the same project between the move and
                // the reopen. Unless we ourselves are the live store on this
                // very file (a compaction): migrate first - bodies still
                // readable there - then detach, which frees both the handle
                // the move needs gone (Windows refuses to replace a file open
                // for writing) and the lock.
                if (!replacing) lock = ProjectStore.lockFor(file.toPath());
                ProjectStore store = new ProjectStore(tmp.toPath(), 32L * 1024 * 1024);
                try {
                    for (LogEntry e : ctx.store().all()) {
                        boolean drop = !o.keepAuditBodies && barfsuite.core.ProjectOptions.AUDIT_TOOL.equals(e.tool());
                        LogEntry rec = e.writtenTo(store, drop, o.bodyCapBytes);
                        store.append(ProjectStore.ENTRY, rec.indexBytes());
                        migrated.add(rec);
                    }
                    for (WebSocketMessage m : ctx.wsStore().all()) {
                        WebSocketMessage rec = m.writtenTo(store);
                        store.append(ProjectStore.WS, rec.indexBytes());
                        frames.add(rec);
                    }
                    store.append(ProjectStore.SNAPSHOT, sessionStateBytes(ctx, o));
                    store.sync();
                } finally {
                    try { store.close(); } catch (IOException ignore) {}
                }
                if (replacing) {
                    ctx.store().detachStore();
                    ctx.wsStore().detachStore();
                    lock = ProjectStore.lockFor(file.toPath());
                }
                try {
                    java.nio.file.Files.move(tmp.toPath(), file.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                            java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                    java.nio.file.Files.move(tmp.toPath(), file.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                ProjectStore opened = ProjectStore.openAdopting(file.toPath(), 32L * 1024 * 1024, lock);
                lock = null;   // the store owns the lock now - closed with it
                ctx.wsStore().useStore(opened);
                ctx.wsStore().replaceAll(frames);
                ctx.store().useStore(opened);
                if (!migrated.isEmpty()) ctx.store().replaceAll(migrated);
                bound = true;
            } finally {
                if (!bound && lock != null) { try { lock.close(); } catch (IOException ignore) {} }
                tmp.delete();
            }
        }
    }

    /** The small mutable session state a snapshot record holds (everything but the history). */
    static byte[] sessionStateBytes(SuiteContext ctx, SaveOptions o) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ObjectOutputStream oos = new ObjectOutputStream(baos);
        oos.writeObject(ctx.scope());
        oos.writeObject(projectSettings(allSettings(ctx.settings())));
        oos.writeObject(ctx.sessions().snapshot());
        oos.writeObject(ctx.organizer().snapshot());
        List<barfsuite.core.Issue> issues = new ArrayList<>();
        for (barfsuite.core.Issue i : ctx.issues()) {
            if (o.inScopeOnly && !ctx.scope().isInScope(i.service(), i.path())) continue;
            issues.add(i);
        }
        oos.writeObject(issues);
        java.util.LinkedHashMap<String, java.io.Serializable> toolStates = new java.util.LinkedHashMap<>();
        for (barfsuite.core.ToolModule t : ctx.tools()) {
            java.io.Serializable s = t.saveState();
            if (s != null) toolStates.put(t.name(), s);
        }
        oos.writeObject(toolStates);
        oos.writeObject(o.includeTasks ? new ArrayList<>(ctx.taskSnapshots()) : new ArrayList<>());
        oos.flush();
        return baos.toByteArray();
    }

    /** Every setting, read fresh: keys() reaches keys this session never read,
     *  which snapshot() (the in-memory cache alone) would silently drop. */
    private static java.util.Map<String, String> allSettings(barfsuite.core.Settings s) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        for (String k : s.keys()) out.put(k, s.get(k, ""));
        return out;
    }

    /**
     * Write every live entry (filtered by scope and tool, bodies slimmed) and a
     * session-state snapshot into {@code target}. The live entries are copied,
     * not moved, so the running session is never disturbed. WebSocket frames
     * are copied whole, like the history.
     */
    static void writeAllTo(SuiteContext ctx, ProjectStore target, SaveOptions o) throws IOException {
        for (LogEntry e : ctx.store().all()) {
            if (o.tools != null && !o.tools.contains(e.tool())) continue;
            if (o.inScopeOnly && !ctx.scope().isInScope(e)) continue;
            boolean drop = !o.keepAuditBodies && barfsuite.core.ProjectOptions.AUDIT_TOOL.equals(e.tool());
            LogEntry rec = e.writtenTo(target, drop, o.bodyCapBytes);
            target.append(ProjectStore.ENTRY, rec.indexBytes());
        }
        for (WebSocketMessage m : ctx.wsStore().all()) {
            WebSocketMessage rec = m.writtenTo(target);
            target.append(ProjectStore.WS, rec.indexBytes());
        }
        target.append(ProjectStore.SNAPSHOT, sessionStateBytes(ctx, o));
    }

    /**
     * Open a project, routing to the single-file store format or, for a file
     * saved by an older build, the previous zip format.
     */
    /** A piece of restore work that fails the way the code around it does. */
    private interface Step { void run() throws Exception; }

    /**
     * Runs a step on the event thread and waits for it; already on the event
     * thread, it just runs. A project restore reads the file off the event
     * thread, but the state it hands out is live interface state (every
     * tool's restoreState included), and handing that over anywhere else
     * deadlocks against a layout in progress: the event thread ends up
     * waiting for a text document's read lock while the restoring thread
     * waits for the AWT tree lock.
     */
    private static void runOnEdt(Step step) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) { step.run(); return; }
        try {
            SwingUtilities.invokeAndWait(() -> {
                try { step.run(); }
                catch (Exception e) { throw new IllegalStateException(e); }
                catch (Error e) { throw e; }
            });
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable c = e.getCause();
            if (c instanceof IllegalStateException s && s.getCause() instanceof Exception ex) throw ex;
            if (c instanceof Exception ex) throw ex;
            if (c instanceof Error err) throw err;
            throw new RuntimeException(c);
        }
    }

    public static int restore(SuiteContext ctx, File file) throws Exception {
        // This open's trust decision is taken once, here: the token, when the
        // owner granted one, belongs to this restore alone. It used to be read
        // back through a static field at apply time, so two restores running
        // at once could spend each other's token. A restore that throws gives
        // the token back - the decision belongs to the attempt that succeeds,
        // and a failed open must not force the owner to trust the file again.
        final boolean trustOnce = file != null && TRUSTED_ONCE.remove(file.getAbsolutePath());
        try {
            installId(ctx.settings());
            if (ProjectStore.looksLikeStore(file)) return openV7(ctx, file, trustOnce);
            int n = restoreV6(ctx, file, trustOnce);
            // Migrate the old zip format to the single-file store in place and bind
            // the session to it, so the project opens disk-backed from now on and its
            // saves are the cheap incremental kind.
            try { bindNew(ctx, file, SaveOptions.fromSettings(ctx)); }
            catch (IOException e) { Debug.error("could not migrate project to the single-file format", e); }
            return n;
        } catch (Exception e) {
            if (trustOnce) TRUSTED_ONCE.add(file.getAbsolutePath());
            throw e;
        }
    }

    /**
     * Read the history out of a project file without opening it as the project:
     * nothing in the running project changes. The store is handed to
     * {@code keep} and must stay open for as long as the items are looked at,
     * since their bodies are read from it when wanted.
     */
    public static List<LogEntry> readHistory(File file, java.util.function.Consumer<java.io.Closeable> keep) throws Exception {
        if (!ProjectStore.looksLikeStore(file)) throw new IOException("Not a Barf Suite project file.");
        ProjectStore store = new ProjectStore(file.toPath(), 8L * 1024 * 1024);
        keep.accept(store);
        java.util.LinkedHashMap<Integer, LogEntry> byNumber = new java.util.LinkedHashMap<>();
        store.scan((type, offset, data) -> {
            try {
                if (type == ProjectStore.ENTRY) {
                    LogEntry le = LogEntry.fromIndex(data, store);
                    byNumber.put(le.number(), le);
                } else if (type == ProjectStore.TOMBSTONE) {
                    byNumber.remove(((data[0] & 0xFF) << 24) | ((data[1] & 0xFF) << 16) | ((data[2] & 0xFF) << 8) | (data[3] & 0xFF));
                }
            } catch (Exception ex) {
                Debug.error("skipping a project record at " + offset + " that could not be read", ex);
            }
        });
        return new ArrayList<>(byNumber.values());
    }

    /**
     * Open a v7 single-file project: scan the record log to rebuild the history
     * index (reading only the small index records, seeking over the bodies) and
     * the latest session-state snapshot, then keep recording into the same file.
     */
    static int openV7(SuiteContext ctx, File file, boolean trustOnce) throws Exception {
        // Opening a file this session already has bound (restoring the current
        // project into itself) would fight this session's own exclusive lock:
        // let go of the file first; the scan below rebuilds the index from it.
        ProjectStore bound = ctx.store().diskStore();
        if (bound != null && sameFile(bound.path().toFile(), file)) {
            ctx.store().detachStore();
            ctx.wsStore().detachStore();
        }
        ProjectStore store = ProjectStore.openExclusive(file.toPath(), 32L * 1024 * 1024);
        java.util.LinkedHashMap<Integer, LogEntry> byNumber = new java.util.LinkedHashMap<>();
        List<WebSocketMessage> frames = new ArrayList<>();
        byte[][] snapshot = { null };
        int[] refused = { 0 };
        store.scan((type, offset, data) -> {
            try {
                if (type == ProjectStore.ENTRY) {
                    LogEntry le = LogEntry.fromIndex(data, store);
                    byNumber.put(le.number(), le);
                } else if (type == ProjectStore.TOMBSTONE) {
                    int n = ((data[0] & 0xFF) << 24) | ((data[1] & 0xFF) << 16)
                            | ((data[2] & 0xFF) << 8) | (data[3] & 0xFF);
                    byNumber.remove(n);
                } else if (type == ProjectStore.WS) {
                    frames.add(WebSocketMessage.fromIndex(data, store));
                } else if (type == ProjectStore.SNAPSHOT) {
                    snapshot[0] = data;
                }
            } catch (InvalidClassException ice) {
                // One record holding something a project file has no business holding:
                // nothing of it was created, so it is left out and the rest still opens.
                refused[0]++;
                Debug.error("skipped a project record at " + offset + " that contains a class not allowed in project files", ice);
            } catch (Exception ex) {
                Debug.error("skipping a corrupt project record at " + offset, ex);
            }
        });
        // The settings block is all or nothing: if any of it is refused the file is not opened at all.
        if (snapshot[0] != null) {
            try {
                ProjectObjectFilter.checkSnapshot(snapshot[0], 7);
            } catch (InvalidClassException ice) {
                try { store.close(); } catch (IOException ignore) {}
                throw ice;
            } catch (Exception other) {
                // Anything else is dealt with where the block is applied, as before.
            }
        }
        if (refused[0] > 0) {
            ctx.alert("suite", refused[0] + (refused[0] == 1 ? " record" : " records") + " in this project file contained data "
                    + "that is not allowed in project files and " + (refused[0] == 1 ? "was" : "were") + " excluded.");
        }
        List<LogEntry> entries = new ArrayList<>(byNumber.values());
        // Everything from here on fans out into the interface: the stores'
        // listeners, the session state (every tool's restoreState, issues,
        // organizer, tasks, the site map). It runs on the event thread -
        // restoring live interface state off it races the window's layout
        // passes and deadlocks the whole suite (the event thread waits for a
        // text document's read lock while the restoring thread waits for the
        // AWT tree lock: the "opening project" hang). The scan above is the
        // part worth keeping off the event thread, and it stays there.
        runOnEdt(() -> {
            ctx.store().useStore(store);   // keep recording into this same file
            ctx.wsStore().useStore(store); // the WebSocket frames too
            ctx.setRestoring(true);
            try {
                ctx.store().replaceAll(entries);
                ctx.wsStore().replaceAll(frames);
                if (snapshot[0] != null) applySessionState(ctx, snapshot[0], trustOnce);
                int max = 0;
                for (LogEntry le : entries) max = Math.max(max, le.number());
                LogEntry.setCounter(max);
                ctx.scopeChanged();
                ctx.siteMapReloaded(entries);
            } finally {
                ctx.setRestoring(false);
            }
        });
        // Reclaim dead space (superseded index records, tombstoned bodies, old
        // snapshots) by rewriting the file compactly when it has grown well past
        // the live data, so a long-churning project does not bloat without bound.
        if (shouldCompact(file, entries)) {
            try { bindNew(ctx, file, SaveOptions.fromSettings(ctx)); }
            catch (IOException e) { Debug.error("compaction on open failed", e); }
        }
        return entries.size();
    }

    /** True when {@code file} holds enough dead space to be worth rewriting on open. */
    private static boolean shouldCompact(File file, List<LogEntry> entries) {
        long live = 0;
        for (LogEntry e : entries) live += e.bytes();
        long size = file.length();
        // Only for files large enough to matter, and only when more than half is dead.
        return size > 16L * 1024 * 1024 && size > live * 2 + 4L * 1024 * 1024;
    }

    // ---- trust (Settings > Suite > Startup behaviour > Unrecognized project files) ----

    /** Marks the installation that saved a project; it travels in the file with the other settings. */
    public static final String INSTALL_ID = "suite.installId";
    public static final String ALWAYS_TRUST = "startup.trustProjects";
    private static final java.util.Set<String> TRUSTED_ONCE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** This installation's mark, made the first time it is asked for. */
    public static String installId(barfsuite.core.Settings s) {
        String id = s.get(INSTALL_ID, "");
        if (id.isEmpty()) { id = java.util.UUID.randomUUID().toString(); s.set(INSTALL_ID, id); }
        return id;
    }

    /** The owner chose to trust this file for the open that follows. */
    public static void trustOnce(File f) { if (f != null) TRUSTED_ONCE.add(f.getAbsolutePath()); }

    /** Whether the settings a file brings are taken as they are: it was saved here, or the owner trusts it for this open. */
    static boolean trusted(SuiteContext ctx, java.util.Map<String, String> saved) {
        return trusted(ctx, saved, false);
    }

    /**
     * The verdict for one restore. {@code trustOnce} is that restore's own
     * decision, consumed when it started, so concurrent opens of two files
     * never spend each other's token. Trusting beyond that falls to the file's
     * own mark: only a file this installation saved is taken as it is.
     * {@code startup.trustProjects} no longer confers full trust - what it
     * still admits is decided in {@link #applySettings}.
     */
    static boolean trusted(SuiteContext ctx, java.util.Map<String, String> saved, boolean trustOnce) {
        if (trustOnce) return true;
        String theirs = saved == null ? null : saved.get(INSTALL_ID);
        return theirs != null && theirs.equals(installId(ctx.settings()));
    }

    /**
     * What an untrusted file may still set: only what describes the project
     * itself. Everything that could make this machine do something (services,
     * paths, the browser, upstream proxies, hotkeys, session rules) stays as it is here.
     */
    static java.util.Map<String, String> harmless(java.util.Map<String, String> saved) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        if (saved == null) return out;
        for (java.util.Map.Entry<String, String> e : saved.entrySet()) {
            String k = e.getKey();
            if (k == null) continue;
            if (k.startsWith("project.") || k.equals(ProjectOptionsKeys.LOG_OUT_OF_SCOPE) || k.equals(ProjectOptionsKeys.OUT_OF_SCOPE_CHOICE)
                    || k.equals(ProjectOptionsKeys.SCOPE_ADVANCED)) out.put(k, e.getValue());
        }
        return out;
    }

    /**
     * The blocks with an "Override options for this project only" switch, by
     * the prefix their settings share. Each is a user-level block: its values
     * go into a project file, and come out of one, only while its switch is on.
     */
    static final String[] OVERRIDABLE = { "auth.", "upstream.", "socks.", "tls.client.", "oast." };

    /**
     * Settings that name files on this computer, and so never travel in a
     * project file: where extensions are loaded from and what they are run
     * with. A project file that could set these could have the next start run
     * a jar of its choosing.
     */
    static final String[] NEVER_IN_A_PROJECT = { "ext." };

    /**
     * The settings a project file carries: everything, less the overridable
     * blocks whose switch is off and the settings that stay with the computer.
     * Upstream-proxy rules travel without their credentials: the lines are
     * written with their user and password fields empty, so no project file -
     * shared, stolen or restored - hands over the routes' secrets.
     */
    static java.util.Map<String, String> projectSettings(java.util.Map<String, String> all) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        if (all == null) return out;
        for (java.util.Map.Entry<String, String> e : all.entrySet()) {
            String k = e.getKey();
            // The REST API's remembered scans are machine/session data: their
            // ids mean nothing on another installation, and the URLs of what
            // was scanned here should not travel in a shared file.
            boolean dropped = barfsuite.core.RestApi.SCANS.equals(k) || staysHere(k);
            if (!dropped && k != null) for (String prefix : OVERRIDABLE) {
                if (k.startsWith(prefix) && !"true".equals(all.get(prefix + "overrideProject"))) { dropped = true; break; }
            }
            if (!dropped) out.put(k, barfsuite.core.UpstreamProxyManager.KEY.equals(k)
                    ? barfsuite.core.UpstreamProxyManager.withoutCredentials(e.getValue()) : e.getValue());
        }
        return out;
    }

    private static boolean staysHere(String key) {
        if (key == null) return false;
        for (String prefix : NEVER_IN_A_PROJECT) if (key.startsWith(prefix)) return true;
        return false;
    }

    private static final class ProjectOptionsKeys {
        static final String LOG_OUT_OF_SCOPE = barfsuite.core.ProjectOptions.LOG_OUT_OF_SCOPE;
        static final String OUT_OF_SCOPE_CHOICE = barfsuite.core.ProjectOptions.OUT_OF_SCOPE_CHOICE;
        static final String SCOPE_ADVANCED = barfsuite.core.ProjectOptions.SCOPE_ADVANCED;
    }

    /**
     * Restore a file's settings and session rules: in full when this open is
     * trusted (the file was saved here, or the owner trusted this file); with
     * the routing and credential blocks refused when the file is foreign but
     * blanket trust is on; pared down to the project's own settings otherwise.
     */
    private static void applySettings(SuiteContext ctx, java.util.Map<String, String> settings,
                                      barfsuite.session.SessionManager.State session, boolean trustOnce) {
        if (trusted(ctx, settings, trustOnce)) {
            // The mark of the installation that saved it is theirs, not ours.
            // A block the file does not override is left out, so this user's own values for it stand.
            java.util.Map<String, String> all = settings == null ? null : projectSettings(settings);
            if (all != null) all.remove(INSTALL_ID);
            ctx.settings().restore(all);
            if (session != null) ctx.sessions().restore(session);
        } else if (ctx.settings().getBool(ALWAYS_TRUST, false)) {
            // Blanket trust has a line it does not cross: a file another
            // installation saved never brings the blocks that would reroute
            // this machine's traffic, hand it credentials, or reconfigure how
            // it resolves names, negotiates TLS, serves its REST API, points
            // its browser or starts up - not even with the switch on. Those
            // apply only when the owner trusts this one file ("Trust this
            // file" when opening), and the session rules, which can rewrite
            // requests just as silently, wait for the same explicit yes.
            java.util.Map<String, String> all = settings == null ? null : projectSettings(settings);
            if (all != null) { all.remove(INSTALL_ID); dropOverridable(all); }
            ctx.settings().restore(all);
            ctx.alert("suite", Lang.t("This project file was saved by another installation: its authentication, upstream proxy, "
                    + "SOCKS, client TLS certificate and OAST settings, its DNS overrides, REST API, startup, TLS "
                    + "negotiation and browser settings, its session handling rules, and its resource limits (response "
                    + "bodies, audit and WebSocket memory, history and logger sizes, stream chunking) were not applied. "
                    + "Open the file with \"Trust this project file\" ticked to apply them.",
                    "Este arquivo de projeto foi salvo por outra instalação: as configurações de autenticação, proxy upstream, "
                  + "SOCKS, certificados TLS de cliente e OAST, as substituições de DNS, a API REST, a inicialização, a "
                  + "negociação TLS e o navegador, as regras de sessão e os limites de recursos (corpos de resposta, memória "
                  + "de auditoria e WebSocket, tamanhos do histórico e do logger, fatiamento de stream) não foram aplicadas. "
                  + "Reabra marcando \"Confiar neste arquivo de projeto\" para aplicá-las."));
        } else {
            ctx.settings().restore(harmless(settings));
            ctx.alert("suite", Lang.t("This project file was saved by another installation and is not trusted: its history, scope and "
                    + "issues were loaded; its settings and session handling rules were not applied (Settings > Suite > Startup behaviour).",
                    "Este arquivo de projeto foi salvo por outra instalação e não é confiável: o histórico, o escopo e os problemas foram "
                  + "carregados; as configurações e as regras de sessão não foram aplicadas (Settings > Suite > Startup behaviour)."));
        }
        installId(ctx.settings());
    }

    /**
     * The blocks a foreign file never brings under blanket trust, beyond the
     * overridable ones: they reroute or reconfigure this machine the same way
     * (DNS overrides redirect its name resolution, the REST API can drive the
     * suite, startup behavior can lower its guard on the next open), and the
     * whole of TLS is refused by prefix - not just the two row keys - because
     * the negotiation settings (protocols, ciphers, renegotiation, the Java
     * algorithm unblocks) shape every outgoing connection just as the
     * certificates do, and the browser choice and the TLS passthrough would
     * point the suite's own traffic where the file's author wants it. The
     * resource ceilings are refused too: they set how much this machine keeps
     * in memory and how much history it holds, which is a cost the file's
     * author must not be able to impose.
     */
    static final String[] BLANKET_REFUSED = {
        "dns.", "rest.", "startup.", "tls.", "browser.", "proxy.tls.passthrough",
        barfsuite.core.ProjectOptions.BODY_CAP_KB, barfsuite.core.ProjectOptions.AUDIT_MEMORY_MB, barfsuite.core.ProjectOptions.WS_MEMORY_MB,
        barfsuite.logger.LoggerTool.MAX_ENTRIES, barfsuite.proxy.HistoryModel.MAX_ENTRIES, barfsuite.agent.AgentEventModel.STREAM_CHUNK
    };

    /** Take the overridable user-level blocks - and, under blanket trust, everything else that reroutes - out of a settings map. */
    private static void dropOverridable(java.util.Map<String, String> settings) {
        settings.keySet().removeIf(k -> {
            if (k == null) return false;
            for (String prefix : OVERRIDABLE) if (k.startsWith(prefix)) return true;
            for (String prefix : BLANKET_REFUSED) if (k.startsWith(prefix)) return true;
            return false;
        });
    }

    /** Apply a session-state snapshot (everything but the history) to the context. */
    @SuppressWarnings("unchecked")
    static void applySessionState(SuiteContext ctx, byte[] block) throws Exception {
        applySessionState(ctx, block, false);
    }

    /** The same, with this restore's own trust decision carried through. */
    @SuppressWarnings("unchecked")
    static void applySessionState(SuiteContext ctx, byte[] block, boolean trustOnce) throws Exception {
        Scope scope;
        java.util.Map<String, String> settings;
        barfsuite.session.SessionManager.State session;
        java.util.List<barfsuite.organizer.OrganizerItem> organizer;
        java.util.List<barfsuite.core.Issue> issues;
        java.util.Map<String, java.io.Serializable> toolStates;
        java.util.List<barfsuite.core.ScanTask.Snapshot> tasks;
        try (ObjectInputStream ois = ProjectObjectFilter.forSnapshot(new ByteArrayInputStream(block))) {
            scope = (Scope) ois.readObject();
            settings = (java.util.Map<String, String>) ois.readObject();
            session = (barfsuite.session.SessionManager.State) ois.readObject();
            organizer = (java.util.List<barfsuite.organizer.OrganizerItem>) ois.readObject();
            issues = (java.util.List<barfsuite.core.Issue>) ois.readObject();
            toolStates = (java.util.Map<String, java.io.Serializable>) ois.readObject();
            tasks = (java.util.List<barfsuite.core.ScanTask.Snapshot>) ois.readObject();
        }
        if (scope != null) {
            ctx.scope().include().clear();
            ctx.scope().include().addAll(scope.include());
            ctx.scope().exclude().clear();
            ctx.scope().exclude().addAll(scope.exclude());
        }
        applySettings(ctx, settings, session, trustOnce);
        if (organizer != null) ctx.organizer().restore(organizer);
        if (issues != null) ctx.restoreIssues(issues);
        if (tasks != null) ctx.restoreTasks(tasks);
        restoreToolStates(ctx, toolStates);
    }

    /**
     * Give every tool the state the file saved for it. One whose tool is not
     * registered, an extension that is not loaded yet or is not installed
     * here, is kept by the context until the tool registers rather than
     * dropped.
     */
    private static void restoreToolStates(SuiteContext ctx, java.util.Map<String, java.io.Serializable> toolStates) {
        if (toolStates == null) return;
        java.util.Map<String, ToolModule> byName = new java.util.HashMap<>();
        for (ToolModule t : ctx.tools()) byName.putIfAbsent(t.name(), t);
        for (java.util.Map.Entry<String, java.io.Serializable> saved : toolStates.entrySet()) {
            ToolModule t = byName.get(saved.getKey());
            if (t == null) {
                ctx.holdToolState(saved.getKey(), saved.getValue());
                continue;
            }
            try { t.restoreState(saved.getValue()); }
            catch (Exception ex) {
                // Name the tool: a panel that comes up empty after a project
                // opens is otherwise mystifying.
                Debug.error("tool '" + t.name() + "' failed to restore its saved state", ex);
            }
        }
    }

    @SuppressWarnings("unchecked")
    static int restoreV6(SuiteContext ctx, File file) throws Exception {
        return restoreV6(ctx, file, false);
    }

    @SuppressWarnings("unchecked")
    static int restoreV6(SuiteContext ctx, File file, boolean trustOnce) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            ZipEntry e = zis.getNextEntry();
            if (e == null) throw new IOException("Input file is not in correct format");
            ObjectInputStream ois = ProjectObjectFilter.forArchive(zis);
            int version = ois.readInt();
            if (version > 6) {
                ctx.alert("suite", "This file was saved by a later version - restore may fail");
            }
            List<LogEntry> entries = (List<LogEntry>) ois.readObject();
            Scope scope = (Scope) ois.readObject();
            java.util.Map<String, String> settings = (java.util.Map<String, String>) ois.readObject();
            barfsuite.session.SessionManager.State session = null;
            if (version >= 2) {
                session = (barfsuite.session.SessionManager.State) ois.readObject();
            }
            java.util.List<barfsuite.organizer.OrganizerItem> organizer = null;
            if (version >= 3) {
                organizer = (java.util.List<barfsuite.organizer.OrganizerItem>) ois.readObject();
            }
            java.util.List<barfsuite.core.Issue> savedIssues = null;
            java.util.Map<String, java.io.Serializable> toolStates = null;
            if (version >= 4) {
                savedIssues = (java.util.List<barfsuite.core.Issue>) ois.readObject();
                toolStates = (java.util.Map<String, java.io.Serializable>) ois.readObject();
            }
            java.util.List<barfsuite.core.ScanTask.Snapshot> savedTasks = null;
            if (version >= 5) {
                savedTasks = (java.util.List<barfsuite.core.ScanTask.Snapshot>) ois.readObject();
            }

            List<LogEntry> restored = entries == null ? new ArrayList<>() : entries;
            // The decoded blocks are reassigned as the stream is read, so the
            // lambda below gets final copies of them.
            final java.util.Map<String, String> fSettings = settings;
            final barfsuite.session.SessionManager.State fSession = session;
            final java.util.List<barfsuite.organizer.OrganizerItem> fOrganizer = organizer;
            final java.util.List<barfsuite.core.Issue> fIssues = savedIssues;
            final java.util.Map<String, java.io.Serializable> fTools = toolStates;
            final java.util.List<barfsuite.core.ScanTask.Snapshot> fTasks = savedTasks;
            // As in openV7: applying the decoded state touches the interface,
            // so it runs on the event thread.
            int[] count = { 0 };
            runOnEdt(() -> {
            ctx.setRestoring(true);
            try {
                ctx.store().replaceAll(restored);
                if (scope != null) {
                    ctx.scope().include().clear();
                    ctx.scope().include().addAll(scope.include());
                    ctx.scope().exclude().clear();
                    ctx.scope().exclude().addAll(scope.exclude());
                }
                applySettings(ctx, fSettings, fSession, trustOnce);
                if (fOrganizer != null) ctx.organizer().restore(fOrganizer);
                if (fIssues != null) ctx.restoreIssues(fIssues);
                if (fTasks != null) ctx.restoreTasks(fTasks);
                restoreToolStates(ctx, fTools);
                int max = 0;
                List<LogEntry> all = ctx.store().all();
                for (LogEntry le : all) max = Math.max(max, le.number());
                LogEntry.setCounter(max);
                ctx.scopeChanged();
                // One bulk rebuild of the site map, not one tree sync per entry.
                ctx.siteMapReloaded(all);
                count[0] = all.size();
            } finally {
                ctx.setRestoring(false);
            }
            });
            return count[0];
        }
    }

    /**
     * Restore with this open trusted, as the restore dialog does with
     * "Trust this project file" ticked: the choice to open the file is the
     * trust decision. For callers that open a file by name - the command line,
     * a script - where there is no dialog to tick the box in.
     */
    public static void restoreTrusted(SuiteContext ctx, java.awt.Component parent, File file,
                                      java.util.function.IntConsumer onDone) {
        trustOnce(file);
        restoreAsync(ctx, parent, file, onDone);
    }

    /**
     * Restore off the event thread, with a small progress dialog, so a large
     * project never freezes the window. The UI fans the restored data out in
     * bulk on the event thread. {@code onDone} runs on the event thread with
     * the number of history items restored.
     */
    public static void restoreAsync(SuiteContext ctx, java.awt.Component parent, File file,
                                    java.util.function.IntConsumer onDone) {
        java.awt.Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        if (owner == null && parent instanceof java.awt.Window w) owner = w;
        final JDialog progress = new JDialog(owner, Lang.t("Opening project", "Abrindo projeto"), java.awt.Dialog.ModalityType.MODELESS);
        JProgressBar bar = new JProgressBar();
        bar.setIndeterminate(true);
        JLabel label = Ui.label(Lang.t("Reading ", "Lendo ") + file.getName() + " (" + (file.length() / (1024 * 1024)) + " MB)...");
        JPanel body = new JPanel(new java.awt.BorderLayout(0, 8));
        body.setBorder(Ui.pad(16, 20, 16, 20));
        body.add(label, java.awt.BorderLayout.NORTH);
        body.add(bar, java.awt.BorderLayout.CENTER);
        progress.setContentPane(body);
        progress.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        progress.pack();
        progress.setSize(Math.max(380, progress.getWidth()), progress.getHeight());
        progress.setLocationRelativeTo(owner);
        progress.setVisible(true);

        Thread t = new Thread(() -> {
            int n = -1;
            Exception failure = null;
            try { n = restore(ctx, file); } catch (Exception e) { failure = e; }
            final int count = n;
            final Exception err = failure;
            SwingUtilities.invokeLater(() -> {
                progress.dispose();
                if (err != null) {
                    JOptionPane.showMessageDialog(parent, Ui.failure("Could not restore the project", "Não foi possível restaurar o projeto", err),
                            Lang.t("error", "erro"), JOptionPane.ERROR_MESSAGE);
                    offerBackup(ctx, parent, file, onDone);
                } else if (onDone != null) {
                    onDone.accept(count);
                }
            });
        }, "project-restore");
        t.setDaemon(true);
        t.start();
    }

    /**
     * A failed open is where the automatic backup earns its keep: when a
     * {@code <project>.bak} sits beside the file, say so and offer to open it.
     * Never opened on its own - the operator chooses. Called on the event
     * thread (from the restore completion above), so the dialog is EDT-safe.
     */
    private static void offerBackup(SuiteContext ctx, java.awt.Component parent, File file,
                                    java.util.function.IntConsumer onDone) {
        File bak = AutoBackup.fileFor(file);
        if (!bak.isFile()) return;
        JButton open = Ui.button(Lang.t("Open the backup", "Abrir o backup"));
        JButton notNow = Ui.button(Lang.t("Not now", "Agora não"));
        JLabel text = Ui.label(Lang.t("The project file could not be opened. A copy made by the automatic backup is available:",
                "Não foi possível abrir o arquivo de projeto. Há uma cópia feita pelo backup automático:") + " " + bak.getName());
        JOptionPane pane = new JOptionPane(text, JOptionPane.QUESTION_MESSAGE, JOptionPane.DEFAULT_OPTION,
                null, new Object[]{open, notNow}, notNow);
        JDialog d = pane.createDialog(parent, Lang.t("Automatic backup available", "Backup automático disponível"));
        open.addActionListener(ev -> { d.dispose(); restoreAsync(ctx, parent, bak, onDone); });
        notNow.addActionListener(ev -> d.dispose());
        d.setVisible(true);
    }
}
