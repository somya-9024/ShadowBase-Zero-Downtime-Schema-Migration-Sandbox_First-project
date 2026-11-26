package com.shadowbase.cdc;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ValueCoercerTest {

    @Test
    void microsecondTimestampBecomesLocalDateTime() {
        // 2024-01-02T03:04:05.123456Z
        long micros = 1_704_164_645_123_456L;
        assertThat(ValueCoercer.coerce(micros, "timestamp"))
                .isEqualTo(LocalDateTime.of(2024, 1, 2, 3, 4, 5, 123_456_000));
    }

    @Test
    void millisecondTimestampIsDetected() {
        long millis = 1_704_164_645_000L;
        assertThat(ValueCoercer.coerce(millis, "timestamp")).isEqualTo(LocalDateTime.of(2024, 1, 2, 3, 4, 5));
    }

    @Test
    void dateAndTime() {
        assertThat(ValueCoercer.coerce(19_724, "date")).isEqualTo(LocalDate.of(2024, 1, 2));
        assertThat(ValueCoercer.coerce(3_600_000_000L, "time")).isEqualTo(LocalTime.of(1, 0));
    }

    @Test
    void ordinaryValuesPassThrough() {
        assertThat(ValueCoercer.coerce(42, "int4")).isEqualTo(42);
        assertThat(ValueCoercer.coerce("abc", "varchar")).isEqualTo("abc");
        assertThat(ValueCoercer.coerce(null, "timestamp")).isNull();
        assertThat(ValueCoercer.coerce(12.5, null)).isEqualTo(12.5);
    }

    @Test
    void mapsBecomeJsonAndListsBecomeArrayLiterals() {
        assertThat(ValueCoercer.coerce(Map.of("a", 1), "jsonb")).isEqualTo("{\"a\":1}");
        assertThat(ValueCoercer.coerce(List.of(1, 2, 3), "_int4")).isEqualTo("{1,2,3}");
    }
}
