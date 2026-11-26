package com.shadowbase.migration;

import com.shadowbase.config.AppProperties;
import com.shadowbase.migration.MigrationAnalyzer.AnalysisResult;
import com.shadowbase.migration.MigrationAnalyzer.Warning;
import com.shadowbase.replay.ColumnUsageTracker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MigrationAnalyzerTest {

    private ColumnUsageTracker usage;
    private MigrationAnalyzer analyzer;

    @BeforeEach
    void setUp() {
        usage = new ColumnUsageTracker();
        AppProperties props = new AppProperties(
                new AppProperties.Prod("", "", ""), new AppProperties.Kafka(false, ".*"),
                new AppProperties.Shadow("postgres:16-alpine", 3, 100),
                new AppProperties.Traffic(false, "prod", 400), new AppProperties.Analysis(10));
        analyzer = new MigrationAnalyzer(usage, props);
    }

    private void traffic(String table, String column, int times) {
        for (int i = 0; i < times; i++) usage.record(table, List.of(column));
    }

    private static Warning only(AnalysisResult r, String code) {
        return r.warnings().stream().filter(w -> w.code().equals(code)).findFirst().orElseThrow();
    }

    @Test
    void droppingHeavilyUsedColumnIsHighSeverityAndBlocking() {
        traffic("customers", "phone", 25);
        AnalysisResult r = analyzer.analyze("ALTER TABLE customers DROP COLUMN phone;");
        Warning w = only(r, "DROP_COLUMN");
        assertThat(w.severity()).isEqualTo("HIGH");
        assertThat(w.table()).isEqualTo("customers");
        assertThat(w.column()).isEqualTo("phone");
        assertThat(w.usage()).isEqualTo(25);
        assertThat(w.line()).isEqualTo(1);
        assertThat(r.blocking()).isTrue();
    }

    @Test
    void occasionallyUsedColumnIsMedium_unusedIsLow() {
        traffic("customers", "phone", 3);
        assertThat(only(analyzer.analyze("ALTER TABLE customers DROP COLUMN phone"), "DROP_COLUMN").severity()).isEqualTo("MEDIUM");
        assertThat(only(analyzer.analyze("ALTER TABLE customers DROP COLUMN legacy_flag"), "DROP_COLUMN").severity()).isEqualTo("LOW");
    }

    @Test
    void multipleDropsInOneAlterAreAllReported() {
        traffic("orders", "status", 50);
        AnalysisResult r = analyzer.analyze("ALTER TABLE orders DROP COLUMN status, DROP COLUMN note;");
        assertThat(r.warnings()).filteredOn(w -> w.code().equals("DROP_COLUMN"))
                .extracting(Warning::column).containsExactlyInAnyOrder("status", "note");
    }

    @Test
    void dropTableWithTrafficIsHigh() {
        traffic("order_items", "qty", 2);
        Warning w = only(analyzer.analyze("DROP TABLE order_items;"), "DROP_TABLE");
        assertThat(w.severity()).isEqualTo("HIGH");
        assertThat(w.table()).isEqualTo("order_items");
    }

    @Test
    void renameColumnBreaksWriters() {
        traffic("customers", "full_name", 4);
        Warning w = only(analyzer.analyze("ALTER TABLE customers RENAME COLUMN full_name TO name;"), "RENAME_COLUMN");
        assertThat(w.severity()).isEqualTo("HIGH");
    }

    @Test
    void addNotNullColumnWithoutDefaultIsFlagged_withDefaultIsNot() {
        assertThat(analyzer.analyze("ALTER TABLE customers ADD COLUMN tier VARCHAR(10) NOT NULL;").warnings())
                .extracting(Warning::code).contains("ADD_NOT_NULL_NO_DEFAULT");
        assertThat(analyzer.analyze("ALTER TABLE customers ADD COLUMN tier VARCHAR(10) NOT NULL DEFAULT 'basic';").warnings())
                .extracting(Warning::code).doesNotContain("ADD_NOT_NULL_NO_DEFAULT");
    }

    @Test
    void addingConstraintWithNotNullCheckIsNotMistakenForAColumn() {
        AnalysisResult r = analyzer.analyze("ALTER TABLE customers ADD CONSTRAINT chk CHECK (email IS NOT NULL);");
        assertThat(r.warnings()).extracting(Warning::code).doesNotContain("ADD_NOT_NULL_NO_DEFAULT");
    }

    @Test
    void safeScriptHasNoWarnings() {
        AnalysisResult r = analyzer.analyze("ALTER TABLE customers ADD COLUMN nickname VARCHAR(50);\nCREATE INDEX idx_c ON customers(email);");
        assertThat(r.warnings()).filteredOn(w -> !w.severity().equals("INFO")).isEmpty();
        assertThat(r.statementCount()).isEqualTo(2);
        assertThat(r.blocking()).isFalse();
    }

    @Test
    void reportsLineNumbersOfLaterStatementsAndIgnoresComments() {
        traffic("customers", "phone", 30);
        String script = "-- cleanup\nALTER TABLE customers ADD COLUMN x INT;\n\n/* drop it */\nALTER TABLE customers DROP COLUMN phone;";
        assertThat(only(analyzer.analyze(script), "DROP_COLUMN").line()).isEqualTo(5);
    }

    @Test
    void emptyScriptIsHarmless() {
        assertThat(analyzer.analyze("").warnings()).isEmpty();
        assertThat(analyzer.analyze(null).statementCount()).isZero();
    }
}
