# ShadowBase - Zero-Downtime Schema Migration Sandbox

Test a risky schema change against a **live copy of production traffic** before it ever touches production.

```
 "production"                                                    ShadowBase backend (Spring Boot, Java 17)
 ┌────────────┐  WAL   ┌──────────┐  JSON   ┌───────┐  consume  ┌──────────────────────────────────────────┐
 │ PostgreSQL │ ─────▶ │ Debezium │ ──────▶ │ Kafka │ ────────▶ │ KafkaCdcListener                         │
 │ (app writes)│       └──────────┘         └───────┘           │   └▶ DebeziumEventParser                  │
 └────────────┘                                                 │       └▶ SqlStatementBuilder (JDBC SQL)  │
        │ clone schema + data (JDBC metadata)                   │           └▶ ReplayService ── JDBC ──┐   │
        ▼                                                       └───────────────────────────────────────│──┘
 ┌──────────────────────────────┐   Testcontainers API                                                  ▼
 │ Shadow PostgreSQL containers │ ◀──────────────────────────────────────────── identical statements replayed
 │ (one per environment)        │ ◀── migration script applied in ONE transaction (MigrationService)
 └──────────────────────────────┘
        │ SQL exceptions (SQLSTATE), metrics, schema, usage  ──SSE──▶  React + Monaco developer UI
```

A DBA writes a migration in the browser IDE, applies it to the shadow database and immediately sees
whether the *real* production write traffic still works against the new schema. SQL exceptions
(e.g. `42703 column "phone" does not exist`) stream into a live terminal; the migration script is only
exported once it survives.

## What is in the box

| Module (from the project plan) | Where |
|---|---|
| **Dynamic environments** - Testcontainers API spins up / seeds / destroys Dockerised PostgreSQL over REST | `env/ShadowEnvironmentService`, `env/SchemaCloner`, `api/EnvironmentController` |
| **Change Data Capture** - Debezium → Kafka, Java consumer | `docker-compose.yml`, `infra/`, `cdc/KafkaCdcListener`, `cdc/DebeziumEventParser` |
| **Stream replayer** - same statements executed on the shadow DB via JDBC | `cdc/SqlStatementBuilder`, `cdc/ValueCoercer`, `replay/ReplayService` |
| **Developer UI** - React + Monaco editor, live metrics, error terminal | `frontend/` |
| **AST analysis (bonus)** - JSqlParser warns when a script drops a column production still writes | `migration/MigrationAnalyzer`, `replay/ColumnUsageTracker` |
| Layout toggles, save/export migration script (week 4) | `LayoutToggles.jsx`, `utils/exportScript.js` |

Highlights

* **Real clone**: tables, columns, PK, unique indexes, foreign keys, sequences and up to `seed-rows-per-table` rows are copied from prod through plain JDBC `DatabaseMetaData`.
* **Transactional migrations**: PostgreSQL has transactional DDL, so *Validate (dry run)* executes the script and rolls back; a failing script never leaves the shadow half-migrated.
* **Idempotent replay**: inserts use `ON CONFLICT (pk) DO NOTHING` (the clone already contains rows that also appear in the stream); Debezium temporal values (epoch micros/days) are converted back using the *shadow* column types.
* **Multiple shadows at once** (`max-environments`), each with its own metrics, error log, pause/resume and reset-from-prod.
* **Two traffic modes** for the demo: `prod` (real writes to the prod DB → Debezium → Kafka) and `synthetic` (fabricated Debezium events, no Kafka needed).

## Prerequisites

* Java 17+ and Maven 3.9+
* Node 18+ (npm)
* Docker (Testcontainers needs the Docker socket - the backend runs on your host, not in a container)

## Run it

**Quick mode - no Kafka/Debezium** (only Docker is needed for the shadow databases)

```bash
# terminal 1 - backend (set SHADOWBASE_KAFKA_ENABLED=false to silence Kafka connection warnings)
cd backend
SHADOWBASE_KAFKA_ENABLED=false mvn spring-boot:run

# terminal 2 - UI
cd frontend
npm install
npm run dev            # http://localhost:5173
```

The "production" database is only needed to be cloned from, so start it first even in quick mode:

```bash
docker compose up -d prod-db
```

**Full mode - real CDC pipeline**

```bash
docker compose up -d                 # prod-db (port 5433), Kafka (9092), Debezium Connect (8083)
./infra/register-connector.sh        # creates topics prod.public.<table> + registers the connector
cd backend && mvn spring-boot:run
cd frontend && npm install && npm run dev
```

In the UI pick traffic mode **prod DB → Debezium → Kafka** to generate real writes on the production database.

## Demo (2 minutes)

1. Click **+ Spin up shadow DB** and wait for `READY` (4 tables cloned from prod).
2. Click **▶ Start** in *Demo traffic*. Replayed queries and error rate start counting.
3. The editor already contains `ALTER TABLE customers DROP COLUMN phone;`. The **AST Analysis** panel marks it *High risk* once traffic shows that `customers.phone` is written constantly. The line gets a red squiggle in Monaco.
4. **Validate (dry run)** - the script is syntactically fine and is rolled back.
5. **Apply to shadow** - now the console fills with `ERROR customers INSERT [42703] column "phone" of relation "customers" does not exist`; error rate climbs.
6. Fix the migration (e.g. keep the column, or add a compatible replacement), **Reset from prod**, apply again - errors stay at 0 - then **Export .sql** (Flyway style `V<timestamp>__shadowbase_migration.sql`).

## REST API (all under `/api`)

| Method & path | Purpose |
|---|---|
| `POST /environments` `{name}` | spin up a shadow DB (async, status via SSE or `GET`) |
| `GET /environments`, `GET /environments/{id}` | list / inspect |
| `POST /environments/{id}/reset` | drop the shadow schema and re-clone from prod |
| `PUT /environments/{id}/replay` `{enabled}` | pause / resume traffic replay |
| `DELETE /environments/{id}` | stop the container and forget the environment |
| `GET /environments/{id}/schema` | tables / columns of the shadow DB |
| `GET/DELETE /environments/{id}/errors`, `GET .../metrics`, `GET .../migrations` | error log, counters, migration history |
| `POST /environments/{id}/migrations` `{script, dryRun}` | validate or apply a migration in one transaction |
| `POST /analyze` `{script}` | JSqlParser analysis without touching any DB |
| `GET /usage`, `GET /status` | hottest production columns, consumer counters |
| `GET /stream` | Server-Sent Events: `environment`, `metrics`, `error`, `replay`, `usage`, `migration` |
| `POST /dev/events` | feed a raw Debezium JSON event straight into the replayer |
| `/dev/traffic`, `/dev/traffic/start?mode=`, `/dev/traffic/stop`, `/dev/traffic/burst?count=` | demo traffic generator |

## Tests

```bash
cd backend
mvn test        # unit tests - no Docker needed
mvn verify      # + ShadowBaseFlowIT: two real PostgreSQL containers, clone → replay → breaking migration → SQLSTATE 42703

cd frontend
npm test        # vitest + Testing Library (console, metrics, analysis panel, layout toggles, export)
```

| Test | Covers |
|---|---|
| `DebeziumEventParserTest` | c/u/d/r events, Connect `payload` envelope, tombstones, garbage |
| `SqlStatementBuilderTest` | INSERT/UPDATE/DELETE generation, `ON CONFLICT`, PK-less tables, identifier quoting |
| `ValueCoercerTest` | micros/millis timestamps, dates, times, JSON/array values |
| `SqlScriptSplitterTest` | `;` inside strings, comments, `$$` bodies, line numbers |
| `MigrationAnalyzerTest` | DROP COLUMN/TABLE severity vs. live usage, RENAME, NOT NULL without DEFAULT, line numbers |
| `ShadowBaseFlowIT` (Docker) | cloning, idempotent replay, transactional rollback, dry-run, breaking migration end-to-end |

## Configuration (`backend/src/main/resources/application.yml`)

| Key | Default | Meaning |
|---|---|---|
| `shadowbase.prod.url/username/password` | `localhost:5433/prod`, `postgres` | production DB to clone from |
| `shadowbase.kafka.enabled` | `true` | start the Kafka listener |
| `shadowbase.kafka.topic-pattern` | `prod\.public\..*` | Debezium topics |
| `shadowbase.shadow.image` | `postgres:16-alpine` | image used for shadow containers (keep the same major version as prod) |
| `shadowbase.shadow.max-environments` | `3` | concurrent shadow containers |
| `shadowbase.shadow.seed-rows-per-table` | `1000` | rows copied per table |
| `shadowbase.analysis.heavy-usage-threshold` | `10` | writes seen before a column counts as "heavily used" |

## Design notes and limits

* The consumer reads `latest` offsets: only traffic that happens *after* the sandbox is running is replayed. `infra/register-connector.sh` pre-creates the topics so no first event is missed.
* Events of different tables travel in different Kafka topics, so strict cross-table ordering is not guaranteed; at demo rates this is not noticeable, at high rates a foreign-key error can be a false positive.
* Cloning covers tables, PK, unique indexes, FKs, serial sequences; views, triggers, functions, check constraints and partitioning are not cloned (warnings are logged).
* PostgreSQL only. `bytea` columns are not converted back from Debezium's base64.

## Troubleshooting

* **`client version 1.32 is too old` from Testcontainers (Docker 29+)** - use a recent Testcontainers (`testcontainers.version` in `backend/pom.xml`, currently 1.21.4) or put `api.version=1.44` in `~/.docker-java.properties`.
* **Kafka "Connection could not be established" warnings** - Kafka is not running; either start it (full mode) or run with `SHADOWBASE_KAFKA_ENABLED=false`.
* **Shadow container never becomes READY** - check `docker ps`, the prod DB must be reachable on `localhost:5433` from the backend.
* **Debezium shows no events** - re-run `./infra/register-connector.sh`; check `curl localhost:8083/connectors/prod-connector/status`.

## Layout

```
backend/    Spring Boot 3 + Testcontainers + JDBC + JSqlParser + Kafka client
frontend/   React 18 + Vite + Monaco editor
infra/      Debezium connector JSON, register script, prod schema + seed data
docker-compose.yml   prod-db, Kafka (KRaft), Debezium Connect
```
