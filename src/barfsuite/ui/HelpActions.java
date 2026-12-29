package barfsuite.ui;

import barfsuite.core.SuiteContext;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/** What the Help menu's entries do: diagnostics, the browser health check and removing the suite's files. */
public final class HelpActions {

    private HelpActions() {}

    /** The facts someone needs when reporting a problem, as plain text. Nothing about the project or its targets. */
    public static String diagnostics() {
        Runtime rt = Runtime.getRuntime();
        long mb = 1024L * 1024L;
        StringBuilder sb = new StringBuilder();
        sb.append("Barf Suite ").append(Main.VERSION).append('\n');
        sb.append("Java: ").append(System.getProperty("java.version")).append(" (").append(System.getProperty("java.vendor")).append(")\n");
        sb.append("Runtime: ").append(System.getProperty("java.vm.name")).append(' ').append(System.getProperty("java.vm.version")).append('\n');
        sb.append("Operating system: ").append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.version"))
          .append(" (").append(System.getProperty("os.arch")).append(")\n");
        sb.append("Processors: ").append(rt.availableProcessors()).append('\n');
        sb.append("Memory: ").append((rt.totalMemory() - rt.freeMemory()) / mb).append(" MB used, ").append(rt.totalMemory() / mb)
          .append(" MB allocated, ").append(rt.maxMemory() / mb).append(" MB limit\n");
        sb.append("Headless: ").append(GraphicsEnvironment.isHeadless()).append('\n');
        if (!GraphicsEnvironment.isHeadless()) {
            try {
                Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
                sb.append("Screen: ").append(screen.width).append(" x ").append(screen.height).append('\n');
            } catch (RuntimeException ignored) {}
        }
        sb.append("Display scale: ").append(System.getProperty("sun.java2d.uiScale", "1")).append('\n');
        sb.append("Temporary files: ").append(System.getProperty("java.io.tmpdir")).append('\n');
        sb.append("Browser: ").append(barfsuite.proxy.EmbeddedBrowser.available() ? "found" : "not found").append('\n');
        return sb.toString();
    }

    public static void showDiagnostics(Component parent) {
        JTextArea text = new JTextArea(diagnostics());
        text.setFont(Ui.MONO);
        text.setEditable(false);
        JScrollPane sp = Ui.scroll(text);
        sp.setPreferredSize(new Dimension(560, 260));
        Object[] options = { Lang.t("Copy to clipboard", "Copiar para a área de transferência"), Lang.t("Close", "Fechar") };
        int r = JOptionPane.showOptionDialog(parent, sp, Lang.t("Diagnostics", "Diagnóstico"), JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[1]);
        if (r == 0) MessageActions.clip(text.getText());
    }

    /** One line of the browser health check. */
    public record Check(String name, boolean ok, String detail) {}

    public static List<Check> browserHealth(String binary, String driver, boolean listenerRunning, boolean caReady) {
        List<Check> out = new ArrayList<>();
        out.add(new Check(Lang.t("Browser found", "Navegador encontrado"), binary != null, binary != null ? binary
                : Lang.t("Browser not installed. Open browser downloads the Barf Suite browser on first use.",
                        "Navegador não instalado. Abrir navegador baixa o navegador do Barf Suite no primeiro uso.")));
        boolean runnable = binary != null && Files.isExecutable(Path.of(binary));
        out.add(new Check(Lang.t("Browser can be started", "O navegador pode ser iniciado"), runnable, runnable ? Lang.t("The file is executable.", "O arquivo é executável.")
                : Lang.t("The browser file is missing or not executable.", "O arquivo do navegador está ausente ou não é executável.")));
        out.add(new Check(Lang.t("Browser driver found", "Driver do navegador encontrado"), driver != null, driver != null ? driver
                : Lang.t("Driver not found. The browser still opens, without automation.",
                        "Driver não encontrado. O navegador ainda abre, sem automação.")));
        out.add(new Check(Lang.t("Proxy listener running", "Ouvinte do proxy em execução"), listenerRunning, listenerRunning
                ? Lang.t("A proxy listener is available to receive browser traffic.", "Há um ouvinte de proxy disponível para receber o tráfego do navegador.")
                : Lang.t("No listener is running. Start one in Settings > Tools > Proxy.",
                        "Nenhum ouvinte em execução. Inicie um em Configurações > Ferramentas > Proxy.")));
        out.add(new Check(Lang.t("CA certificate ready", "Certificado CA pronto"), caReady, caReady
                ? Lang.t("HTTPS traffic can be intercepted.", "O tráfego HTTPS pode ser interceptado.")
                : Lang.t("The CA certificate could not be read.", "Não foi possível ler o certificado CA.")));
        return out;
    }

    public static void showBrowserHealth(Component parent, boolean listenerRunning, boolean caReady) {
        List<Check> checks = browserHealth(barfsuite.proxy.EmbeddedBrowser.findBinary(), barfsuite.proxy.EmbeddedBrowser.findDriver(), listenerRunning, caReady);
        StringBuilder sb = new StringBuilder("<html><table cellpadding='3'>");
        for (Check c : checks) {
            sb.append("<tr><td><b>").append(c.ok() ? Lang.t("Pass", "Passou") : Lang.t("Fail", "Falhou")).append("</b></td><td>").append(c.name()).append("</td><td>")
              .append(c.detail().replace("&", "&amp;").replace("<", "&lt;")).append("</td></tr>");
        }
        sb.append("</table></html>");
        JLabel l = new JLabel(sb.toString());
        l.setFont(Ui.PLAIN);
        JOptionPane.showMessageDialog(parent, l, Lang.t("Browser health check", "Verificação de saúde do navegador"), JOptionPane.PLAIN_MESSAGE);
    }

    /** Delete a folder and everything in it. Returns how many files and folders went. */
    public static int deleteTree(Path root) throws IOException {
        if (root == null || !Files.exists(root)) return 0;
        int[] n = { 0 };
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException { Files.delete(f); n[0]++; return FileVisitResult.CONTINUE; }
            @Override public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException { Files.delete(d); n[0]++; return FileVisitResult.CONTINUE; }
        });
        return n[0];
    }

    /**
     * "Clean Barf Suite from computer": after the owner confirms by typing the
     * word, the settings, the CA certificate and the library are removed and
     * the suite closes. Project files are the owner's and are not touched.
     */
    public static void cleanFromComputer(Component parent, SuiteContext ctx) {
        Path home = Path.of(System.getProperty("user.home", "."), ".barfsuite");
        String typed = JOptionPane.showInputDialog(parent,
                Lang.t("This removes Barf Suite's data from this computer and closes the application:\n\n"
                      + "  - all user settings\n"
                      + "  - the CA certificate and its key (browsers that trust it will require the new certificate)\n"
                      + "  - the configuration library and saved items in ", "Isto remove os dados do Barf Suite deste computador e fecha o aplicativo:\n\n"
                      + "  - todas as configurações do usuário\n"
                      + "  - o certificado CA e sua chave (navegadores que confiam nele exigirão o novo certificado)\n"
                      + "  - a biblioteca de configurações e os itens salvos em ") + home + "\n\n"
              + Lang.t("Project files saved elsewhere are not affected. This cannot be undone.\n\n"
                      + "Type CLEAN to confirm.", "Arquivos de projeto salvos em outros locais não são afetados. Isto não pode ser desfeito.\n\n"
                      + "Digite CLEAN para confirmar."), Lang.t("Clean Barf Suite from computer", "Limpar o Barf Suite do computador"), JOptionPane.WARNING_MESSAGE);
        if (typed == null || !typed.trim().equals("CLEAN")) return;
        try {
            deleteTree(home);
            // keys(), not snapshot(): the in-memory cache only holds what this
            // session has read, and a "remove everything" that leaves settings
            // it never touched is not a removal.
            for (String k : ctx.settings().keys()) ctx.settings().remove(k);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(parent, Ui.failure("Could not remove all data", "Não foi possível remover todos os dados", e),
                    Lang.t("Clean Barf Suite from computer", "Limpar o Barf Suite do computador"), JOptionPane.ERROR_MESSAGE);
            return;
        }
        JOptionPane.showMessageDialog(parent, Lang.t("Barf Suite's data has been removed. The application will now close.",
                "Os dados do Barf Suite foram removidos. O aplicativo será fechado agora."),
                Lang.t("Clean Barf Suite from computer", "Limpar o Barf Suite do computador"), JOptionPane.INFORMATION_MESSAGE);
        System.exit(0);
    }
}
