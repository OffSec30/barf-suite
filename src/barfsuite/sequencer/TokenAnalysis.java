package barfsuite.sequencer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Sequencer's token randomness analysis as a pure function - the exact
 * statistics the AnalysisWindow shows (FIPS monobit/poker/runs/long-run,
 * spectral, chi-square, serial correlation, compression), without any Swing.
 * Used by the agent's sequencer_analyze tool so it reasons over the same
 * numbers the operator's window would.
 *
 * <p>Every value returned is JSON-safe (String/Number/Boolean/Map/List only).
 */
public final class TokenAnalysis {

    private TokenAnalysis() {}

    /** Verdict token of one test report ("PASS", "FAIL", "n/a", "review"...). */
    private static final Pattern VERDICT = Pattern.compile("(?m)^\\s*(?:FIPS )?result\\s*:\\s*(\\S+)");

    /** The sample preparation the UI uses with every option off: no base64, no length filter, pad short tokens with '0'. */
    private static final int NO_LENGTH_FILTER = -1;

    /**
     * Analyse a token sample end to end. Tokens are prepared exactly like the
     * manual-load window (base64 off, no length-deviation filter, start-padded
     * with '0'), then every enabled-by-default test runs over the shared bit
     * stream (capped at 20000 bits, as in the UI).
     */
    public static Map<String, Object> analyze(List<String> rawTokens) {
        List<String> tokens = SequencerTool.prepare(
                rawTokens == null ? new ArrayList<>() : new ArrayList<>(rawTokens),
                false, NO_LENGTH_FILTER, true, '0');

        Map<String, Object> out = new LinkedHashMap<>();
        int n = tokens.size();
        boolean[] bits = SequencerTool.toBits(tokens);
        double effective = n == 0 ? 0 : SequencerTool.effectiveEntropy(tokens);

        out.put("tokens", n);
        out.put("shortest", n == 0 ? 0 : SequencerTool.shortest(tokens));
        out.put("longest", SequencerTool.longest(tokens));
        out.put("bits", bits.length);
        // Rounded to the 4 decimals the UI shows - computed, not parsed back
        // from fmt(): that string uses the default locale, so its decimal
        // separator may be a comma and Double.parseDouble would throw.
        out.put("effectiveEntropyBits", Math.round(effective * 10000.0) / 10000.0);
        out.put("grade", SequencerTool.grade(effective));
        out.put("reliability", SequencerTool.reliability(n));

        List<Map<String, Object>> tests = new ArrayList<>();
        addTest(tests, "FIPS monobit", SequencerTool.monobit(bits));
        addTest(tests, "FIPS poker", SequencerTool.poker(bits));
        addTest(tests, "FIPS runs", SequencerTool.runs(bits));
        addTest(tests, "FIPS long run", SequencerTool.longRun(bits));
        addTest(tests, "spectral", SequencerTool.spectral(bits));
        addTest(tests, "chi-square", SequencerTool.chiSquare(bits));
        addTest(tests, "serial correlation", SequencerTool.serialCorrelation(bits));
        addTest(tests, "compression", SequencerTool.compressionTest(tokens));
        out.put("tests", tests);

        int failed = 0, passed = 0, other = 0;
        for (Map<String, Object> t : tests) {
            switch (String.valueOf(t.get("verdict")).toUpperCase(Locale.ROOT)) {
                case "PASS" -> passed++;
                case "FAIL" -> failed++;
                default -> other++;
            }
        }
        out.put("failedCount", failed);
        out.put("passedCount", passed);
        out.put("inconclusiveCount", other);
        boolean empty = tests.isEmpty()
                || tests.stream().allMatch(t -> "N/A".equals(String.valueOf(t.get("verdict")).toUpperCase(Locale.ROOT)));
        out.put("verdict", empty
                ? "N/A - no tokens to test"
                : failed > 0
                        ? "FAIL - " + failed + " of " + tests.size() + " tests failed"
                        : "PASS - all " + tests.size() + " tests passed"
                                + (other > 0 ? " (" + other + " inconclusive)" : ""));
        return out;
    }

    /** One test's row: canonical name, parsed verdict and up to two measured lines. */
    private static void addTest(List<Map<String, Object>> tests, String name, String report) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("test", name);
        String verdict = "unknown";
        Matcher m = VERDICT.matcher(report);
        if (m.find()) verdict = m.group(1);
        t.put("verdict", verdict);
        t.put("detail", detail(report));
        tests.add(t);
    }

    /**
     * The measured numbers of a report, without the boilerplate: the first two
     * non-empty lines under "Anomalies" when the report has that section, else
     * the first two indented measurement lines that are not the result line.
     */
    static String detail(String report) {
        String[] lines = report.split("\n", -1);
        List<String> picked = new ArrayList<>();
        int anomalies = -1;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains("Anomalies")) { anomalies = i; break; }
        }
        for (int i = anomalies >= 0 ? anomalies + 1 : 0; i < lines.length && picked.size() < 2; i++) {
            String l = lines[i].trim();
            if (l.isEmpty() || l.toLowerCase(Locale.ROOT).startsWith("result")
                    || l.toLowerCase(Locale.ROOT).startsWith("fips result")) continue;
            picked.add(l);
        }
        StringBuilder sb = new StringBuilder();
        for (String l : picked) {
            if (sb.length() > 0) sb.append(" | ");
            sb.append(l, 0, Math.min(l.length(), 160));
        }
        return sb.toString();
    }
}
