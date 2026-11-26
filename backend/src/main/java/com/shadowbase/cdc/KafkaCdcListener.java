package com.shadowbase.cdc;

import com.shadowbase.replay.ReplayService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Consumes Debezium topics (prod.public.*) and hands every change to the replayer. */
@Component
@ConditionalOnProperty(prefix = "shadowbase.kafka", name = "enabled", havingValue = "true", matchIfMissing = true)
public class KafkaCdcListener {

    private static final Logger log = LoggerFactory.getLogger(KafkaCdcListener.class);

    private final DebeziumEventParser parser;
    private final ReplayService replay;

    public KafkaCdcListener(DebeziumEventParser parser, ReplayService replay) {
        this.parser = parser;
        this.replay = replay;
    }

    @KafkaListener(topicPattern = "${shadowbase.kafka.topic-pattern}",
            groupId = "${spring.kafka.consumer.group-id:shadowbase}")
    public void onMessage(ConsumerRecord<String, String> record) {
        try {
            parser.parse(record.value()).ifPresent(replay::onEvent);
        } catch (RuntimeException e) {
            log.warn("Skipping unreadable message from {}@{}: {}", record.topic(), record.offset(), e.getMessage());
        }
    }
}
