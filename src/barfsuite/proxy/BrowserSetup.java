package barfsuite.proxy;

import barfsuite.core.SuiteContext;
import barfsuite.ui.Lang;
import barfsuite.ui.Ui;

import javax.swing.*;
import java.awt.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Opens the browser through the proxy and, when there is no browser on the
 * then the browser opens. Nothing is left for the user to install by hand.
 */
public final class BrowserSetup {

    private BrowserSetup() {}

    public static void open(Component parent, SuiteContext ctx, ProxyServer server) {
        boolean relax = ctx.settings().getBool(BrowserFlags.RELAX_KEY, true);
        String err = EmbeddedBrowser.launch(server, "http://barfsuite/", relax);
        if (err == null) {
            ctx.alert("proxy", "launched browser through the proxy, " + BrowserFlags.describe(relax));
        } else if (EmbeddedBrowser.NO_BROWSER.equals(err) && BrowserInstaller.supported()) {
            fetchThenOpen(parent, ctx, server);
        } else {
            JOptionPane.showMessageDialog(parent, EmbeddedBrowser.NO_BROWSER.equals(err)
                    ? Lang.t("No Chromium-based browser was found, and the bundled browser supports ",
                             "Nenhum navegador baseado em Chromium foi encontrado, e o navegador embutido suporta apenas ")
                      + BrowserInstaller.PLATFORMS + Lang.t(" only.", ".") : err,
                    Lang.t("Open browser", "Abrir navegador"), JOptionPane.WARNING_MESSAGE);
        }
    }

    private static void fetchThenOpen(Component parent, SuiteContext ctx, ProxyServer server) {
        Window owner = parent instanceof Window w ? w : SwingUtilities.getWindowAncestor(parent);
        fetchThen(owner, ctx, Lang.t("Open browser", "Abrir navegador"),
                Lang.t("Barf Suite's browser is not installed.\nDownload it now? The download is about 250 MB and is required only once.\n"
                     + "It is verified against a pinned SHA-256 checksum before anything is unpacked.",
                       "O navegador do Barf Suite não está instalado.\nBaixá-lo agora? O download tem cerca de 250 MB e é necessário apenas uma vez.\n"
                     + "Ele é conferido contra um checksum SHA-256 fixado antes que qualquer arquivo seja descompactado."), () -> {
            String err = EmbeddedBrowser.launch(server, "http://barfsuite/", ctx.settings().getBool(BrowserFlags.RELAX_KEY, true));
            if (err != null) JOptionPane.showMessageDialog(owner, err, Lang.t("Open browser", "Abrir navegador"), JOptionPane.WARNING_MESSAGE);
        });
    }

    /**
     * A scan drives the browser: it crawls the pages JavaScript builds. Where
     * the browser is missing the scan does not start weaker without it; the
     * browser is fetched first, and the scan starts when it is there.
     *
     * @return true when the browser is there and the scan can start now
     */
    public static boolean readyOrFetch(Window owner, SuiteContext ctx, Runnable startScan) {
        if (EmbeddedBrowser.readyForScans()) return true;
        if (!BrowserInstaller.supported()) {
            JOptionPane.showMessageDialog(owner, Lang.t("The scan needs Barf Suite's browser, which supports ",
                    "O scan precisa do navegador do Barf Suite, que suporta apenas ")
                    + BrowserInstaller.PLATFORMS + Lang.t(" only.", "."),
                    Lang.t("New scan", "Novo scan"), JOptionPane.WARNING_MESSAGE);
            return false;
        }
        fetchThen(owner, ctx, Lang.t("New scan", "Novo scan"),
                Lang.t("The scan needs Barf Suite's browser, which is not installed.\nDownload it now? The download is about 250 MB and is required only once.\n"
                     + "It is verified against a pinned SHA-256 checksum before anything is unpacked.",
                       "O scan precisa do navegador do Barf Suite, que não está instalado.\nBaixá-lo agora? O download tem cerca de 250 MB e é necessário apenas uma vez.\n"
                     + "Ele é conferido contra um checksum SHA-256 fixado antes que qualquer arquivo seja descompactado."),
                startScan);
        return false;
    }

    /** Ask, fetch the browser with its progress shown, then carry on with {@code then}. */
    private static void fetchThen(Window owner, SuiteContext ctx, String title, String question, Runnable then) {
        String download = Lang.t("Download", "Baixar");
        int go = JOptionPane.showOptionDialog(owner, question,
                title, JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                new Object[]{ download, Lang.t("Cancel", "Cancelar") }, download);
        if (go != 0) return;

        JDialog d = new JDialog(owner, Lang.t("Downloading browser", "Baixando o navegador"), Dialog.ModalityType.MODELESS);
        d.setIconImages(barfsuite.ui.AppIcon.images());   // its own, set before it is shown
        JLabel step = Ui.label(Lang.t("Starting", "Iniciando"));
        JProgressBar bar = new JProgressBar(0, 1000);
        bar.setPreferredSize(new Dimension(Ui.em(360), Ui.em(8)));
        JButton cancel = Ui.button(Lang.t("Cancel", "Cancelar"));
        AtomicBoolean cancelled = new AtomicBoolean();
        cancel.addActionListener(e -> { cancelled.set(true); cancel.setEnabled(false); step.setText(Lang.t("Cancelling", "Cancelando")); });
        JPanel p = new JPanel(new BorderLayout(0, 10));
        p.setBorder(Ui.pad(15, 15, 15, 15));
        p.add(step, BorderLayout.NORTH);
        p.add(bar, BorderLayout.CENTER);
        JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        south.add(cancel);
        p.add(south, BorderLayout.SOUTH);
        d.setContentPane(p);
        d.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        d.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) { cancel.doClick(); }
        });
        d.pack();
        d.setLocationRelativeTo(owner);
        d.setVisible(true);

        long[] shown = { 0 };
        Thread t = new Thread(() -> {
            String failure = null;
            try {
                BrowserInstaller.install(EmbeddedBrowser.installDir(), (what, done, total) -> {
                    long now = System.currentTimeMillis();
                    if (now - shown[0] < 100 && done != total) return;   // ten updates a second is plenty
                    shown[0] = now;
                    SwingUtilities.invokeLater(() -> {
                        if (cancelled.get()) return;
                        bar.setIndeterminate(total <= 0);
                        if (total > 0) bar.setValue((int) (done * 1000 / total));
                        step.setText(total > 0 ? what + ": " + done / 1_000_000 + Lang.t(" of ", " de ") + total / 1_000_000 + " MB" : what);
                    });
                }, cancelled::get);
            } catch (Exception ex) {
                barfsuite.core.Debug.error("browser download failed", ex);
                failure = String.valueOf(ex.getMessage());
            }
            String result = failure;
            SwingUtilities.invokeLater(() -> {
                d.dispose();
                if (cancelled.get()) return;
                if (result != null) {
                    JOptionPane.showMessageDialog(owner, Lang.t("The browser could not be downloaded: ", "Não foi possível baixar o navegador: ")
                            + Lang.t("the details are in the debug log.", "os detalhes estão no log de depuração."),
                            title, JOptionPane.WARNING_MESSAGE);
                    return;
                }
                ctx.setBrowserBinary(EmbeddedBrowser.findBinary());
                ctx.alert("proxy", "downloaded Barf Suite's browser");
                then.run();
            });
        }, "browser-download");
        t.setDaemon(true);
        t.start();
    }
}
