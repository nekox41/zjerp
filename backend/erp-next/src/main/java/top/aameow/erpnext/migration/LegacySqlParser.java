package top.aameow.erpnext.migration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses mysqldump / standard MySQL SQL exports as structured data without executing arbitrary SQL. */
public final class LegacySqlParser {
    private static final Pattern HEADER_DB = Pattern.compile("--\\s*Host:[^\\n]*Database:\\s*([^\\s\\n]+)");
    private static final Pattern HEADER_VER = Pattern.compile("--\\s*Server version\\s+([^\\s\\n]+)");
    private static final Pattern HEADER_COMPLETED = Pattern.compile("--\\s*Dump completed on\\s+([^\\n]+)");
    private static final Pattern CREATE_TABLE = Pattern.compile("CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?(?:`[^`]+`\\.)?`([^`]+)`\\s*\\(", Pattern.CASE_INSENSITIVE);
    private static final Pattern INSERT_HEAD = Pattern.compile("INSERT\\s+(?:IGNORE\\s+)?INTO\\s+(?:`[^`]+`\\.)?`([^`]+)`\\s*(?:\\(([^)]*)\\)\\s*)?VALUES\\s*", Pattern.CASE_INSENSITIVE);

    private LegacySqlParser() {}

    public record ParsedDump(
        String sha256,
        long byteSize,
        String sourceDatabase,
        String serverVersion,
        String dumpCompletedAt,
        Map<String, List<String>> tableColumns,
        Map<String, List<Map<String, String>>> tables
    ) {}

    public static ParsedDump parse(byte[] rawBytes) {
        if (rawBytes == null || rawBytes.length == 0) {
            throw new IllegalArgumentException("SQL 文件内容为空");
        }
        String sha256 = sha256Hex(rawBytes);
        String sql = new String(rawBytes, StandardCharsets.UTF_8);
        if (!sql.isEmpty() && sql.charAt(0) == '\uFEFF') {
            sql = sql.substring(1);
        }

        String sourceDb = extractGroup(HEADER_DB, sql, "");
        String serverVer = extractGroup(HEADER_VER, sql, "");
        String completedAt = extractGroup(HEADER_COMPLETED, sql, "");

        Map<String, List<String>> tableColumns = parseCreateTables(sql);
        Map<String, List<Map<String, String>>> tables = parseInserts(sql, tableColumns);

        if (tableColumns.isEmpty() && tables.isEmpty()) {
            throw new IllegalArgumentException("未在 SQL 文件中识别到有效的 MySQL CREATE TABLE 或 INSERT 语句");
        }
        return new ParsedDump(sha256, rawBytes.length, sourceDb, serverVer, completedAt, tableColumns, tables);
    }

    private static String extractGroup(Pattern p, String sql, String fallback) {
        int probeLimit = Math.min(sql.length(), 16384);
        Matcher head = p.matcher(sql.substring(0, probeLimit));
        if (head.find()) return head.group(1).trim();
        int tailStart = Math.max(0, sql.length() - 4096);
        Matcher tail = p.matcher(sql.substring(tailStart));
        if (tail.find()) return tail.group(1).trim();
        return fallback;
    }

    private static Map<String, List<String>> parseCreateTables(String sql) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        Matcher m = CREATE_TABLE.matcher(sql);
        while (m.find()) {
            String table = m.group(1);
            int openParen = m.end() - 1;
            int closeParen = findMatchingParen(sql, openParen);
            if (closeParen < 0) continue;
            String body = sql.substring(openParen + 1, closeParen);
            List<String> cols = new ArrayList<>();
            int depth = 0;
            boolean inSingle = false;
            boolean inBacktick = false;
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < body.length(); i++) {
                char c = body.charAt(i);
                if (inSingle) {
                    line.append(c);
                    if (c == '\\' && i + 1 < body.length()) {
                        line.append(body.charAt(++i));
                    } else if (c == '\'') {
                        if (i + 1 < body.length() && body.charAt(i + 1) == '\'') {
                            line.append('\'');
                            i++;
                        } else {
                            inSingle = false;
                        }
                    }
                    continue;
                }
                if (inBacktick) {
                    line.append(c);
                    if (c == '`') inBacktick = false;
                    continue;
                }
                if (c == '\'') { inSingle = true; line.append(c); continue; }
                if (c == '`') { inBacktick = true; line.append(c); continue; }
                if (c == '(') depth++;
                else if (c == ')' && depth > 0) depth--;
                if (c == ',' && depth == 0) {
                    addColumnIfDefinition(cols, line.toString());
                    line.setLength(0);
                } else {
                    line.append(c);
                }
            }
            addColumnIfDefinition(cols, line.toString());
            result.put(table, cols);
        }
        return result;
    }

    private static void addColumnIfDefinition(List<String> cols, String rawDef) {
        String s = rawDef.trim();
        if (s.startsWith("`")) {
            int end = s.indexOf('`', 1);
            if (end > 1) {
                cols.add(s.substring(1, end));
            }
        }
    }

    private static int findMatchingParen(String sql, int openIndex) {
        int depth = 0;
        boolean inSingle = false;
        boolean inBacktick = false;
        for (int i = openIndex; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (inSingle) {
                if (c == '\\' && i + 1 < sql.length()) i++;
                else if (c == '\'') {
                    if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') i++;
                    else inSingle = false;
                }
                continue;
            }
            if (inBacktick) {
                if (c == '`') inBacktick = false;
                continue;
            }
            if (c == '\'') inSingle = true;
            else if (c == '`') inBacktick = true;
            else if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static Map<String, List<Map<String, String>>> parseInserts(String sql, Map<String, List<String>> tableColumns) {
        Map<String, List<Map<String, String>>> result = new LinkedHashMap<>();
        for (String table : tableColumns.keySet()) {
            result.put(table, new ArrayList<>());
        }

        Matcher m = INSERT_HEAD.matcher(sql);
        int pos = 0;
        while (m.find(pos)) {
            String table = m.group(1);
            String explicitColsRaw = m.group(2);
            List<String> cols = parseExplicitColumns(explicitColsRaw);
            if (cols == null) {
                cols = tableColumns.getOrDefault(table, List.of());
            }
            int i = m.end();
            int n = sql.length();
            List<Map<String, String>> targetRows = result.computeIfAbsent(table, k -> new ArrayList<>());

            while (i < n) {
                while (i < n && isWhitespaceOrComma(sql.charAt(i))) i++;
                if (i >= n || sql.charAt(i) == ';') break;
                if (sql.charAt(i) != '(') {
                    // Unexpected token before semicolon; advance to next semicolon safely.
                    while (i < n && sql.charAt(i) != ';') i++;
                    break;
                }
                i++; // consume '('
                List<String> values = new ArrayList<>(Math.max(cols.size(), 8));
                while (i < n) {
                    while (i < n && Character.isWhitespace(sql.charAt(i))) i++;
                    if (i >= n) break;
                    if (sql.charAt(i) == '\'') {
                        i++; // consume opening quote
                        StringBuilder buf = new StringBuilder();
                        while (i < n) {
                            char ch = sql.charAt(i);
                            if (ch == '\\' && i + 1 < n) {
                                char esc = sql.charAt(i + 1);
                                buf.append(unescapeMysqlChar(esc));
                                i += 2;
                            } else if (ch == '\'') {
                                if (i + 1 < n && sql.charAt(i + 1) == '\'') {
                                    buf.append('\'');
                                    i += 2;
                                } else {
                                    i++;
                                    break;
                                }
                            } else {
                                buf.append(ch);
                                i++;
                            }
                        }
                        values.add(buf.toString());
                    } else {
                        int start = i;
                        while (i < n && sql.charAt(i) != ',' && sql.charAt(i) != ')') i++;
                        String tok = sql.substring(start, i).trim();
                        if ("NULL".equalsIgnoreCase(tok)) {
                            values.add(null);
                        } else {
                            values.add(tok);
                        }
                    }
                    while (i < n && Character.isWhitespace(sql.charAt(i))) i++;
                    if (i < n && sql.charAt(i) == ',') {
                        i++;
                    } else if (i < n && sql.charAt(i) == ')') {
                        i++;
                        break;
                    } else {
                        break;
                    }
                }
                if (!cols.isEmpty() && values.size() == cols.size()) {
                    Map<String, String> row = new LinkedHashMap<>(cols.size() * 2);
                    for (int c = 0; c < cols.size(); c++) {
                        row.put(cols.get(c), values.get(c));
                    }
                    targetRows.add(row);
                } else {
                    Map<String, String> row = new LinkedHashMap<>(values.size() * 2);
                    for (int c = 0; c < values.size(); c++) {
                        String cname = c < cols.size() ? cols.get(c) : "col_" + c;
                        row.put(cname, values.get(c));
                    }
                    targetRows.add(row);
                }
            }
            pos = Math.min(n, i + 1);
        }
        return result;
    }

    private static List<String> parseExplicitColumns(String raw) {
        if (raw == null || raw.isBlank()) return null;
        List<String> cols = new ArrayList<>();
        for (String part : raw.split(",")) {
            String p = part.trim();
            if (p.startsWith("`") && p.endsWith("`") && p.length() >= 2) {
                p = p.substring(1, p.length() - 1);
            }
            if (!p.isEmpty()) cols.add(p);
        }
        return cols.isEmpty() ? null : cols;
    }

    private static boolean isWhitespaceOrComma(char c) {
        return c == ',' || Character.isWhitespace(c);
    }

    private static char unescapeMysqlChar(char esc) {
        return switch (esc) {
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            case '0' -> '\0';
            case 'b' -> '\b';
            case 'Z' -> '\u001a';
            case '\\' -> '\\';
            case '\'' -> '\'';
            case '"' -> '"';
            default -> esc;
        };
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException("无法计算 SHA-256", e);
        }
    }
}
