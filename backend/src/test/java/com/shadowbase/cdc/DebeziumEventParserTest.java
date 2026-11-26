package com.shadowbase.cdc;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DebeziumEventParserTest {

    private final DebeziumEventParser parser = new DebeziumEventParser(new ObjectMapper());

    @Test
    void parsesCreateEvent() {
        String json = """
                {"before":null,"after":{"id":7,"email":"a@b.c","phone":"123"},
                 "source":{"schema":"public","table":"customers"},"op":"c","ts_ms":1700000000000}
                """;
        ChangeEvent e = parser.parse(json).orElseThrow();
        assertThat(e.op()).isEqualTo(ChangeEvent.Op.CREATE);
        assertThat(e.table()).isEqualTo("customers");
        assertThat(e.before()).isNull();
        assertThat(e.after()).containsEntry("id", 7).containsEntry("phone", "123");
        assertThat(e.after().keySet()).containsExactly("id", "email", "phone"); // order preserved
        assertThat(e.tsMs()).isEqualTo(1700000000000L);
    }

    @Test
    void parsesUpdateAndDelete() {
        String upd = """
                {"before":{"id":1,"stock":5},"after":{"id":1,"stock":4},
                 "source":{"schema":"public","table":"products"},"op":"u"}
                """;
        ChangeEvent u = parser.parse(upd).orElseThrow();
        assertThat(u.op()).isEqualTo(ChangeEvent.Op.UPDATE);
        assertThat(u.before()).containsEntry("stock", 5);
        assertThat(u.after()).containsEntry("stock", 4);

        String del = """
                {"before":{"id":1},"after":null,"source":{"table":"products"},"op":"d"}
                """;
        ChangeEvent d = parser.parse(del).orElseThrow();
        assertThat(d.op()).isEqualTo(ChangeEvent.Op.DELETE);
        assertThat(d.after()).isNull();
        assertThat(d.schema()).isEqualTo("public");
    }

    @Test
    void unwrapsKafkaConnectSchemaEnvelope() {
        String json = """
                {"schema":{"type":"struct"},"payload":{"before":null,"after":{"id":1},
                 "source":{"schema":"public","table":"orders"},"op":"r"}}
                """;
        ChangeEvent e = parser.parse(json).orElseThrow();
        assertThat(e.op()).isEqualTo(ChangeEvent.Op.READ);
        assertThat(e.table()).isEqualTo("orders");
    }

    @Test
    void ignoresTombstonesAndNonChangeMessages() {
        assertThat(parser.parse(null)).isEmpty();
        assertThat(parser.parse("")).isEmpty();
        assertThat(parser.parse("{\"hello\":\"world\"}")).isEmpty();
    }

    @Test
    void rejectsGarbage() {
        assertThatThrownBy(() -> parser.parse("{not json"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
