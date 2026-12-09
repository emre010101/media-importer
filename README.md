# media-importer

Self-hosted movie importer for Jellyfin. Give it a magnet link or an HTTP(S)
`.torrent` URL; it submits the torrent to Transmission over JSON-RPC, watches
the download, verifies it, and publishes a clean movie folder into your
Jellyfin library. Everything runs as two Docker services: **media-importer** and
**Transmission**. Jellyfin stays external.

- Java 25 / Spring Boot 4.2, Maven Wrapper, SQLite (WAL), Flyway, Actuator,
  OpenAPI/Swagger.
- No PostgreSQL, Redis, Kafka, message broker, or native image.
- Works on Linux ARM64 (Raspberry Pi 5) and AMD64 (Windows Docker Desktop,
  Linux servers) with the same `compose.yaml`.
- Source code is never exposed raw: the API shows a redacted source and the
  torrent hash only.

## Features

- **Explicit job state machine** persisted in SQLite: `QUEUED`, `SUBMITTING`,
  `DOWNLOADING`, `VERIFYING`, `READY_TO_IMPORT`, `IMPORTING`, `NEEDS_REVIEW`,
  `COMPLETED`, `PAUSED`, `FAILED`, `CANCELLED`.
- **Transmission RPC only** (no `transmission-remote` CLI): session-ID/409
  negotiation, Basic auth, timeouts, duplicate torrents, multi-torrent polling,
  and runtime session directory configuration.
- **Safe imports**: stop/confirm the torrent, copy to hidden staging, verify
  SHA-256, publish the complete folder with an atomic rename, then remove the
  source downloads. No partial files in the library and no silent overwrite.
- **Jellyfin naming**: `Movie Title (Year)/Movie Title (Year).mkv` with
  preserved subtitle language/accessibility suffixes (`.en`, `.en.forced`,
  `.en.sdh`, ...). No external metadata lookup and no invented year.
- **Review workflow** for ambiguous files, missing years, conflicts, or
  external changes; resolve title/year/file index and re-import.
- **Versioned API** under `/api/v1`, pagination/filtering, structured errors,
  health/status endpoints, and redacted source values.
- **CLI** in Bash and PowerShell with JSON output.
- **Recovery** after restart for interrupted submissions and imports, plus
  duplicate/adoption handling.

## Architecture

```mermaid
flowchart LR
    CLI["CLI<br/>Bash / PowerShell"] -->|"JSON over HTTP"| API["media-importer<br/>Spring Boot 4.2 / Java 25"]
    API --> DB[("SQLite<br/>jobs, events, files")]
    API --> SCHED["Coordinators<br/>download / verify / import"]
    SCHED <-->|"JSON-RPC 2.0<br/>session_get / torrent_add / torrent_get"| TR["Transmission 4.1"]
    TR --> DL[("downloads/<br/>incomplete + completed")]
    SCHED -->|"copy + SHA-256 +<br/>atomic rename"| LIB[("movies/<br/>Jellyfin library")]
    LIB --> JF["Jellyfin<br/>(external)"]
```

Both containers mount the same media root:

```text
<MEDIA_ROOT>/
├── downloads/incomplete   # Transmission incomplete dir
├── downloads/completed    # Transmission completed dir
└── movies                 # Jellyfin movie library (import target)
```

Import flow:

```mermaid
sequenceDiagram
    participant U as User/CLI
    participant A as media-importer
    participant T as Transmission
    participant M as Media volume
    U->>A: POST /api/v1/jobs (magnet or torrent URL)
    A-->>U: 202 Accepted (QUEUED)
    A->>T: torrent_add
    A->>T: torrent_get (poll)
    T->>M: writes downloads/completed
    A->>A: verify files + plan Jellyfin name
    A->>M: copy to movies/.media-importer-incoming/<jobId>
    A->>A: compare SHA-256 per file
    A->>M: atomic rename staging dir into movies/Title (Year)
    A->>M: delete source downloads (only after publish)
    A->>T: torrent_remove (keep data flag false after import)
    A-->>U: COMPLETED + libraryPath
```

## Quick start (Docker Compose)

Requirements: Docker Engine 24+ with Compose v2 (Docker Desktop on Windows),
and a 64-bit host. Two GB of RAM is enough for the default 512 MB container
limits.

```bash
cp .env.example .env
# Edit .env: at minimum change TRANSMISSION_RPC_PASSWORD and TZ.

mkdir -p data/media/downloads/incomplete \
         data/media/downloads/completed \
         data/media/movies \
         data/appdata/media-importer \
         data/appdata/transmission

# On Linux/Pi, make the bind mounts writable by the container UID/GID:
sudo chown -R 1000:1000 data

docker compose up -d --build
docker compose ps
curl -fsS http://127.0.0.1:8080/actuator/health
curl -fsS http://127.0.0.1:8080/api/v1/status
```

On Windows PowerShell:

```powershell
Copy-Item .env.example .env
# Edit .env, then:
docker compose up -d --build
docker compose ps
Invoke-RestMethod http://127.0.0.1:8080/actuator/health
.\cli\media-importer.ps1 health
```

The API is published on `127.0.0.1` only. Transmission RPC (`9091`) is **not**
published; only the peer port (`51413`) is exposed. For remote access use an SSH
tunnel:

```bash
ssh -L 8080:127.0.0.1:8080 pi@your-host
```

Then browse `http://127.0.0.1:8080/swagger-ui.html`.

See [docs/deployment.md](docs/deployment.md) for Raspberry Pi and Windows
walkthroughs, permissions, upgrades, backups, and troubleshooting.

## CLI

Both clients print the server's JSON response. Set `CLI_API_BASE_URL`
(default `http://127.0.0.1:8080`) to target another host/tunnel.

Bash:

```bash
./cli/media-importer add 'magnet:?xt=urn:btih:...' --title 'The Matrix' --year 1999
./cli/media-importer list --status DOWNLOADING --size 10
./cli/media-importer watch <job-id> --interval 5
./cli/media-importer files <job-id>
./cli/media-importer resolve <job-id> --title 'The Matrix' --year 1999 --file-index 0
./cli/media-importer import <job-id>
./cli/media-importer pause <job-id>
./cli/media-importer resume <job-id>
./cli/media-importer retry <job-id>
./cli/media-importer cancel <job-id> --delete-files
./cli/media-importer health
```

PowerShell:

```powershell
.\cli\media-importer.ps1 add 'magnet:?xt=urn:btih:...' -Title 'The Matrix' -Year 1999
.\cli\media-importer.ps1 list -Status DOWNLOADING -Size 10
.\cli\media-importer.ps1 watch <job-id> -Interval 5
.\cli\media-importer.ps1 resolve <job-id> -Title 'The Matrix' -Year 1999 -FileIndex 0
.\cli\media-importer.ps1 cancel <job-id> -DeleteFiles
.\cli\media-importer.ps1 health
```

`watch` stops when the job reaches `COMPLETED`, `CANCELLED`, `FAILED`, or
`NEEDS_REVIEW`. `cancel` keeps downloaded files by default; `--delete-files` /
`-DeleteFiles` explicitly removes them (constrained to the configured download
roots).

## API

| Method | Path | Purpose |
| --- | --- | --- |
| `POST` | `/api/v1/jobs` | Queue a magnet or HTTP(S) `.torrent` URL. Returns `202` + `Location`. |
| `GET` | `/api/v1/jobs` | List jobs. Query: `status`, `q`, `page` (0-based), `size` (1-100). |
| `GET` | `/api/v1/jobs/{id}` | Job detail, including `allowedTransitions`. |
| `GET` | `/api/v1/jobs/{id}/events` | Persisted state-transition history. |
| `GET` | `/api/v1/jobs/{id}/files` | Torrent file list with wanted/video flags. |
| `POST` | `/api/v1/jobs/{id}/pause` | Pause a queued/downloading job. |
| `POST` | `/api/v1/jobs/{id}/resume` | Resume a paused job. |
| `POST` | `/api/v1/jobs/{id}/retry` | Retry a `FAILED` or `NEEDS_REVIEW` job. |
| `POST` | `/api/v1/jobs/{id}/cancel?deleteFiles=false` | Cancel; files are kept unless `deleteFiles=true`. |
| `POST` | `/api/v1/jobs/{id}/resolve` | Resolve `NEEDS_REVIEW` with `title`, `year`, `fileIndex`. |
| `POST` | `/api/v1/jobs/{id}/import` | Explicitly import a `READY_TO_IMPORT` job (needed when auto-import is disabled). |
| `GET` | `/api/v1/status` | App/Transmission/storage/job summary. |
| `GET` | `/actuator/health` | Liveness/readiness health. |
| `GET` | `/v3/api-docs`, `/swagger-ui.html` | OpenAPI document / Swagger UI. |

Create a job:

```bash
curl -sS -X POST http://127.0.0.1:8080/api/v1/jobs \
  -H 'Content-Type: application/json' \
  -d '{"source":"magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567","title":"The Matrix","year":1999}'
```

Structured errors always use the same shape:

```json
{
  "timestamp": "2026-12-08T20:19:36.081864008Z",
  "status": 404,
  "code": "NOT_FOUND",
  "message": "Job not found: does-not-exist",
  "path": "/api/v1/jobs/does-not-exist",
  "fieldErrors": null
}
```

## Configuration

Everything is environment-driven; `.env.example` documents the Compose values.
The most important application settings:

| Variable | Default | Meaning |
| --- | --- | --- |
| `SERVER_ADDRESS` | `127.0.0.1` | Bind address. Compose sets `0.0.0.0` inside the container; the host port is loopback-only. |
| `APP_PORT` | `8080` | Host port for the API/UI (published on `127.0.0.1`). |
| `MEDIA_ROOT` | `./data/media` (host) / `/media` (container) | Shared media root. |
| `INCOMPLETE_DOWNLOAD_DIR` | `/media/downloads/incomplete` | Transmission incomplete dir. |
| `COMPLETED_DOWNLOAD_DIR` | `/media/downloads/completed` | Transmission completed dir and import source. |
| `MOVIES_DIR` | `/media/movies` | Jellyfin movie library. |
| `DATABASE_PATH` | `/data/db/media-importer.db` | SQLite database (WAL mode). |
| `TRANSMISSION_RPC_URL` | `http://transmission:9091/transmission/rpc` | RPC endpoint. |
| `TRANSMISSION_RPC_USERNAME` / `_PASSWORD` | required by Compose | RPC credentials, shared with the Transmission service. |
| `TRANSMISSION_CONFIGURE_SESSION` | `true` | Apply download/incomplete dirs and options at startup. |
| `TRANSMISSION_CONNECT_TIMEOUT` / `READ_TIMEOUT` | `3s` / `15s` | RPC connection and read timeouts. |
| `DOWNLOAD_POLL_INTERVAL_SECONDS` | `15` | Poll interval for all active torrents. |
| `DOWNLOAD_INITIAL_DELAY_SECONDS` | `5` | Delay before the first download scheduler tick. |
| `DOWNLOAD_STOP_TIMEOUT_SECONDS` | `30` | Timeout for confirming a stopped torrent before verification. |
| `DOWNLOAD_METADATA_TIMEOUT_SECONDS` | `900` | Move a magnet to `NEEDS_REVIEW` if it never receives metadata. |
| `MAX_CONCURRENT_DOWNLOADS` | `2` | Maximum active downloads. |
| `IMPORT_POLL_INTERVAL_SECONDS` | `5` | Import scheduler interval. |
| `IMPORT_INITIAL_DELAY_SECONDS` | `2` | Delay before the first import scheduler tick. |
| `MAX_CONCURRENT_IMPORTS` | `1` | Maximum concurrent imports. |
| `IMPORT_AUTO_ENABLED` | `true` | Automatically import `READY_TO_IMPORT` jobs. |
| `MIN_FREE_DISK_BYTES` | `1073741824` | Extra free space required before a copy-and-verify import. |
| `MAX_RETRIES` | `5` | Submission retry limit with exponential backoff. |
| `MAX_TORRENT_BYTES` | `10485760` | Maximum accepted `.torrent` payload. |
| `TORRENT_FETCH_TIMEOUT` | `20s` | HTTP fetch timeout for `.torrent` URLs. |
| `TORRENT_MAX_REDIRECTS` | `5` | Maximum manually validated redirects. |
| `ALLOW_HTTP_TORRENT_URLS` | `true` | Allow plain HTTP `.torrent` URLs (HTTPS is recommended). |
| `ALLOW_PRIVATE_TORRENT_HOSTS` | `false` | Allow LAN/private addresses for torrent URLs; leave off unless you trust every source. |
| `PUID` / `PGID` | `1000` | Container identity; should own the host `data/` tree on Linux. |
| `TRANSMISSION_PEER_PORT` | `51413` | Published BitTorrent peer port (TCP/UDP). |
| `APP_MEMORY_LIMIT` | `512m` | Importer container memory limit. |
| `TRANSMISSION_MEMORY_LIMIT` | `512m` | Transmission container memory limit. |
| `SCHEDULER_ENABLED` | `true` | Disable background scheduling for special/maintenance runs. |

The JVM runs with `-XX:MaxRAMPercentage=50`, Serial GC, and a 512 KB stack:
approximately a 256 MB heap inside the default 512 MB container.

## Import safety

- Transmission must report the torrent complete and the importer must see every
  wanted file at the expected path and size.
- The torrent is stopped before import. If Transmission cannot be reached, the
  job fails safely instead of importing unverified data.
- Every file is copied into `movies/.media-importer-incoming/<jobId>/` and
  verified with SHA-256. Only then is the complete movie directory renamed into
  place atomically.
- An existing library directory is never overwritten. Conflicts become
  `NEEDS_REVIEW`.
- Path traversal, absolute paths, symlinked downloads, symlinked library
  destinations, and source paths outside the download roots are rejected.
- A crash after publishing but before the DB commit is recovered by adopting
  the already-published file when its size matches the verified file.
- Source downloads are deleted only after a successful publish. Cancellation
  keeps files by default; destructive cleanup is opt-in and cannot delete the
  configured roots themselves.
- The copy-and-verify design temporarily needs free space for a second copy of
  the movie in the library filesystem.

## Security model

- API access is localhost-only by default. Compose publishes only
  `127.0.0.1:${APP_PORT}:8080`; Transmission RPC is not published at all.
- The API has no authentication: expose it only through an SSH tunnel or a
  reverse proxy that adds authentication and TLS.
- Torrent URLs are fetched by the application with manual redirect validation,
  scheme checks, size limits, and a DNS-based private/reserved address guard.
  The DNS guard reduces but cannot completely eliminate DNS-rebinding races
  (`HttpClient` re-resolves the name); keep `ALLOW_PRIVATE_TORRENT_HOSTS=false`
  and only submit sources you trust.
- Magnets and URLs are stored only as redacted values in API responses and
  logs: `magnet:?xt=urn:btih:<hash>` or `https://host/<redacted>`.
- Containers run non-root with a read-only root filesystem (the importer), a
  dedicated exec-capable `/tmp` tmpfs for the SQLite native library, dropped
  privileges via `no-new-privileges`, and resource/log limits.
- Transmission is reachable only on the private Compose network, with a host
  whitelist limited to `transmission,localhost,127.0.0.1`.

## Tests and verification

What was actually executed in this workspace:

- `mvn test` inside `maven:3.10.2-eclipse-temurin-25-noble`: **59 tests, 0
  failures, 0 errors** (state machine, naming/subtitles, path safety, redaction,
  SQLite/Flyway repositories, media planning, file import/staging/conflict
  handling, SSRF guard, torrent fetching/redirects, WireMock Transmission RPC
  including stop confirmation, completion detection, magnet metadata timeout,
  active-only torrent hash uniqueness).
- `mvn -DskipTests package` and the multi-stage Docker image build: success.
- `docker compose up -d --build` on Docker Desktop AMD64: both services
  healthy; `/api/v1/status` reported `UP`, Transmission `4.1.4`, and matching
  session directories.
- Simulated end-to-end imports on the running stack: a seeded `READY_TO_IMPORT`
  job with a video + English subtitle completed with Jellyfin names
  (`Test Movie (2024)/Test Movie (2024).mkv`, `.en.srt`), sources deleted and
  staging cleaned. A second job without a year became `NEEDS_REVIEW`, was
  resolved through the API, and imported as `Resolved Movie (2021)`.
- Live Transmission lifecycle through the API: submit, `DOWNLOADING`, pause,
  resume, cancel (torrent removed).
- CLI smoke tests for Bash and PowerShell (health, list/filter/pagination,
  status, files, add with title/year, cancel, error handling).

Not verified here: a real public torrent download (no tracker/peer dependency
was available in the test environment) and a full ARM64 image build (Docker
Desktop lacks ARM64 binfmt execution on this AMD64 host; the multi-arch base
images and the Linux/aarch64 SQLite native library were verified instead).
See [docs/e2e.md](docs/e2e.md) for a real-torrent walkthrough and failure drills.

## Documentation

- [docs/architecture.md](docs/architecture.md) — components, state machine,
  persistence, concurrency, recovery, design decisions.
- [docs/deployment.md](docs/deployment.md) — Windows and Raspberry Pi 5
  deployment, permissions, backups, upgrades, troubleshooting.
- [docs/e2e.md](docs/e2e.md) — end-to-end test guide and observed results.
- [AGENTS.md](AGENTS.md) — repository conventions and build/test commands for
  future contributors or coding agents.

## Limitations

- One movie per job. TV episodes, multi-movie packs, ambiguous multi-video
  torrents, and unusual layouts go to `NEEDS_REVIEW`.
- Title/year detection is heuristic and offline; there is no metadata provider.
  Releases without a year require an explicit resolve.
- SQLite is a single-host store; run only one importer instance per database.
- The DNS rebinding residual risk described above applies to HTTP torrent URLs.
- Jellyfin is intentionally external; the importer only writes a
  Jellyfin-compatible folder structure.
