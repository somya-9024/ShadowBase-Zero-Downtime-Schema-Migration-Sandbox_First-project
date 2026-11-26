package com.shadowbase.migration;

import com.shadowbase.config.AppProperties;
import com.shadowbase.migration.SqlScriptSplitter.Chunk;
import com.shadowbase.replay.ColumnUsageTracker;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.alter.Alter;
import net.sf.jsqlparser.statement.alter.AlterExpression;
import net.sf.jsqlparser.statement.alter.AlterOperation;
import net.sf.jsqlparser.statement.drop.Drop;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Static analysis of a migration script. Statements are parsed into an AST with JSqlParser
 * (DROP COLUMN / DROP TABLE) and cross-checked against the columns production traffic is
 * currently writing, so "you are dropping a heavily used column" is flagged before apply.
 * Pattern checks cover constructs the parser models loosely (RENAME, NOT NULL, TYPE changes).
 */
@Component
public class MigrationAnalyzer {

    public record Warning(String severity, String code, String message, String table, String column,
                          long usage, int line) {}

    public record AnalysisResult(List<Warning> warnings, int statementCount, boolean blocking) {}

    private static final int CI = Pattern.CASE_INSENSITIVE | Pattern.DOTALL;
    private static final String IDENT = "\"?([A-Za-z_][\\w$]*)\"?";
    private static final String ALTER_TABLE = "ALTER\\s+TABLE\\s+(?:ONLY\\s+)?(?:IF\\s+EXISTS\\s+)?(?:\"?\\w+\"?\\.)?" + IDENT;

    private static final Pattern ALTER_TABLE_P = Pattern.compile(ALTER_TABLE, CI);
    private static final Pattern DROP_COLUMN_P = Pattern.compile("DROP\\s+(?:COLUMN\\s+)?(?:IF\\s+EXISTS\\s+)?" + IDENT, CI);
    private static final Pattern DROP_TABLE_P = Pattern.compile("DROP\\s+TABLE\\s+(?:IF\\s+EXISTS\\s+)?(?:\"?\\w+\"?\\.)?" + IDENT, CI);
    private static final Pattern RENAME_COLUMN_P = Pattern.compile(ALTER_TABLE + "\\s+RENAME\\s+(?:COLUMN\\s+)?" + IDENT + "\\s+TO\\s+" + IDENT, CI);
    private static final Pattern ADD_COLUMN_P = Pattern.compile(ALTER_TABLE + "\\s+ADD\\s+(?:COLUMN\\s+)?(?:IF\\s+NOT\\s+EXISTS\\s+)?" + IDENT + "\\s+(.*)", CI);
    private static final Pattern ALTER_TYPE_P = Pattern.compile(ALTER_TABLE + "\\s+ALTER\\s+(?:COLUMN\\s+)?" + IDENT + "\\s+(?:SET\\s+DATA\\s+)?TYPE\\s", CI);
    private static final Pattern SET_NOT_NULL_P = Pattern.compile(ALTER_TABLE + "\\s+ALTER\\s+(?:COLUMN\\s+)?" + IDENT + "\\s+SET\\s+NOT\\s+NULL", CI);

    private final ColumnUsageTracker usage;
    private final long heavy;

    public MigrationAnalyzer(ColumnUsageTracker usage, AppProperties props) {
        this.usage = usage;
        this.heavy = props.analysis().heavyUsageThreshold();
    }

    public AnalysisResult analyze(String script) {
        // LinkedHashMap de-duplicates what JSqlParser and the pattern checks both find
        Map<String, Warning> found = new LinkedHashMap<>();
        List<Chunk> chunks = SqlScriptSplitter.split(script == null ? "" : script);

        for (Chunk chunk : chunks) {
            try {
                Statement st = CCJSqlParserUtil.parse(chunk.text());
                visitAst(st, chunk, found);
            } catch (JSQLParserException | RuntimeException ex) { // RuntimeException: parser token-manager errors
                add(found, new Warning("INFO", "PARSE_ERROR",
                        "Line " + chunk.line() + ": could not fully parse statement (" + firstLine(ex) + "); using pattern checks only.",
                        null, null, 0, chunk.line()));
            }
            patternChecks(chunk, found);
        }
        List<Warning> list = new ArrayList<>(found.values());
        boolean blocking = list.stream().anyMatch(w -> w.severity().equals("HIGH"));
        return new AnalysisResult(list, chunks.size(), blocking);
    }

    // ---- AST ---------------------------------------------------------------------

    private void visitAst(Statement st, Chunk chunk, Map<String, Warning> found) {
        if (st instanceof Alter alter && alter.getTable() != null) {
            String table = unquote(alter.getTable().getName());
            if (alter.getAlterExpressions() != null) {
                for (AlterExpression ae : alter.getAlterExpressions()) {
                    if (ae.getOperation() == AlterOperation.DROP && ae.getColumnName() != null) {
                        dropColumn(table, unquote(ae.getColumnName()), chunk.line(), found);
                    }
                }
            }
        } else if (st instanceof Drop drop && "TABLE".equalsIgnoreCase(drop.getType()) && drop.getName() != null) {
            dropTable(unquote(drop.getName().getName()), chunk.line(), found);
        }
    }

    // ---- patterns ----------------------------------------------------------------

    private void patternChecks(Chunk chunk, Map<String, Warning> found) {
        String text = chunk.text();
        int line = chunk.line();

        Matcher at = ALTER_TABLE_P.matcher(text);
        if (at.find()) {
            String table = at.group(1);
            Matcher dc = DROP_COLUMN_P.matcher(text.substring(at.end()));
            while (dc.find()) {
                String name = dc.group(1);
                if (!isDropKeyword(name)) dropColumn(table, name, line, found);
            }
        }
        Matcher dt = DROP_TABLE_P.matcher(text);
        if (dt.find()) dropTable(dt.group(1), line, found);

        Matcher rn = RENAME_COLUMN_P.matcher(text);
        if (rn.find()) {
            String table = rn.group(1), col = rn.group(2);
            long u = usage.count(table, col);
            add(found, new Warning(u > 0 ? "HIGH" : "LOW", "RENAME_COLUMN",
                    "RENAME COLUMN " + table + "." + col + " -> " + rn.group(3)
                            + ": every writer using the old name will fail" + usageNote(u),
                    table, col, u, line));
        }

        Matcher ad = ADD_COLUMN_P.matcher(text);
        if (ad.find() && !isConstraintKeyword(ad.group(2))) {
            String rest = ad.group(3);
            boolean notNull = Pattern.compile("\\bNOT\\s+NULL\\b", CI).matcher(rest).find();
            boolean hasDefault = Pattern.compile("\\bDEFAULT\\b", CI).matcher(rest).find()
                    || Pattern.compile("\\b(SERIAL|BIGSERIAL|GENERATED)\\b", CI).matcher(rest).find();
            if (notNull && !hasDefault) {
                add(found, new Warning("MEDIUM", "ADD_NOT_NULL_NO_DEFAULT",
                        "ADD COLUMN " + ad.group(1) + "." + ad.group(2)
                                + " NOT NULL without DEFAULT: inserts from production (which do not know this column) will fail",
                        ad.group(1), ad.group(2), 0, line));
            }
        }

        Matcher ty = ALTER_TYPE_P.matcher(text);
        if (ty.find()) {
            long u = usage.count(ty.group(1), ty.group(2));
            add(found, new Warning(u > 0 ? "MEDIUM" : "LOW", "ALTER_TYPE",
                    "Changing the type of " + ty.group(1) + "." + ty.group(2)
                            + " may reject values that production still writes" + usageNote(u),
                    ty.group(1), ty.group(2), u, line));
        }

        Matcher sn = SET_NOT_NULL_P.matcher(text);
        if (sn.find()) {
            long u = usage.count(sn.group(1), sn.group(2));
            add(found, new Warning(u > 0 ? "MEDIUM" : "LOW", "SET_NOT_NULL",
                    "SET NOT NULL on " + sn.group(1) + "." + sn.group(2)
                            + " will reject production rows that contain NULL" + usageNote(u),
                    sn.group(1), sn.group(2), u, line));
        }
    }

    // ---- warning factories -----------------------------------------------------------

    private void dropColumn(String table, String column, int line, Map<String, Warning> found) {
        long u = usage.count(table, column);
        String severity = u >= heavy ? "HIGH" : (u > 0 ? "MEDIUM" : "LOW");
        String msg = "DROP COLUMN " + table + "." + column + ": "
                + (u >= heavy ? "column is HEAVILY used by live production traffic (" + u + " writes seen)"
                : u > 0 ? "column is still written by production traffic (" + u + " writes seen)"
                : "no production writes to this column observed so far");
        add(found, new Warning(severity, "DROP_COLUMN", msg, table, column, u, line));
    }

    private void dropTable(String table, int line, Map<String, Warning> found) {
        long u = usage.tableCount(table);
        add(found, new Warning(u > 0 ? "HIGH" : "LOW", "DROP_TABLE",
                "DROP TABLE " + table + ": " + (u > 0 ? "table is receiving live traffic (" + u + " column writes seen)"
                        : "no production writes to this table observed so far"),
                table, null, u, line));
    }

    private static void add(Map<String, Warning> found, Warning w) {
        found.putIfAbsent(w.code() + "|" + w.table() + "|" + w.column() + "|" + w.line(), w);
    }

    private static String usageNote(long u) {
        return u > 0 ? " (" + u + " production writes seen)" : "";
    }

    private static boolean isDropKeyword(String s) {
        return switch (s.toUpperCase()) {
            case "CONSTRAINT", "DEFAULT", "NOT", "NULL", "IDENTITY", "EXPRESSION", "COLUMN", "IF" -> true;
            default -> false;
        };
    }

    private static boolean isConstraintKeyword(String s) {
        return switch (s.toUpperCase()) {
            case "CONSTRAINT", "PRIMARY", "UNIQUE", "FOREIGN", "CHECK", "EXCLUDE" -> true;
            default -> false;
        };
    }

    private static String unquote(String s) {
        return s == null ? null : s.replace("\"", "").replace("`", "");
    }

    private static String firstLine(Exception e) {
        String m = String.valueOf(e.getMessage());
        int nl = m.indexOf('\n');
        return (nl > 0 ? m.substring(0, nl) : m).trim();
    }
}
