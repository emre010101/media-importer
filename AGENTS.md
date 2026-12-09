# AGENTS.md

Guidance for humans and coding agents working on **media-importer**.

## What this repository is

A single Spring Boot service that accepts a magnet link or an HTTP(S) `.torrent`
URL, drives Transmission over its JSON-RPC API, verifies the completed
download, and publishes a Jellyfin-compatible movie folder. Transmission is the
only downloader. Jellyfin is external and is never embedded in this project.

Primary goals, in order:

1. **Never corrupt the media library.** Imports are staged, checksummed, and
   published atomically.
2. **Keep state explicit and recoverable.** Every persisted status change goes
   through the state machine and is written to SQLite.
3. **Stay small and self-hosted.** One application process, one SQLite file,
   exactly two Compose services.

## Repository layout

```text
src/main/java/com/mediaimporter/
├── api/           REST controllers, request/response DTOs
├── common/        errors, pagination, path safety, redaction
├── config/        configuration properties, datasource, startup checks
├── download/      queued submission + transmission polling
├── imports/       verification, planning/import, cleanup
├── job/           domain model, state machine, repositories, recovery
├── media/         offline title/year parsing and Jellyfin naming
├── source/        magnet/URL validation, SSRF guard, torrent fetching
├── system/        status endpoint
└── transmission/  JSON-RPC client and wire models
src/main/resources/
├── application.yml
└── db/migration/V1__init.sql
src/test/java/com/mediaimporter/   JUnit 5, Mockito, WireMock, SQLite tests
cli/                               Bash + PowerShell clients
docs/                              architecture, deployment, E2E guide
```

Runtime flow: `JobController` → `JobService` → SQLite; scheduled
`DownloadCoordinator` submits and polls; `VerificationService` decides whether a
completed torrent is safe; scheduled `ImportCoordinator` plans and calls
`FileImporter`.

## Build and test

The build requires **Java 25** and the included Maven Wrapper. This development
host currently has Java 8 and no Maven, so use the Maven Docker image when
working here. Do not "fix" this by lowering `java.version`.

PowerShell (Windows host):

```powershell
# Full test suite
docker run --rm -v "${PWD}:/workspace" -w /workspace `
  maven:3.10.2-eclipse-temurin-25-noble mvn -B -ntp test

# Package (tests skipped only when you explicitly want a fast build)
docker run --rm -v "${PWD}:/workspace" -w /workspace `
  maven:3.10.2-eclipse-temurin-25-noble mvn -B -ntp -DskipTests package

# Reproduce the production image
docker build -t media-importer:local .
docker compose up -d --force-recreate
```

Bash equivalents replace `${PWD}` with `"$PWD"` and use `\` continuations.

Useful focused commands:

```powershell
# One test class
... mvn -B -ntp -Dtest=JobStateMachineTest test

# Static syntax check for the Bash CLI
bash -n cli/media-importer

# Compose validation without starting containers
docker compose config
```

The Maven Wrapper may iterate over `.mvn/wrapper/maven-wrapper.properties`; keep
that directory in the Docker build context (`.dockerignore` must not exclude
`mvnw`, `mvnw.cmd`, or `.mvn/`).

## Coding conventions

- Java 25, records for immutable data, constructor injection, no field
  injection, no Lombok.
- Keep dependencies narrow. The approved stack is Spring WebMVC, Validation,
  JDBC, SQLite, Scheduler, Actuator, springdoc, Flyway, JUnit/Mockito/WireMock.
  Do not add PostgreSQL, Redis, Kafka, a message broker, Lombok, or native-image.
- All user-visible errors go through `ApiException` and
  `GlobalExceptionHandler` so the JSON error shape stays stable.
- Never log raw sources, RPC passwords, or torrent URLs with query strings. Use
  `Redactor` for anything derived from user input.
- Persisted JSON field names are part of the API contract. Additive changes are
  preferred; renaming requires updating the CLI and docs.
- New SQL belongs in a new `V2__*.sql` migration. Never edit `V1__init.sql`
  after release.
- Keep transactions short. Scheduled coordinators call small service methods
  rather than holding a transaction across RPC or file I/O.

## State machine invariants

`JobStateMachine` is the single source of truth. Do not write a `status` column
directly; use `JobService.transition`, `markFailed`, `markNeedsReview`, or
`complete`.

```text
QUEUED ─┬─> SUBMITTING ──> DOWNLOADING ──> VERIFYING ──> READY_TO_IMPORT ──> IMPORTING ──> COMPLETED
        │       │              │              │                │                 │
        │       ├─> QUEUED     ├─> PAUSED     ├─> DOWNLOADING  ├─> NEEDS_REVIEW  ├─> NEEDS_REVIEW
        │       ├─> PAUSED     ├─> NEEDS_REVIEW                 └─> FAILED        └─> FAILED
        │       └─> FAILED     └─> FAILED
        ├─> PAUSED
        ├─> CANCELLED
        └─> FAILED
PAUSED ──> QUEUED | DOWNLOADING | CANCELLED | FAILED
NEEDS_REVIEW ──> QUEUED | READY_TO_IMPORT | CANCELLED | FAILED
FAILED ──> QUEUED | CANCELLED
COMPLETED and CANCELLED are terminal.
```

`READY_TO_IMPORT` deliberately has **no** `PAUSED` transition: pausing a verified
job would leave it unable to resume safely. Cancel it instead.

## Safety rules that must not regress

- Never import directly from the download directory. Copy into
  `movies/.media-importer-incoming/<jobId>`, verify size + SHA-256, then
  atomically rename the complete movie directory.
- Never overwrite an existing library directory or file. Raise
  `ImportConflictException` and move the job to `NEEDS_REVIEW`.
- Reject absolute paths, `..`, symlinked source files, symlinked library
  destinations, and source paths outside `COMPLETED_DOWNLOAD_DIR`.
- Do not delete the configured download roots. `DownloadedFileCleaner` only
  deletes known job files below those roots, and only when explicitly asked.
- Torrent URLs are fetched by the application with manual redirects, scheme
  checks, byte limits, and `NetworkGuard`. Keep
  `ALLOW_PRIVATE_TORRENT_HOSTS=false` in the default deployment.
- Do not publish Transmission RPC (`9091`). Only the API port is published, and
  only on `127.0.0.1`.
- Keep the importer container non-root, read-only, and with an exec-capable
  `/tmp` tmpfs: `sqlite-jdbc` extracts and `dlopen`s its native library there.
  A `noexec` `/tmp` fails at startup with "failed to map segment from shared
  object".

## Configuration

All settings are environment-driven; `.env.example` is the documented surface.
Compose consumes `.env` on the host. When testing, remember that PowerShell
`$env:` values do **not** persist into later `docker compose` invocations; edit
`.env` or pass `--env-file`.

Important non-obvious settings:

- `DATABASE_PATH` default `/data/db/media-importer.db` in Compose; WAL mode and
  a busy timeout are applied by `DataSourceConfig`.
- `IMPORT_AUTO_ENABLED=false` stops automatic claiming of `READY_TO_IMPORT`
  jobs. The explicit `POST /api/v1/jobs/{id}/import` endpoint is then required.
- `TRANSMISSION_CONFIGURE_SESSION=true` applies
  `TRANSMISSION_SESSION_DOWNLOAD_DIR` / `..._INCOMPLETE_DIR` at startup.
- `SCHEDULER_ENABLED=false` disables background coordinators for maintenance.
- `PUID`/`PGID` must own the host `data/` tree on Linux.

## Testing expectations

- Change behavior → add or adjust a test in the matching package.
- Keep `ApplicationContextTest` green; it starts the real context with an
  isolated temporary database and temp media root.
- WireMock tests must not depend on the public internet.
- Tests must not write to `./data` or the real library. Use JUnit temp
  directories.
- Do not claim tests or deployments passed without executing them. Record what
  was actually run, including platform limitations (for example ARM64 image
  execution on an AMD64-only host).

## Documentation expectations

Update the relevant document with behavior changes:

- `README.md` — user-facing overview, API table, configuration.
- `docs/architecture.md` — components, data model, state machine, recovery.
- `docs/deployment.md` — Windows/Raspberry Pi operations and troubleshooting.
- `docs/e2e.md` — test procedures and observed results.
- `AGENTS.md` — conventions and invariants (this file).

## Known limitations

- One movie per job; multi-video packs require an explicit file index.
- Title/year parsing is offline and heuristic. A missing year requires
  `resolve`; no year is invented.
- SQLite supports one importer instance per database file.
- The SSRF guard cannot fully eliminate DNS-rebinding races because the HTTP
  client re-resolves names; do not enable private hosts casually.
- The copy-and-verify import temporarily needs free space for a second copy of
  the movie on the library filesystem.
