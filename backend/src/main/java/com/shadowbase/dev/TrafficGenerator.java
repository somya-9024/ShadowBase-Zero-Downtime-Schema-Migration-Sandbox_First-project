package com.shadowbase.dev;

import com.shadowbase.cdc.ChangeEvent;
import com.shadowbase.config.AppProperties;
import com.shadowbase.replay.ReplayService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Demo helper that imitates an application writing to production.
 *  - mode "prod":      real INSERT/UPDATEs on the production DB -> Debezium -> Kafka -> ShadowBase
 *  - mode "synthetic": fabricates Debezium-style events in-process (no Kafka/Debezium needed)
 */
@Component
public class TrafficGenerator {

    private static final Logger log = LoggerFactory.getLogger(TrafficGenerator.class);
    private static final String[] NAMES = {"Asha Rao", "Vikram Singh", "Meera Nair", "Rohit Das", "Sana Khan", "Dev Patel"};
    private static final String[] STATUSES = {"NEW", "PAID", "SHIPPED", "DELIVERED", "CANCELLED"};

    private final JdbcTemplate prodJdbc;
    private final ReplayService replay;
    private final AtomicLong seq = new AtomicLong();

    private volatile boolean running;
    private volatile String mode;

    public TrafficGenerator(AppProperties props, @Qualifier("prodJdbcTemplate") JdbcTemplate prodJdbc, ReplayService replay) {
        this.prodJdbc = prodJdbc;
        this.replay = replay;
        this.running = props.traffic().enabled();
        this.mode = props.traffic().mode();
    }

    public void start(String mode) {
        if (mode != null && !mode.isBlank()) this.mode = mode;
        this.running = true;
    }

    public void stop() {
        this.running = false;
    }

    public Map<String, Object> status() {
        return Map.of("running", running, "mode", mode);
    }

    @Scheduled(fixedDelayString = "${shadowbase.traffic.interval-ms:400}")
    public void tick() {
        if (!running) return;
        try {
            if ("synthetic".equalsIgnoreCase(mode)) syntheticEvent();
            else productionWrite();
        } catch (Exception e) {
            log.warn("Traffic generator error ({}): {}", mode, e.getMessage());
        }
    }

    /** Fire N synthetic events immediately (used by tests / the dev endpoint). */
    public void burst(int n) {
        for (int i = 0; i < n; i++) syntheticEvent();
    }

    // ---- real writes on production ------------------------------------------------------

    private void productionWrite() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        switch (r.nextInt(7)) {
            case 0, 1 -> prodJdbc.update("INSERT INTO customers (email, full_name, phone) VALUES (?, ?, ?)",
                    "user" + System.nanoTime() + "@example.com", NAMES[r.nextInt(NAMES.length)], phone(r));
            case 2 -> prodJdbc.update("UPDATE customers SET phone = ? WHERE id = (SELECT id FROM customers ORDER BY random() LIMIT 1)", phone(r));
            case 3 -> prodJdbc.update("INSERT INTO orders (customer_id, status, total) "
                    + "SELECT id, 'NEW', ? FROM customers ORDER BY random() LIMIT 1", r.nextInt(100, 5000));
            case 4 -> prodJdbc.update("UPDATE orders SET status = ? WHERE id = (SELECT id FROM orders ORDER BY random() LIMIT 1)",
                    STATUSES[r.nextInt(STATUSES.length)]);
            case 5 -> prodJdbc.update("UPDATE products SET stock = GREATEST(stock - 1, 0) WHERE id = (SELECT id FROM products ORDER BY random() LIMIT 1)");
            default -> prodJdbc.update("INSERT INTO order_items (order_id, product_id, qty, unit_price) "
                    + "SELECT o.id, p.id, ?, p.price FROM (SELECT id FROM orders ORDER BY random() LIMIT 1) o, "
                    + "(SELECT id, price FROM products ORDER BY random() LIMIT 1) p", r.nextInt(1, 5));
        }
    }

    // ---- fabricated Debezium events --------------------------------------------------------

    private void syntheticEvent() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        long n = seq.incrementAndGet();
        long nowMicros = System.currentTimeMillis() * 1000L;
        switch (r.nextInt(3)) {
            case 0 -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", 100_000 + n);
                row.put("email", "synthetic" + n + "@example.com");
                row.put("full_name", NAMES[r.nextInt(NAMES.length)]);
                row.put("phone", phone(r));
                row.put("created_at", nowMicros);
                replay.onEvent(new ChangeEvent("public", "customers", ChangeEvent.Op.CREATE, null, row, nowMicros / 1000));
            }
            case 1 -> {
                int id = r.nextInt(1, 6);
                Map<String, Object> before = product(id, 100);
                Map<String, Object> after = product(id, r.nextInt(0, 100));
                replay.onEvent(new ChangeEvent("public", "products", ChangeEvent.Op.UPDATE, before, after, nowMicros / 1000));
            }
            default -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", 200_000 + n);
                row.put("customer_id", r.nextInt(1, 6));
                row.put("status", STATUSES[r.nextInt(STATUSES.length)]);
                row.put("total", r.nextInt(100, 5000) + 0.5);
                row.put("created_at", nowMicros);
                replay.onEvent(new ChangeEvent("public", "orders", ChangeEvent.Op.CREATE, null, row, nowMicros / 1000));
            }
        }
    }

    private static Map<String, Object> product(int id, int stock) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("id", id);
        p.put("sku", "SKU-" + id);
        p.put("name", "Product " + id);
        p.put("price", 9.99 + id);
        p.put("stock", stock);
        return p;
    }

    private static String phone(ThreadLocalRandom r) {
        return "+91-9" + (100_000_000 + r.nextInt(899_999_999));
    }
}
