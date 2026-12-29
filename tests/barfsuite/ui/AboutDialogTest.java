package barfsuite.ui;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

/**
 * The about box links are real addresses and the box carries the product's
 * blog: placeholders like "#" produced an NPE on every click.
 */
public final class AboutDialogTest {

    public void run() {
        Harness.suite("about dialog links");

        Harness.test("every about link is an absolute address, never a placeholder", () -> {
            for (String u : new String[]{AboutDialog.REPO, AboutDialog.SITE, AboutDialog.BLOG}) {
                Expect.isTrue(u.startsWith("https://"), "the link is absolute: " + u);
            }
        });

        Harness.test("the rendered box carries the four destinations and the blog", () -> {
            String html = AboutDialog.html();
            Expect.isTrue(html.contains(AboutDialog.REPO), "the repository link is present");
            Expect.isTrue(html.contains("/releases/latest"), "the release link is present");
            Expect.isTrue(html.contains(AboutDialog.SITE), "the project site link is present");
            Expect.isTrue(html.contains("/CONTRIBUTING.md"), "the contribute link is present");
            Expect.isTrue(html.contains(AboutDialog.BLOG), "the OffSec Blog link is present");
            Expect.isTrue(!html.contains("href='#'"), "no placeholder href survives");
        });
    }
}
