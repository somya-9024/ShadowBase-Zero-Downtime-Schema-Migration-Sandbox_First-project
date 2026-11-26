-- Demo "production" schema: a tiny e-commerce database.
CREATE TABLE customers (
    id         SERIAL PRIMARY KEY,
    email      VARCHAR(120) NOT NULL UNIQUE,
    full_name  VARCHAR(100) NOT NULL,
    phone      VARCHAR(30),
    created_at TIMESTAMP NOT NULL DEFAULT now()
);

CREATE TABLE products (
    id    SERIAL PRIMARY KEY,
    sku   VARCHAR(40) NOT NULL UNIQUE,
    name  VARCHAR(120) NOT NULL,
    price NUMERIC(10,2) NOT NULL,
    stock INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE orders (
    id          SERIAL PRIMARY KEY,
    customer_id INTEGER NOT NULL REFERENCES customers(id),
    status      VARCHAR(20) NOT NULL DEFAULT 'NEW',
    total       NUMERIC(10,2) NOT NULL,
    created_at  TIMESTAMP NOT NULL DEFAULT now()
);

CREATE TABLE order_items (
    id         SERIAL PRIMARY KEY,
    order_id   INTEGER NOT NULL REFERENCES orders(id),
    product_id INTEGER NOT NULL REFERENCES products(id),
    qty        INTEGER NOT NULL,
    unit_price NUMERIC(10,2) NOT NULL
);

-- Debezium emits the full "before" image for UPDATE/DELETE
ALTER TABLE customers   REPLICA IDENTITY FULL;
ALTER TABLE products    REPLICA IDENTITY FULL;
ALTER TABLE orders      REPLICA IDENTITY FULL;
ALTER TABLE order_items REPLICA IDENTITY FULL;

INSERT INTO customers (email, full_name, phone) VALUES
    ('asha@example.com',   'Asha Rao',     '+91-9000000001'),
    ('vikram@example.com', 'Vikram Singh', '+91-9000000002'),
    ('meera@example.com',  'Meera Nair',   '+91-9000000003'),
    ('rohit@example.com',  'Rohit Das',    '+91-9000000004'),
    ('sana@example.com',   'Sana Khan',    '+91-9000000005');

INSERT INTO products (sku, name, price, stock) VALUES
    ('SKU-1', 'Mechanical Keyboard', 4999.00, 120),
    ('SKU-2', 'Wireless Mouse',      1299.00, 300),
    ('SKU-3', 'USB-C Hub',           2199.00, 80),
    ('SKU-4', '27" Monitor',        15999.00, 40),
    ('SKU-5', 'Laptop Stand',        1799.00, 150);

INSERT INTO orders (customer_id, status, total) VALUES
    (1, 'PAID',    6298.00),
    (2, 'NEW',     1299.00),
    (3, 'SHIPPED', 15999.00);

INSERT INTO order_items (order_id, product_id, qty, unit_price) VALUES
    (1, 1, 1, 4999.00),
    (1, 2, 1, 1299.00),
    (2, 2, 1, 1299.00),
    (3, 4, 1, 15999.00);
