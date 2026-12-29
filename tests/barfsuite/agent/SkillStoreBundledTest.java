package barfsuite.agent;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The bundled skills are written-if-missing into {home}/skills/ on boot. The
 * red team generation (web app, REST, SOAP, WebSocket, IP:port, auth,
 * injection, post-ex) must land in homes that already had the first three.
 */
public final class SkillStoreBundledTest {

    public void run() {
        Harness.suite("agent bundled skills");

        Harness.test("first boot writes every bundled skill", () -> {
            Path home = tempDir();
            SkillStore store = new SkillStore(home);
            List<String> names = store.list().stream().map(m -> (String) m.get("name")).toList();
            Expect.equal(names.size(), 12, "3 originals + 9 red team skills");
            for (String name : new String[]{
                    "recon-web", "api-probe", "soap-basics",
                    "web-app-pentest", "rest-api-deep", "soap-xml-deep", "websocket-pentest",
                    "ip-port-services", "auth-jwt-session", "injection-playbook", "webshell-postex"}) {
                Expect.isTrue(names.contains(name), "skill present: " + name);
                Expect.isTrue(Files.exists(home.resolve("skills").resolve(name + ".md")),
                        "file written: " + name + ".md");
            }
        });

        Harness.test("skill bodies parse back with name + description + content", () -> {
            Path home = tempDir();
            SkillStore store = new SkillStore(home);
            String body = store.get("web-app-pentest");
            Expect.isTrue(body != null && body.length() > 500, "content non-trivial");
            Expect.isTrue(!body.contains("name:"), "frontmatter stripped from content");
            String shell = store.get("webshell-postex");
            Expect.isTrue(shell != null && shell.contains("authoriz"), "postex skill carries authorization framing");
            String ip = store.get("ip-port-services");
            Expect.isTrue(ip != null && ip.contains("8080"), "IP:port skill mentions concrete ports");
        });

        Harness.test("second boot does not rewrite user edits", () -> {
            Path home = tempDir();
            new SkillStore(home);
            Path file = home.resolve("skills").resolve("injection-playbook.md");
            overwrite(file, "---\nname: injection-playbook\ndescription: edited\n---\n\nedited body");
            SkillStore second = new SkillStore(home);
            Expect.isTrue(second.get("injection-playbook").contains("edited body"),
                    "existing file is left alone on a later boot");
        });
    }

    private static void overwrite(Path file, String content) {
        try {
            Files.writeString(file, content);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Path tempDir() {
        try {
            Path p = Files.createTempDirectory("barf-skills-test");
            p.toFile().deleteOnExit();
            return p;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
