package com.shadowbase.migration;

import com.shadowbase.migration.SqlScriptSplitter.Chunk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SqlScriptSplitterTest {

    @Test
    void splitsOnSemicolonsOutsideQuotesAndComments() {
        List<Chunk> chunks = SqlScriptSplitter.split("INSERT INTO t VALUES ('a;b'); -- ; ignored\nSELECT 1;;");
        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).text()).contains("'a;b'");
        assertThat(chunks.get(1).line()).isEqualTo(2);
    }

    @Test
    void handlesEscapedQuotesAndBlockComments() {
        List<Chunk> chunks = SqlScriptSplitter.split("/* a; b */ SELECT 'it''s; fine';\nSELECT \"we;ird\"");
        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).text()).contains("it''s; fine");
        assertThat(chunks.get(1).line()).isEqualTo(2);
    }

    @Test
    void semicolonsInsideDollarQuotedBodiesDoNotSplit() {
        String fn = "CREATE FUNCTION f() RETURNS int AS $$ BEGIN PERFORM 1; RETURN 2; END $$ LANGUAGE plpgsql;\nSELECT $1;";
        List<Chunk> chunks = SqlScriptSplitter.split(fn);
        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).text()).contains("PERFORM 1; RETURN 2;");
        assertThat(chunks.get(1).text()).isEqualTo("SELECT $1");
        assertThat(chunks.get(1).line()).isEqualTo(2);
    }

    @Test
    void commentOnlyAndBlankInputProduceNoStatements() {
        assertThat(SqlScriptSplitter.split("-- nothing here\n/* nor here */\n  ;  ")).isEmpty();
        assertThat(SqlScriptSplitter.split("")).isEmpty();
    }
}
