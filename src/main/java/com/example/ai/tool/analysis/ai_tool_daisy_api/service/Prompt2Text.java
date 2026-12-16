package com.example.ai.tool.analysis.ai_tool_daisy_api.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Jan's text rules for Prompt 2 (p2 v0.47), so the model gets exactly the text his scripts send: how a file is
 * read (Python text mode), how the one Prompt 2 system message is cut into its parts ({@code p2_client.sm_part})
 * and how a document section is taken by its key ({@code doc_key} in p2_a4a–p2_a4d).
 */
public final class Prompt2Text {

    /** The line that starts a part of the Prompt 2 system message: {@code <!-- DAISY_P2_PART <name> -->}. */
    static final String PART_MARK = "<!-- DAISY_P2_PART ";

    private Prompt2Text() {
    }

    /** A file as Python reads it in text mode: {@code \r\n} and a lone {@code \r} become {@code \n}. */
    static String read(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    /**
     * One part of the system message: the lines after its marker line up to the next marker line (or the end),
     * unchanged. Stops, as Jan's code does, when the part is missing, appears more than once or is empty.
     *
     * @throws IllegalArgumentException naming the part
     */
    static String part(String systemMessage, String part) {
        List<String> lines = linesWithEnds(systemMessage);
        String start = PART_MARK + part + " -->";
        List<Integer> hits = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (pyStrip(lines.get(i)).equals(start)) {
                hits.add(i);
            }
        }
        if (hits.size() != 1) {
            throw new IllegalArgumentException("part " + part + (hits.isEmpty() ? " is missing" : " appears more than once"));
        }
        StringBuilder text = new StringBuilder();
        for (String line : lines.subList(hits.get(0) + 1, lines.size())) {
            if (line.startsWith(PART_MARK)) {
                break;
            }
            text.append(line);
        }
        if (pyStrip(text.toString()).isEmpty()) {
            throw new IllegalArgumentException("part " + part + " is empty");
        }
        return text.toString();
    }

    /** The part names of the marker lines, in order (a marker line is one that starts with the marker). */
    static List<String> partNames(String systemMessage) {
        List<String> names = new ArrayList<>();
        for (String line : linesWithEnds(systemMessage)) {
            String marker = pyStrip(line);
            if (marker.startsWith(PART_MARK) && marker.endsWith(" -->")) {
                names.add(marker.substring(PART_MARK.length(), marker.length() - " -->".length()));
            }
        }
        return names;
    }

    /**
     * The text of a document section: from the end of its {@code KEY: <key> |…} line to the next {@code KEY:} line
     * (or the end), stripped; null when the key is not in the document.
     */
    public static String docKey(String document, String key) {
        Matcher match = Pattern.compile("^KEY: " + Pattern.quote(key) + " \\|.*?$(.*?)(?=^KEY: |\\z)",
                Pattern.MULTILINE | Pattern.DOTALL | Pattern.UNIX_LINES).matcher(document);
        return match.find() ? pyStrip(match.group(1)) : null;
    }

    /**
     * The {@code doc_key} of p2_a4b and p2_a4c: the first {@code KEY: <key>} anywhere (followed by whitespace or
     * {@code |}), its text from the next line up to the next line that starts with {@code KEY: } (or the end),
     * stripped; null when the key is not in the document (Jan's code stops there).
     */
    static String docKeyAnywhere(String document, String key) {
        Matcher match = Pattern.compile("KEY: " + Pattern.quote(key) + "(?=[\\s|])[^\\n]*\\n(.*?)(?=\\nKEY: |\\z)",
                Pattern.DOTALL | Pattern.UNICODE_CHARACTER_CLASS).matcher(document);
        return match.find() ? pyStrip(match.group(1)) : null;
    }

    /** {@code len(text.split())}: the number of words between runs of whitespace. */
    static int pyWordCount(String text) {
        return pySplit(text).size();
    }

    /** Python's {@code str.split()}: the words between runs of whitespace, Unicode spaces included. */
    static List<String> pySplit(String text) {
        List<String> words = new ArrayList<>();
        int start = -1;
        for (int i = 0; i <= text.length(); i++) {
            boolean space = i == text.length() || isPySpace(text.charAt(i));
            if (space && start >= 0) {
                words.add(text.substring(start, i));
                start = -1;
            } else if (!space && start < 0) {
                start = i;
            }
        }
        return words;
    }

    /**
     * The doc 07 table row of a questionnaire ({@code doc07_row} in p2_a4a): the first line with at least three
     * cells of which one is exactly the identifier (cells without spaces and asterisks at their ends), as its
     * non-empty cells joined by {@code " | "}; null when no row names it.
     */
    public static String doc07Row(String doc07, String identifier) {
        for (String line : doc07.split("\n", -1)) {
            String row = strip(pyStrip(line), "|");
            List<String> cells = new ArrayList<>();
            for (String cell : row.split("\\|", -1)) {
                cells.add(strip(cell, " *"));
            }
            if (cells.size() >= 3 && cells.contains(identifier)) {
                return String.join(" | ", cells.stream().filter(cell -> !cell.isEmpty()).toList());
            }
        }
        return null;
    }

    /** Python's {@code str.strip(chars)}: removes these characters at both ends. */
    static String strip(String text, String chars) {
        int start = 0;
        int end = text.length();
        while (start < end && chars.indexOf(text.charAt(start)) >= 0) {
            start++;
        }
        while (end > start && chars.indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return text.substring(start, end);
    }

    /** Python's {@code str.lstrip(chars)}: removes these characters at the start. */
    static String lstrip(String text, String chars) {
        int start = 0;
        while (start < text.length() && chars.indexOf(text.charAt(start)) >= 0) {
            start++;
        }
        return text.substring(start);
    }

    /** Python's {@code str.rstrip(chars)}: removes these characters at the end. */
    static String rstrip(String text, String chars) {
        int end = text.length();
        while (end > 0 && chars.indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return text.substring(0, end);
    }

    /** Python's {@code (text.split() or [""])[0]}: the first word, "" when there is none. */
    static String pyFirstWord(String text) {
        String s = pyStrip(text);
        int end = 0;
        while (end < s.length() && !isPySpace(s.charAt(end))) {
            end++;
        }
        return s.substring(0, end);
    }

    /** Python's {@code str.strip()}: removes whitespace, Unicode spaces included, at both ends. */
    static String pyStrip(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isPySpace(text.charAt(start))) {
            start++;
        }
        while (end > start && isPySpace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    /** Python's {@code str.rstrip()}: removes whitespace, Unicode spaces included, at the end. */
    static String pyRstrip(String text) {
        int end = text.length();
        while (end > 0 && isPySpace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    private static boolean isPySpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\u001c' || c == '\u001d'
                || c == '\u001e' || c == '\u001f' || c == '\u0085';
    }

    /** The lines of a text with their line ends, as Python's {@code splitlines(keepends=True)} on {@code \n}. */
    private static List<String> linesWithEnds(String text) {
        List<String> lines = new ArrayList<>();
        int from = 0;
        while (from < text.length()) {
            int end = text.indexOf('\n', from);
            int next = end < 0 ? text.length() : end + 1;
            lines.add(text.substring(from, next));
            from = next;
        }
        return lines;
    }
}
