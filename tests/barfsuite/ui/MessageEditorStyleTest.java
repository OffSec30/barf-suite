package barfsuite.ui;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.awt.Color;
import java.util.regex.Pattern;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;

/** The editor's render caches: styles kept per colour and boldness, mark patterns kept once compiled. */
public final class MessageEditorStyleTest {

    public void run() {
        Harness.suite("message editor style caches");

        Harness.test("a style is built once per colour and boldness, then reused", () -> {
            SimpleAttributeSet first = MessageEditor.attributes(new Color(0x1F, 0x6F, 0xEB), true);
            SimpleAttributeSet again = MessageEditor.attributes(new Color(0x1F, 0x6F, 0xEB), true);
            Expect.isTrue(first == again, "the same colour and boldness share one style");
            Expect.isTrue(StyleConstants.isBold(first), "bold is kept");
            Expect.isTrue(StyleConstants.getForeground(first).equals(new Color(0x1F, 0x6F, 0xEB)), "the colour is kept");

            SimpleAttributeSet plain = MessageEditor.attributes(new Color(0x1F, 0x6F, 0xEB), false);
            Expect.isFalse(plain == first, "a different boldness is a different style");
            Expect.isFalse(StyleConstants.isBold(plain), "plain is kept plain");

            SimpleAttributeSet other = MessageEditor.attributes(new Color(0xEB, 0x6F, 0x1F), true);
            Expect.isFalse(other == first, "a different colour is a different style");
        });

        Harness.test("colours that are equal as values share a style, whatever object holds them", () -> {
            // The theme reassigns its colours when it changes; the cache keys
            // on the colour's value, so a re-themed render still finds its style.
            Color theme = new Color(0x23, 0x77, 0x14);
            SimpleAttributeSet a = MessageEditor.attributes(theme, false);
            SimpleAttributeSet b = MessageEditor.attributes(new Color(theme.getRGB()), false);
            Expect.isTrue(a == b, "equal colours, one style");
        });

        Harness.test("a mark's pattern is compiled once and reused", () -> {
            Pattern first = MessageEditor.loose("session");
            Pattern again = MessageEditor.loose("session");
            Expect.isTrue(first == again, "the same mark finds the pattern already compiled");
            Pattern other = MessageEditor.loose("sessionId");
            Expect.isFalse(other == first, "a different mark is a different pattern");
        });

        Harness.test("marks that differ only in white space share one pattern", () -> {
            // The key is the built pattern, not the mark: white space compiles
            // to \s* whatever it was.
            Pattern one = MessageEditor.loose("a b");
            Pattern two = MessageEditor.loose("a  b");
            Pattern three = MessageEditor.loose("a\tb");
            Expect.isTrue(one == two, "two spaces, one pattern");
            Expect.isTrue(one == three, "a tab, the same pattern again");
        });

        Harness.test("the pattern finds the mark as it stands and where white space moved", () -> {
            Pattern p = MessageEditor.loose("a b");
            Expect.isTrue(p.matcher("value: a b :end").find(), "as it stands");
            Expect.isTrue(p.matcher("value: a  b :end").find(), "an extra space");
            Expect.isTrue(p.matcher("value: a\n\tb :end").find(), "a line break in its place");
            Expect.isFalse(p.matcher("value: axb :end").find(), "only white space is flexible");
        });

        Harness.test("the pattern bridges the tags of the pretty view", () -> {
            Pattern p = MessageEditor.loose("<b>hi</b>");
            Expect.isTrue(p.matcher("<b>hi</b>").find(), "as it stands");
            Expect.isTrue(p.matcher("<b> hi </b>").find(), "white space inside the tags");
            Expect.isTrue(p.matcher("text <b>hi</b> text").find(), "in a run of text");
        });

        Harness.test("a session that marks more terms than the cache keeps still finds them", () -> {
            int marks = MessageEditor.LOOSE_CACHE_MAX + 50;
            for (int i = 0; i < marks; i++) MessageEditor.loose("term" + i);
            Pattern evicted = MessageEditor.loose("term0");
            Expect.isTrue(evicted.matcher("a term0 here").find(), "the oldest was rebuilt and still works");
            Expect.isTrue(MessageEditor.loose("term" + (marks - 1)) == MessageEditor.loose("term" + (marks - 1)),
                    "the newest is still the one kept");
        });
    }
}
