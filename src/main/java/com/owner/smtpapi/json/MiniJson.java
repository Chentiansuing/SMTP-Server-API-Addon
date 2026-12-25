package com.owner.smtpapi.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.1 Beta 1 —— 零依赖严格 JSON 解析/序列化器。
 *
 * <p>替代 alpha 时代手写的 {@code indexOf('"')} 字段提取：正确处理转义引号、
 * 反斜杠、控制字符与 U+XXXX 转义，使含中文/换行/引号的邮件正文与主题
 * 能够跨重启无损恢复。仅支持队列/历史所需的有限子集，代码短小可审计。</p>
 *
 * @since 1.1-beta1
 */
public final class MiniJson {

    /** 将任意字符串转义为合法 JSON 字符串内容（不含外层引号）。 */
    public static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 包裹外层引号的 JSON 字符串。 */
    public static String quote(String s) { return "\"" + escape(s) + "\""; }

    /** 解析完整 JSON 文本；返回 Map / List / String / Long / Double / Boolean / null。 */
    public static Object parse(String text) throws IllegalArgumentException {
        if (text == null) return null;
        Parser p = new Parser(text);
        p.skipWs();
        Object v = p.value();
        p.skipWs();
        if (p.pos < p.len) throw p.fail("trailing characters");
        return v;
    }

    /** 从 Map 中取字符串字段，缺失或非字符串时返回 def。 */
    public static String str(Object obj, String key, String def) {
        if (!(obj instanceof Map<?, ?> m)) return def;
        Object v = m.get(key);
        return v instanceof String s ? s : def;
    }

    /** 从 Map 中取整数字段，缺失或非法时返回 def。 */
    public static int integer(Object obj, String key, int def) {
        if (!(obj instanceof Map<?, ?> m)) return def;
        Object v = m.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (Exception ignored) {}
        }
        return def;
    }

    /** 从 Map 中取长整数字段，缺失或非法时返回 def。 */
    public static long longInt(Object obj, String key, long def) {
        if (!(obj instanceof Map<?, ?> m)) return def;
        Object v = m.get(key);
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s) {
            try { return Long.parseLong(s.trim()); } catch (Exception ignored) {}
        }
        return def;
    }

    /** 从 Map 中取布尔字段，缺失或非布尔时返回 def。 */
    public static boolean boolOr(Object obj, String key, boolean def) {
        if (!(obj instanceof Map<?, ?> m)) return def;
        Object v = m.get(key);
        return v instanceof Boolean b ? b : def;
    }

    /** 从 Map 中取数组字段，缺失或类型不符时返回空列表。 */
    @SuppressWarnings("unchecked")
    public static List<Object> array(Object obj, String key) {
        if (obj instanceof Map<?, ?> m && m.get(key) instanceof List<?> l) {
            return (List<Object>) l;
        }
        return new ArrayList<>();
    }

    private static final class Parser {
        final String s;
        int pos = 0;
        final int len;

        Parser(String s) { this.s = s; this.len = s.length(); }

        IllegalArgumentException fail(String msg) {
            return new IllegalArgumentException("MiniJson at " + pos + ": " + msg);
        }

        void skipWs() {
            while (pos < len) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++;
                else break;
            }
        }

        Object value() {
            skipWs();
            if (pos >= len) throw fail("unexpected end");
            char c = s.charAt(pos);
            switch (c) {
                case '{': return object();
                case '[': return array();
                case '"': return string();
                case 't': return literal("true", Boolean.TRUE);
                case 'f': return literal("false", Boolean.FALSE);
                case 'n': return literal("null", null);
                default: return number();
            }
        }

        Object literal(String lit, Object val) {
            if (!s.startsWith(lit, pos)) throw fail("invalid literal");
            pos += lit.length();
            return val;
        }

        Map<String, Object> object() {
            pos++; // '{'
            Map<String, Object> m = new LinkedHashMap<>();
            skipWs();
            if (pos < len && s.charAt(pos) == '}') { pos++; return m; }
            while (true) {
                skipWs();
                if (pos >= len || s.charAt(pos) != '"') throw fail("expected string key");
                String k = string();
                skipWs();
                if (pos >= len || s.charAt(pos) != ':') throw fail("expected ':'");
                pos++;
                m.put(k, value());
                skipWs();
                if (pos >= len) throw fail("unterminated object");
                char c = s.charAt(pos++);
                if (c == '}') return m;
                if (c != ',') throw fail("expected ',' or '}'");
            }
        }

        List<Object> array() {
            pos++; // '['
            List<Object> l = new ArrayList<>();
            skipWs();
            if (pos < len && s.charAt(pos) == ']') { pos++; return l; }
            while (true) {
                l.add(value());
                skipWs();
                if (pos >= len) throw fail("unterminated array");
                char c = s.charAt(pos++);
                if (c == ']') return l;
                if (c != ',') throw fail("expected ',' or ']'");
            }
        }

        String string() {
            pos++; // '"'
            StringBuilder sb = new StringBuilder();
            while (pos < len) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c < 0x20) throw fail("unescaped control char");
                if (c != '\\') { sb.append(c); continue; }
                if (pos >= len) throw fail("unterminated escape");
                char e = s.charAt(pos++);
                switch (e) {
                    case '"':  sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/':  sb.append('/'); break;
                    case 'n':  sb.append('\n'); break;
                    case 'r':  sb.append('\r'); break;
                    case 't':  sb.append('\t'); break;
                    case 'b':  sb.append('\b'); break;
                    case 'f':  sb.append('\f'); break;
                    case 'u': {
                        if (pos + 4 > len) throw fail("short unicode escape");
                        String hex = s.substring(pos, pos + 4);
                        try { sb.append((char) Integer.parseInt(hex, 16)); }
                        catch (NumberFormatException ex) { throw fail("bad unicode escape"); }
                        pos += 4;
                        break;
                    }
                    default: throw fail("unknown escape \\" + e);
                }
            }
            throw fail("unterminated string");
        }

        Number number() {
            int start = pos;
            if (pos < len && (s.charAt(pos) == '-' || s.charAt(pos) == '+')) pos++;
            boolean decimal = false;
            while (pos < len) {
                char c = s.charAt(pos);
                if (c >= '0' && c <= '9') { pos++; continue; }
                if (c == '.' || c == 'e' || c == 'E') { decimal = true; pos++; continue; }
                if (c == '-' || c == '+') { pos++; continue; }
                break;
            }
            if (pos == start) throw fail("expected number");
            String raw = s.substring(start, pos);
            try { return decimal ? (Number) Double.valueOf(raw) : (Number) Long.valueOf(raw); }
            catch (Exception e) { throw fail("invalid number"); }
        }
    }

    private MiniJson() {}
}
