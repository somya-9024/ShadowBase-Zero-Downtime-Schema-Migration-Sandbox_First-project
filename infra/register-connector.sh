#!/usr/bin/env bash
# 1. pre-creates one Kafka topic per production table (prod.public.<table>) so the ShadowBase
#    consumer is already subscribed BEFORE the first change event arrives (it reads "latest")
# 2. registers the Debezium PostgreSQL connector (prod DB -> Kafka)
set -euo pipefail
cd "$(dirname "$0")"

echo "Waiting for Kafka Connect on :8083 ..."
until curl -sf http://localhost:8083/connectors >/dev/null; do sleep 2; done

echo "Creating Kafka topics for the production tables ..."
TABLES=$(docker exec shadowbase-prod-db psql -U postgres -d prod -Atc \
  "select tablename from pg_tables where schemaname = 'public'" 2>/dev/null || echo "customers products orders order_items")
for t in $TABLES; do
  docker exec shadowbase-kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 \
    --create --if-not-exists --topic "prod.public.$t" --partitions 1 --replication-factor 1 >/dev/null
  echo "  prod.public.$t"
done

curl -sf -X DELETE http://localhost:8083/connectors/prod-connector >/dev/null 2>&1 || true
curl -sS -X POST -H "Content-Type: application/json" \
     --data @debezium-connector.json http://localhost:8083/connectors
echo
echo "Connector status:"
sleep 3
curl -s http://localhost:8083/connectors/prod-connector/status
echo
