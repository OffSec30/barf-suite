package barfsuite.ui;

/**
 * Classifies the "engagement tool" sinks, which the reference groups in an
 * Engagement tools submenu rather than listing flat beside Repeater and Intruder.
 */
public final class Engagement {
    private Engagement() {}

    /** True for a sink that belongs in the Engagement tools submenu. */
    public static boolean isEngagement(String t) {
        return "CSRF PoC".equals(t) || "clickjacking PoC".equals(t) || "content discovery".equals(t)
                || "find references".equals(t) || "find comments".equals(t)
                || "find scripts".equals(t) || "analyse target".equals(t)
                || "compare site maps".equals(t);
    }

    /**
     * True for an engagement tool that needs one specific request to work on, so
     * it only makes sense where there is a single request (a CSRF PoC), not on a
     * host or folder. Content discovery works from a path, so it does not.
     */
    public static boolean needsRequest(String t) {
        return "CSRF PoC".equals(t) || "clickjacking PoC".equals(t);
    }

    /** The submenu label for an engagement tool. */
    public static String label(String t) {
        return switch (t) {
            case "CSRF PoC" -> Lang.t("Generate CSRF PoC", "Gerar PoC de CSRF");
            case "clickjacking PoC" -> Lang.t("Generate clickjacking PoC", "Gerar PoC de clickjacking");
            case "content discovery" -> Lang.t("Discover content", "Descobrir conteúdo");
            case "find references" -> Lang.t("Find references", "Encontrar referências");
            case "find comments" -> Lang.t("Find comments", "Encontrar comentários");
            case "find scripts" -> Lang.t("Find scripts", "Encontrar scripts");
            case "analyse target" -> Lang.t("Analyse target", "Analisar alvo");
            case "compare site maps" -> Lang.t("Compare site maps", "Comparar mapas do site");
            default -> t;
        };
    }
}
