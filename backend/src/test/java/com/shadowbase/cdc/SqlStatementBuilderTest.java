package com.shadowbase.cdc;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SqlStatementBuilderTest {

    private final SqlStatementBuilder builder = new SqlStatementBuilder();

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static ChangeEvent event(ChangeEvent.Op op, Map<String, Object> before, Map<String, Object> after) {
        return new ChangeEvent("public", "customers", op, before, after, 0);
    }

    @Test
    void insertUsesPlaceholdersAndOnConflictOnPrimaryKey() {
        SqlStatement s = builder.build(event(ChangeEvent.Op.CREATE, null, row("id", 1, "email", "a@b.c")), List.of("id"));
        assertThat(s.sql()).isEqualTo("INSERT INTO \"customers\" (\"id\", \"email\") VALUES (?, ?) ON CONFLICT (\"id\") DO NOTHING");
        assertThat(s.params()).containsExactly(1, "a@b.c");
        assertThat(s.paramColumns()).containsExactly("id", "email");
    }

    @Test
    void insertWithoutPrimaryKeyHasNoOnConflict() {
        SqlStatement s = builder.build(event(ChangeEvent.Op.CREATE, null, row("id", 1)), List.of());
        assertThat(s.sql()).doesNotContain("ON CONFLICT");
    }

    @Test
    void updateSetsAfterImageAndFiltersByPrimaryKeyFromBefore() {
        SqlStatement s = builder.build(
                event(ChangeEvent.Op.UPDATE, row("id", 1, "phone", "old"), row("id", 1, "phone", "new")), List.of("id"));
        assertThat(s.sql()).isEqualTo("UPDATE \"customers\" SET \"id\" = ?, \"phone\" = ? WHERE \"id\" = ?");
        assertThat(s.params()).containsExactly(1, "new", 1);
    }

    @Test
    void updateFallsBackToAfterImageWhenBeforeIsMissing() {
        SqlStatement s = builder.build(event(ChangeEvent.Op.UPDATE, null, row("id", 9, "phone", "x")), List.of("id"));
        assertThat(s.params()).containsExactly(9, "x", 9);
    }

    @Test
    void deleteUsesPrimaryKey() {
        SqlStatement s = builder.build(event(ChangeEvent.Op.DELETE, row("id", 4, "email", "z"), null), List.of("id"));
        assertThat(s.sql()).isEqualTo("DELETE FROM \"customers\" WHERE \"id\" = ?");
        assertThat(s.params()).containsExactly(4);
    }

    @Test
    void deleteWithoutPrimaryKeyMatchesAllColumnsNullSafe() {
        SqlStatement s = builder.build(event(ChangeEvent.Op.DELETE, row("a", 1, "b", null), null), List.of());
        assertThat(s.sql()).isEqualTo("DELETE FROM \"customers\" WHERE \"a\" IS NOT DISTINCT FROM ? AND \"b\" IS NOT DISTINCT FROM ?");
    }

    @Test
    void identifiersAreQuotedAgainstInjection() {
        assertThat(SqlStatementBuilder.q("we\"ird")).isEqualTo("\"we\"\"ird\"");
    }

    @Test
    void missingImagesAreRejected() {
        assertThatThrownBy(() -> builder.build(event(ChangeEvent.Op.CREATE, null, null), List.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> builder.build(event(ChangeEvent.Op.DELETE, null, null), List.of("id")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingKeyColumnIsReported() {
        assertThatThrownBy(() -> builder.build(event(ChangeEvent.Op.DELETE, row("email", "x"), null), List.of("id")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("id");
    }
}
