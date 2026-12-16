package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Python's text forms of values, so the prompts, answers and check messages of Prompt 2 are byte for byte the ones
 * Jan's scripts write: {@code json.dumps(…, ensure_ascii=False)} (with and without {@code indent=1}),
 * {@code str()} and {@code repr()} of values read from JSON, and {@code str.splitlines()}.
 */
final class Prompt2Py {

    private Prompt2Py() {
    }

    /** {@code json.dumps(value, ensure_ascii=False)}: separators ", " and ": ", keys in their order. */
    static String dumps(JsonNode value) {
        StringBuilder out = new StringBuilder();
        dump(value, out, -1, 0);
        return out.toString();
    }

    /** {@code json.dumps(value, ensure_ascii=False, indent=1)}. */
    static String dumpsIndent1(JsonNode value) {
        StringBuilder out = new StringBuilder();
        dump(value, out, 1, 0);
        return out.toString();
    }

    private static void dump(JsonNode value, StringBuilder out, int indent, int level) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            out.append("null");
        } else if (value.isTextual()) {
            string(value.textValue(), out);
        } else if (value.isBoolean()) {
            out.append(value.booleanValue() ? "true" : "false");
        } else if (value.isNumber()) {
            out.append(number(value));
        } else if (value.isArray()) {
            if (value.isEmpty()) {
                out.append("[]");
                return;
            }
            out.append('[');
            Iterator<JsonNode> items = value.elements();
            boolean first = true;
            while (items.hasNext()) {
                separator(out, first, indent, level + 1);
                first = false;
                dump(items.next(), out, indent, level + 1);
            }
            close(out, indent, level, ']');
        } else {
            if (value.isEmpty()) {
                out.append("{}");
                return;
            }
            out.append('{');
            boolean first = true;
            for (Map.Entry<String, JsonNode> field : value.properties()) {
                separator(out, first, indent, level + 1);
                first = false;
                string(field.getKey(), out);
                out.append(": ");
                dump(field.getValue(), out, indent, level + 1);
            }
            close(out, indent, level, '}');
        }
    }

    private static void separator(StringBuilder out, boolean first, int indent, int level) {
        if (indent < 0) {
            if (!first) {
                out.append(", ");
            }
            return;
        }
        if (!first) {
            out.append(',');
        }
        out.append('\n').append(" ".repeat(indent * level));
    }

    private static void close(StringBuilder out, int indent, int level, char bracket) {
        if (indent >= 0) {
            out.append('\n').append(" ".repeat(indent * level));
        }
        out.append(bracket);
    }

    /** A JSON string as Python writes it with ensure_ascii=False: only quote, backslash and control characters escaped. */
    private static void string(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    /** An int as its digits; a float as Python's repr (5.5, 1e-05, 1e+16, 3.0). */
    private static String number(JsonNode value) {
        if (value.isIntegralNumber()) {
            return value.bigIntegerValue().toString();
        }
        return floatRepr(value.doubleValue());
    }

    /** Python truthiness of a JSON value. */
    static boolean truthy(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            return false;
        }
        if (value.isTextual()) {
            return !value.textValue().isEmpty();
        }
        if (value.isBoolean()) {
            return value.booleanValue();
        }
        if (value.isNumber()) {
            return value.doubleValue() != 0;
        }
        return !value.isEmpty();
    }

    /**
     * {@code difflib.SequenceMatcher(None, a, b).ratio()}: 2 × matched characters / total length, the matches found
     * as difflib finds them (longest block first, then left and right of it). No junk; difflib's automatic junk
     * heuristic only applies from 200 characters, so callers compare short words.
     */
    static double sequenceRatio(String a, String b) {
        int total = a.length() + b.length();
        if (total == 0) {
            return 1.0;
        }
        Map<Character, List<Integer>> b2j = new java.util.HashMap<>();
        for (int j = 0; j < b.length(); j++) {
            b2j.computeIfAbsent(b.charAt(j), c -> new ArrayList<>()).add(j);
        }
        int matched = 0;
        java.util.Deque<int[]> queue = new java.util.ArrayDeque<>();
        queue.push(new int[]{0, a.length(), 0, b.length()});
        while (!queue.isEmpty()) {
            int[] q = queue.pop();
            int[] best = longestMatch(a, b, b2j, q[0], q[1], q[2], q[3]);
            int i = best[0];
            int j = best[1];
            int k = best[2];
            if (k > 0) {
                matched += k;
                if (q[0] < i && q[2] < j) {
                    queue.push(new int[]{q[0], i, q[2], j});
                }
                if (i + k < q[1] && j + k < q[3]) {
                    queue.push(new int[]{i + k, q[1], j + k, q[3]});
                }
            }
        }
        return 2.0 * matched / total;
    }

    /** difflib's find_longest_match without junk: the longest block, earliest in a, then earliest in b. */
    private static int[] longestMatch(String a, String b, Map<Character, List<Integer>> b2j, int alo, int ahi, int blo, int bhi) {
        int besti = alo;
        int bestj = blo;
        int bestsize = 0;
        Map<Integer, Integer> j2len = new java.util.HashMap<>();
        for (int i = alo; i < ahi; i++) {
            Map<Integer, Integer> next = new java.util.HashMap<>();
            for (int j : b2j.getOrDefault(a.charAt(i), List.of())) {
                if (j < blo) {
                    continue;
                }
                if (j >= bhi) {
                    break;
                }
                int k = j2len.getOrDefault(j - 1, 0) + 1;
                next.put(j, k);
                if (k > bestsize) {
                    besti = i - k + 1;
                    bestj = j - k + 1;
                    bestsize = k;
                }
            }
            j2len = next;
        }
        while (besti > alo && bestj > blo && a.charAt(besti - 1) == b.charAt(bestj - 1)) {
            besti--;
            bestj--;
            bestsize++;
        }
        while (besti + bestsize < ahi && bestj + bestsize < bhi && a.charAt(besti + bestsize) == b.charAt(bestj + bestsize)) {
            bestsize++;
        }
        return new int[]{besti, bestj, bestsize};
    }

    /** Python's {@code round(x, digits)} of a float: its exact value rounded half to even. */
    static double round(double x, int digits) {
        return new BigDecimal(x).setScale(digits, RoundingMode.HALF_EVEN).doubleValue();
    }

    /** Python's {@code format(x, "g")}: 6 significant digits without trailing zeros, scientific below 1e-4 and from 1e6. */
    static String formatG(double x) {
        if (Double.isNaN(x)) {
            return "nan";
        }
        if (Double.isInfinite(x)) {
            return x > 0 ? "inf" : "-inf";
        }
        if (x == 0) {
            return (1 / x < 0) ? "-0" : "0";
        }
        BigDecimal rounded = new BigDecimal(x).round(new MathContext(6, RoundingMode.HALF_EVEN));
        int exponent = rounded.precision() - rounded.scale() - 1;
        if (exponent >= -4 && exponent < 6) {
            return rounded.stripTrailingZeros().toPlainString();
        }
        String digits = rounded.stripTrailingZeros().unscaledValue().abs().toString();
        String mantissa = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
        return (x < 0 ? "-" : "") + mantissa + "e" + (exponent < 0 ? "-" : "+") + String.format("%02d", Math.abs(exponent));
    }

    /** Python's {@code repr(float)}: the shortest digits, scientific below 1e-4 and from 1e16. */
    static String floatRepr(double x) {
        if (Double.isNaN(x)) {
            return "NaN";
        }
        if (Double.isInfinite(x)) {
            return x > 0 ? "Infinity" : "-Infinity";
        }
        if (x == 0) {
            return (1 / x < 0) ? "-0.0" : "0.0";
        }
        BigDecimal shortest = new BigDecimal(Double.toString(Math.abs(x))).stripTrailingZeros();
        String digits = shortest.unscaledValue().toString();
        int exponent = digits.length() - 1 - shortest.scale();  // x = d.ddd × 10^exponent
        String sign = x < 0 ? "-" : "";
        if (exponent < -4 || exponent >= 16) {
            String mantissa = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
            return sign + mantissa + "e" + (exponent < 0 ? "-" : "+") + String.format("%02d", Math.abs(exponent));
        }
        String plain = shortest.toPlainString();
        return sign + (plain.contains(".") ? plain : plain + ".0");
    }

    /** {@code str(d.get(key, default))}: the default when the key is missing, "None" for null. */
    static String get(JsonNode node, String key, String missing) {
        return node != null && node.has(key) ? str(node.get(key)) : missing;
    }

    /** {@code x in texts} for a value read with {@code json.loads}: only a string can be in a list of strings. */
    static boolean textIn(JsonNode value, Collection<String> texts) {
        return value != null && value.isTextual() && texts.contains(value.textValue());
    }

    /** Python's {@code str()} of a value read with {@code json.loads}. */
    static String str(JsonNode value) {
        if (value != null && value.isTextual()) {
            return value.textValue();
        }
        return repr(value);
    }

    /** Python's {@code repr()} of a value read with {@code json.loads}: 'text', 3, 5.5, True, None, [..], {..}. */
    static String repr(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            return "None";
        }
        if (value.isTextual()) {
            return repr(value.textValue());
        }
        if (value.isBoolean()) {
            return value.booleanValue() ? "True" : "False";
        }
        if (value.isNumber()) {
            return number(value);
        }
        List<String> parts = new ArrayList<>();
        if (value.isArray()) {
            value.forEach(item -> parts.add(repr(item)));
            return "[" + String.join(", ", parts) + "]";
        }
        value.properties().forEach(field -> parts.add(repr(field.getKey()) + ": " + repr(field.getValue())));
        return "{" + String.join(", ", parts) + "}";
    }

    /** Python's {@code repr()} of a string: single quotes unless it holds a single quote and no double quote. */
    static String repr(String text) {
        char quote = text.indexOf('\'') >= 0 && text.indexOf('"') < 0 ? '"' : '\'';
        StringBuilder out = new StringBuilder().append(quote);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == quote || c == '\\') {
                out.append('\\').append(c);
            } else if (c == '\n') {
                out.append("\\n");
            } else if (c == '\r') {
                out.append("\\r");
            } else if (c == '\t') {
                out.append("\\t");
            } else if (c < 0x20 || c == 0x7f) {
                out.append(String.format("\\x%02x", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.append(quote).toString();
    }

    /** Python's {@code repr()} of a list of strings: ['a', 'b']. */
    static String repr(Collection<String> texts) {
        return "[" + String.join(", ", texts.stream().map(text -> repr(text)).toList()) + "]";
    }

    /**
     * Jan's {@code tsv} / {@code _tsv}: the rows of a TSV text as {@code dict(zip(head, line.split("\t")))}, the header
     * from the first line, blank lines left out; none for a missing file.
     */
    static List<Map<String, String>> tsv(String text) {
        List<Map<String, String>> rows = new ArrayList<>();
        List<String> lines = text == null ? List.of() : splitLines(Prompt1Tsv.strip(text, "\n"));
        if (lines.isEmpty()) {
            return rows;
        }
        List<String> head = List.of(lines.get(0).split("\t", -1));
        lines.subList(1, lines.size()).stream().filter(line -> !Prompt2Text.pyStrip(line).isEmpty())
                .forEach(line -> rows.add(Prompt1Tsv.zip(head, line)));
        return rows;
    }

    /** Python's {@code str.splitlines()}: the lines without their ends, at every line boundary Python knows. */
    static List<String> splitLines(String text) {
        List<String> lines = new ArrayList<>();
        int start = 0;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                lines.add(text.substring(start, i));
                i += 2;
                start = i;
            } else if (c == '\n' || c == '\r' || c == '\u000b' || c == '\u000c' || c == '\u001c' || c == '\u001d'
                    || c == '\u001e' || c == '\u0085' || c == ' ' || c == ' ') {
                lines.add(text.substring(start, i));
                i++;
                start = i;
            } else {
                i++;
            }
        }
        if (start < text.length()) {
            lines.add(text.substring(start));
        }
        return lines;
    }
}
