package com.shadowbase.migration;

import java.util.ArrayList;
import java.util.List;

/** Splits a SQL script into statements on ';' while respecting quotes and comments. */
public final class SqlScriptSplitter {

    private SqlScriptSplitter() {}

    /** One statement and the (1-based) line on which its first real token starts. */
    public record Chunk(String text, int line) {}

    /** Splits on ';' while respecting quotes and comments; remembers the first line of each statement. */
    public static List<Chunk> split(String s) {
        List<Chunk> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int line = 1, startLine = -1, i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '-' && i + 1 < n && s.charAt(i + 1) == '-') {            // -- line comment
                while (i < n && s.charAt(i) != '\n') cur.append(s.charAt(i++));
                continue;
            }
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {            // /* block comment */
                int end = s.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                for (; i < end; i++) {
                    char d = s.charAt(i);
                    cur.append(d);
                    if (d == '\n') line++;
                }
                continue;
            }
            if (c == '\'' || c == '"') {                                       // quoted literal / identifier
                if (startLine < 0) startLine = line;
                cur.append(c);
                i++;
                while (i < n) {
                    char d = s.charAt(i++);
                    cur.append(d);
                    if (d == '\n') line++;
                    if (d == c) {
                        if (i < n && s.charAt(i) == c) cur.append(s.charAt(i++)); // escaped quote
                        else break;
                    }
                }
                continue;
            }
            if (c == '$') {                                                    // $$ dollar-quoted body $$ / $tag$ ... $tag$
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) j++;
                if (j < n && s.charAt(j) == '$' && (j == i + 1 || !Character.isDigit(s.charAt(i + 1)))) {
                    String tag = s.substring(i, j + 1);
                    int close = s.indexOf(tag, j + 1);
                    int end = close < 0 ? n : close + tag.length();
                    if (startLine < 0) startLine = line;
                    for (; i < end; i++) {
                        char d = s.charAt(i);
                        cur.append(d);
                        if (d == '\n') line++;
                    }
                    continue;
                }
            }
            if (c == ';') {
                flush(out, cur, startLine);
                cur.setLength(0);
                startLine = -1;
                i++;
                continue;
            }
            if (c == '\n') line++;
            if (!Character.isWhitespace(c) && startLine < 0) startLine = line;
            cur.append(c);
            i++;
        }
        flush(out, cur, startLine);
        return out;
    }

    private static void flush(List<Chunk> out, StringBuilder cur, int startLine) {
        String t = cur.toString().trim();
        if (!t.isEmpty() && startLine > 0) out.add(new Chunk(t, startLine));
    }
}
