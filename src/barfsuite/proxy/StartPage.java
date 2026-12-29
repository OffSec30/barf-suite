package barfsuite.proxy;

/**
 * The page the proxy serves at {@code http://barfsuite/}: what the built-in
 * browser opens on. A banner with the name and one button, then four columns
 * that each lead somewhere: the documentation, the latest release, the issue
 * list and the source. The CA certificate, which another browser needs, is a
 * link at the foot. One self-contained page: no script, image or font is
 * fetched from anywhere, so opening it puts nothing in the proxy history.
 */
final class StartPage {
    private StartPage() {}

    private static String t(String en, String pt) { return barfsuite.ui.Lang.t(en, pt); }

    /** Where the page's buttons lead. */
    private static final String SITE = barfsuite.ui.AboutDialog.SITE;
    private static final String REPO = barfsuite.ui.Unbuilt.PROJECT_URL;

    /** The skull of the agent console, drawn for a dark ground. */
    private static final String LOGO =
            "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 400 400' role='img' aria-label='Barf Suite'>"
            + "<g fill='#3FE07F'>"
            + "<rect x='76' y='64' width='248' height='216' rx='104'/>"
            + "<rect x='120' y='236' width='160' height='96' rx='26'/></g>"
            // The eye sockets, the nose and the teeth slots, punched in the mark's own ground.
            + "<g fill='#17172C'>"
            + "<circle cx='152' cy='196' r='32'/><circle cx='248' cy='196' r='32'/>"
            + "<path d='M200 230 L182 262 L218 262 Z'/>"
            + "<rect x='149' y='282' width='14' height='40' rx='7'/><rect x='178' y='282' width='14' height='40' rx='7'/>"
            + "<rect x='207' y='282' width='14' height='40' rx='7'/><rect x='236' y='282' width='14' height='40' rx='7'/>"
            + "</g></svg>";

    static String html(int port, String caPem) {
        StringBuilder b = new StringBuilder(8192);
        b.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>Barf Suite</title>")
         .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style>")
         .append("*{box-sizing:border-box}html,body{margin:0}")
         .append("body{font:16px/1.6 system-ui,-apple-system,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#1c2733;background:#F0F5FC;")
         .append("min-height:100vh;display:flex;flex-direction:column}")
         // The banner: a dark ground with a glow of the terminal green at the top and a few faint lines across it.
         .append(".hero{position:relative;overflow:hidden;background:#0B0B1E;color:#fff;padding:64px 40px 150px;")
         .append("background-image:radial-gradient(45% 60% at 50% 0%,rgba(63,224,127,.16),transparent 70%)}")
         .append(".hero svg.lines{position:absolute;inset:0;width:100%;height:100%;pointer-events:none}")
         .append(".in{position:relative;max-width:1180px;margin:0 auto;display:flex;gap:32px;align-items:flex-start}")
         .append(".mark{flex:none;width:84px;height:84px;margin-top:14px;border-radius:16px;background:#17172C;border:1px solid rgba(63,224,127,.55);")
         .append("box-shadow:0 0 22px rgba(63,224,127,.35);display:flex;align-items:center;justify-content:center}.mark svg{width:60px;height:60px}")
         .append("h1{font-size:88px;line-height:1.1;margin:0;font-weight:800;letter-spacing:-2.5px;white-space:nowrap}h1 span{color:#3FE07F;text-shadow:0 0 26px rgba(63,224,127,.45)}")
         .append(".lead{font-size:28px;line-height:1.4;color:#E6E6EE;max-width:740px;margin:26px 0 0}")
         .append(".note{font:15px ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;color:#C9C9D6;margin:22px 0 0}")
         .append("a.btn{display:inline-block;font-weight:700;color:#062B18;background:#3FE07F;text-decoration:none;border-radius:999px;")
         .append("box-shadow:0 1px 3px rgba(6,43,24,.25);transition:background .18s ease,box-shadow .18s ease,transform .18s ease}")
         .append("a.btn:hover{background:#0C9E58;box-shadow:0 6px 18px rgba(12,158,88,.4);transform:translateY(-1px)}")
         .append("a.btn:active{transform:translateY(0)}")
         .append(".hero a.btn{font-size:18px;padding:18px 36px;margin-top:36px}")
         .append(".cols{flex:1;display:grid;grid-template-columns:repeat(4,1fr);gap:40px;padding:76px 40px 40px}")
         .append(".cols h2{font-size:21px;margin:0 0 12px;color:#0B0B1E}.cols p{margin:0 0 24px;color:#4A5563;min-height:78px}")
         .append(".cols a.btn{font-size:15px;padding:11px 20px}")
         .append("footer{text-align:center;padding:26px 40px 22px;font-size:13px}footer a{color:#1c2733}")
         .append("@media(max-width:1300px){h1{font-size:56px;letter-spacing:-1.5px;white-space:normal}.lead{font-size:22px}.cols{grid-template-columns:repeat(2,1fr)}.cols p{min-height:0}}")
         .append("@media(max-width:640px){.in{flex-direction:column}h1{font-size:44px}.cols{grid-template-columns:1fr}}")
         .append("</style></head><body>");
        b.append("<div class=\"hero\">")
         .append("<svg class=\"lines\" viewBox=\"0 0 1900 620\" preserveAspectRatio=\"xMidYMid slice\" fill=\"none\" stroke=\"#3FE07F\" stroke-opacity=\".13\" stroke-width=\"2\">")
         .append("<path d=\"M-40 560 L420 40 L900 40\"/><path d=\"M300 620 L640 250 L1500 250 L1500 620\"/><path d=\"M1180 620 L1620 90 L1960 90\"/><path d=\"M1700 300 L1960 20\"/></svg>")
         .append("<div class=\"in\"><div class=\"mark\">").append(LOGO).append("</div><div>")
         .append("<h1>").append(t("Barf Suite, <span>under your control.</span>", "Barf Suite, <span>sob o seu controle.</span>")).append("</h1>")
         .append("<p class=\"lead\">").append(t("A complete toolkit for web security testing, free for everyone: proxy, repeater, intruder, scanner and more in one application.",
                 "Um conjunto completo de ferramentas para testes de segurança web, gratuito para todos: proxy, repeater, intruder, scanner e mais em uma única aplicação.")).append("</p>")
         .append("<p class=\"note\">").append(t("Free to use, study and change.", "Livre para usar, estudar e modificar.")).append("</p>")
         .append("<a class=\"btn\" href=\"").append(SITE).append("\">").append(t("Learn more", "Saiba mais")).append("</a>")
         .append("</div></div></div>");
        b.append("<div class=\"cols\">");
        column(b, t("Documentation", "Documentação"),
                t("Learn what each tool does and how to use it, with the guide that is kept up to date with every release.",
                  "Aprenda o que cada ferramenta faz e como usá-la, com o guia mantido em dia a cada versão."),
                t("Read the documentation", "Ler a documentação"), REPO + "#readme");
        column(b, t("Latest release", "Versão mais recente"),
                t("See what is new in Barf Suite and download the newest version for your machine.",
                  "Veja o que há de novo no Barf Suite e baixe a versão mais recente para a sua máquina."),
                t("Get the latest release", "Obter a versão mais recente"), REPO + "/releases/latest");
        column(b, t("Report a problem", "Relatar um problema"),
                t("Found a fault, or missing something you need? Tell us about it and follow its progress.",
                  "Encontrou uma falha ou sente falta de algo que precisa? Conte-nos e acompanhe o progresso."),
                t("Open an issue", "Abrir uma issue"), REPO + "/issues");
        column(b, t("Source code", "Código-fonte"),
                t("Barf Suite is developed in the open. Read the code, build it yourself, or help to improve it.",
                  "O Barf Suite é desenvolvido abertamente. Leia o código, compile você mesmo ou ajude a melhorá-lo."),
                t("View the source", "Ver o código-fonte"), REPO);
        b.append("</div>");
        b.append("<footer><a href=\"/cert/download\">").append(t("Barf Suite CA certificate", "Certificado CA do Barf Suite")).append("</a></footer>");
        b.append("</body></html>");
        return b.toString();
    }

    private static void column(StringBuilder b, String title, String text, String button, String link) {
        b.append("<div><h2>").append(title).append("</h2><p>").append(text).append("</p>")
         .append("<a class=\"btn\" href=\"").append(link).append("\">").append(button).append("</a></div>");
    }
}
