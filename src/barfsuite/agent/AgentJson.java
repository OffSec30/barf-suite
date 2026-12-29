package barfsuite.agent;

import barfsuite.spider.Cdp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal, dependency-free JSON utilities shared by the whole agent layer.
 * building is StringBuilder-only. No third-party libraries, matching the
 * project's zero-dependency build.
 */
public final class AgentJson {
    private AgentJson() {}

    // ---- building ---------------------------------------------------------------

    public static String escape(String s) { return Cdp.jsonEscape(s); }

    /** {"thought": "...", "action": {...}} style object. Values: String/Number/Boolean/Map/List/null. */
    public static String obj(Object... kv) {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < kv.length; i += 2) {
            if (i > 0) sb.append(',');
            sb.append('"').append(escape(String.valueOf(kv[i]))).append("\":");
            sb.append(value(kv[i + 1]));
        }
        return sb.append('}').toString();
    }

    public static String value(Object v) {
        if (v == null) return "null";
        if (v instanceof String s) return '"' + escape(s) + '"';
        if (v instanceof Number || v instanceof Boolean) return String.valueOf(v);
        if (v instanceof Map<?, ?> m) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append('"').append(escape(String.valueOf(e.getKey()))).append("\":").append(value(e.getValue()));
            }
            return sb.append('}').toString();
        }
        if (v instanceof Iterable<?> it) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object o : it) {
                if (!first) sb.append(',');
                first = false;
                sb.append(value(o));
            }
            return sb.append(']').toString();
        }
        return '"' + escape(String.valueOf(v)) + '"';
    }

    /** Map to JSON object string (insertion order preserved). */
    public static String of(Map<String, Object> m) { return value(m); }

    // ---- parsing -----------------------------------------------------------------

    /** Parse a JSON object into JSON-safe Java types; null when the text is not an object. */
    public static Map<String, Object> parseObject(String text) {
        Cdp.JsonValue v = parse(text);
        if (v == null || !v.isObject()) return null;
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : v.keys()) out.put(k, unwrap(v.get(k)));
        return out;
    }

    public static List<Object> parseArray(String text) {
        Cdp.JsonValue v = parse(text);
        if (v == null || !v.isArray()) return null;
        List<Object> out = new ArrayList<>();
        for (Cdp.JsonValue e : v.asArray()) out.add(unwrap(e));
        return out;
    }

    public static Cdp.JsonValue parse(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            return Cdp.JsonValue.parse(text.trim());
        } catch (RuntimeException | StackOverflowError e) {
            // Unparsable text is null by contract; the error is defence in
            // depth, in case a depth the parser does not bound still escapes.
            return null;
        }
    }

    /** Convert any JsonValue tree into JSON-safe Java types (Map/List/String/Number/Boolean/null). */
    public static Object unwrap(Cdp.JsonValue v) {
        if (v == null) return null;
        switch (v.kind()) {
            case OBJECT: {
                Map<String, Object> out = new LinkedHashMap<>();
                for (String k : v.keys()) out.put(k, unwrap(v.get(k)));
                return out;
            }
            case ARRAY: {
                List<Object> out = new ArrayList<>();
                for (Cdp.JsonValue e : v.asArray()) out.add(unwrap(e));
                return out;
            }
            case STRING: return v.asString();
            case BOOLEAN: return v.asBoolean();
            case NUMBER: {
                String raw = v.raw();
                return raw != null && raw.indexOf('.') >= 0 ? v.asDouble() : v.asLong();
            }
            default: return null;
        }
    }
}
