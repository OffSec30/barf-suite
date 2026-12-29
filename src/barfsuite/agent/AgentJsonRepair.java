package barfsuite.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Robust extraction of the model's protocol JSON, wrapped or cut off:
 *
 * - {@link #extractJsonObject}: progressive }-slicing + repair of JSON cut off
 *   by max_tokens.
 * - {@link #extractJsonStringField}: incremental decode of a protocol string
 *   field ("thought"/"final") while the answer is still streaming, so the
 *   operator reads the reasoning before the JSON parses.
 */
public final class AgentJsonRepair {
    private AgentJsonRepair() {}

    private static final Pattern FENCE = Pattern.compile("(?s)```(?:json)?\\s*(.*?)```");
    private static final Pattern TRAILING_COMMA = Pattern.compile(",\\s*$");

    /**
     * Closes a partially streamed JSON (response cut by max_tokens):
     * re-synchronizes strings/escapes, closes open quotes and containers and
     * returns the candidate for parsing. Only reached when the direct parse
     * failed - a valid JSON returns intact. Turns a truncation in the middle of
     * "thought" or "action" into a USABLE answer instead of a fatal mission stall.
     */
    public static String completePartialJson(String raw) {
        List<Character> stack = new ArrayList<>(); // '{' | '['
        boolean inString = false;
        boolean escaped = false;
        for (int c : raw.codePoints().toArray()) {
            if (escaped) {
                escaped = false;
                continue;
            }
            if (inString) {
                if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') inString = true;
            else if (c == '{' || c == '[') stack.add((char) c);
            else if (c == '}' || c == ']') {
                if (!stack.isEmpty()) stack.remove(stack.size() - 1); // extra closer on broken JSON: ignore
            }
        }
        if (!inString && stack.isEmpty()) return raw;
        String out = raw;
        if (inString) {
            // Pending escape (raw ends with a backslash inside the string): the
            // orphan backslash would turn the closing quote into an ESCAPED \"
            // and the string would continue without a terminator - the parse
            // would fail again. Drop the backslash first.
            if (escaped) out = out.substring(0, out.length() - 1);
            out = out + '"';
        }
        out = TRAILING_COMMA.matcher(out).replaceAll("");
        StringBuilder sb = new StringBuilder(out);
        for (int i = stack.size() - 1; i >= 0; i--) sb.append(stack.get(i) == '{' ? '}' : ']');
        return sb.toString();
    }

    /** Robust extraction of the action JSON from the model's response. */
    public static Map<String, Object> extractJsonObject(String text) {
        String trimmed = text == null ? "" : text.trim();
        // Remove ```json ... ``` code fences when present.
        String candidate = trimmed;
        Matcher fence = FENCE.matcher(trimmed);
        if (fence.find()) candidate = fence.group(1);
        Map<String, Object> parsed = AgentJson.parseObject(candidate);
        if (parsed != null) return parsed;
        // Models that open the protocol without its leading brace ('thought":
        // ...' emitted with the '{' lost) can never parse as-is: restore the
        // wrapper - plain and with the truncation repair - before the slower
        // paths.
        if (!candidate.startsWith("{") && (candidate.contains("\"thought\"") || candidate.contains("\"action\""))) {
            Map<String, Object> p = AgentJson.parseObject("{" + candidate);
            if (p == null) p = AgentJson.parseObject(completePartialJson("{" + candidate));
            if (p != null) return p;
        }
        // Progressive slicing: prose before/after the JSON (with a `}` in the
        // middle) broke the old first..last slice - try every closing `}` from
        // the 1st `{` until a parse closes. The full slice (first..last) is the
        // last candidate, so this is a superset of the old behavior.
        int first = candidate.indexOf('{');
        if (first >= 0) {
            for (int i = candidate.indexOf('}', first); i > first; i = candidate.indexOf('}', i + 1)) {
                Map<String, Object> p = AgentJson.parseObject(candidate.substring(first, i + 1));
                if (p != null) return p;
            }
        }
        // Last resort: response cut by max_tokens (long prose blew the ceiling) -
        // close the partial JSON and try parsing again.
        String repaired = completePartialJson(candidate);
        if (!repaired.equals(candidate)) {
            Map<String, Object> p = AgentJson.parseObject(repaired);
            if (p != null) return p;
        }
        return null;
    }

    /**
     * DECODED value of a string field of the protocol JSON, read INCREMENTALLY
     * from a response that is still streaming ("thought" and "final" appear
     * live before the parse closes). Returns '' while the field has not
     * started; with the string open, returns the already-decoded prefix
     * (escapes \" \\ \/ \n \r \t \b \f and the u+XXXX unicode escape, resolved in what arrived).
     */
    public static String extractJsonStringField(String raw, String key) {
        String marker = "\"" + key + "\"";
        int keyIdx = raw.indexOf(marker);
        if (keyIdx < 0) return "";
        int i = keyIdx + marker.length();
        while (i < raw.length() && isSpace(raw.charAt(i))) i++;
        if (i >= raw.length() || raw.charAt(i) != ':') return "";
        i++;
        // Space between ':' and the opening quote is common in model output - tolerate.
        while (i < raw.length() && isSpace(raw.charAt(i))) i++;
        if (i >= raw.length() || raw.charAt(i) != '"') return "";
        i++;
        StringBuilder out = new StringBuilder();
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (c == '"') return out.toString(); // closed - complete value
            if (c == '\\') {
                if (i + 1 >= raw.length()) return out.toString();
                char esc = raw.charAt(i + 1);
                i += 2;
                if (esc == 'n') out.append('\n');
                else if (esc == 'r') out.append('\r');
                else if (esc == 't') out.append('\t');
                else if (esc == 'b' || esc == 'f') { /* dropped, as in the original */ }
                else if (esc == 'u') {
                    if (i + 4 > raw.length()) return out.toString(); // incomplete u+XXXX escape - wait for more stream
                    String hex = raw.substring(i, i + 4);
                    try {
                        int code = Integer.parseInt(hex, 16);
                        out.append((char) code);
                    } catch (NumberFormatException ignored) {
                        // invalid hex: skip, as parseInt NaN did
                    }
                    i += 4;
                } else out.append(esc); // \" \\ \/ etc.
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString(); // string still open - partial prefix
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }
}
