# End-to-end test guide

This guide describes how the stack was tested, how to repeat the tests, and
what was **not** verified. Do not treat a real torrent download as covered by
the automated suite; it depends on external trackers and peers.

## 1. Test layers

| Layer | What it proves | Command |
| --- | --- | --- |
| Unit tests | State machine, naming, path safety, redaction, SSRF guard, magnet parsing. | `mvn test` |
| WireMock tests | Transmission JSON-RPC session/409 negotiation, auth, add/get/remove, torrent fetching and redirects; Jellyfin system info, scan, search, poster limits and auth error handling. | `mvn test` |
| Repository tests | Flyway schema, SQLite persistence, optimistic version checks, pagination. | `mvn test` |
| Context test | Full Spring context, real datasource, media directory initialization. | `mvn test` |
| Frontend tests | Job actions, add-job validation, Jellyfin UI states, formatting. | `cd web && npm run test` |
| Frontend build | `astro check` + static output. | `cd web && npm run build` |
| Browser smoke test | Dashboard navigation and mocked job creation. | `cd web && npm run test:e2e` |
| Compose smoke test | Core containers start, health checks pass, app reaches Transmission. | `docker compose up -d --build` |
| API lifecycle | Create → download state → pause → resume → cancel. | `curl` / CLI |
| Offline import drill | Deterministic READY job imports files, names them, removes sources. | SQL fixture + API |
| Review drill | Ambiguous job becomes `NEEDS_REVIEW`, resolve, import. | API |
| Real torrent | Actual tracker/peer download. | Manual, legal content only |

## 2. Environment used for the recorded run

The recorded verification was executed on:

- Windows host with Docker Desktop (AMD64), Compose v2.
- Maven build image `maven:3.10.2-eclipse-temurin-25-noble`.
- Java `25.0.5.1`, Spring Boot `4.2.0`.
- Transmission `4.1.4`, RPC `6.0.1`.
- Test `.env` with a throwaway RPC password and `IMPORT_AUTO_ENABLED=false`
  for the explicit-import drill.

The host itself has Java 8 and no Maven. All Maven commands therefore ran in the
Maven Docker image. Do not report a host-side `mvn` run if you did not perform
one.

## 3. Automated suite

### 3.1 Run the tests

PowerShell:

```powershell
docker run --rm -v "${PWD}:/workspace" -w /workspace `
  maven:3.10.2-eclipse-temurin-25-noble mvn -B -ntp test
```

Bash:

```bash
docker run --rm -v "$PWD:/workspace" -w /workspace \
  maven:3.10.2-eclipse-temurin-25-noble mvn -B -ntp test
```

### 3.2 Expected result

The movie-library update ran `mvn -B -ntp verify` in the Java 25 container and
produced the following result.

```text
Tests run: 87, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Test classes:

| Class | Focus |
| --- | --- |
| `ApplicationContextTest` | Real context, Flyway, SQLite, media dirs, import ownership recovery, movie deletion and source retention. |
| `JobStateMachineTest` | Legal/illegal transitions, including no `READY_TO_IMPORT → PAUSED`. |
| `JobRepositoryTest` | Insert/find/update, optimistic version conflict, paging, active-only torrent hash uniqueness (terminal jobs do not reserve a hash). |
| `MediaNamingTest` | Title/year heuristics, release tags, subtitle suffix preservation, unsafe names. |
| `MediaPlannerTest` | Single/multiple video selection, missing year, subtitle pairing. |
| `PathSafetyTest` | Traversal, absolute paths, symlink-adjacent behavior, safe deletion. |
| `RedactorTest` | Magnet/URL redaction. |
| `NetworkGuardTest` | Private/reserved address rejection. |
| `MagnetLinkTest` | Magnet parsing and HTTP URI normalization. |
| `TorrentFetcherTest` | WireMock download, redirects, size/bencode checks, private host rejection, redirect limit. |
| `TransmissionRpcClientTest` | WireMock RPC: session-ID/409, auth, add duplicate, get batch, stop confirmation/timeout, remove. |
| `TorrentInfoTest` | Completion detection: finished flag, 100%-without-flag regression, remaining bytes, missing metadata. |
| `DownloadCoordinatorTest` | Magnet metadata timeout windows. |
| `FileImporterTest` | Staging, copy, SHA-256 verify, conflict handling, source cleanup. |
| `JellyfinRestClientTest` | WireMock Jellyfin: system info, scan, search, poster cap and content-type hardening, error mapping. |
| `JellyfinScanCoordinatorTest` | Debounce/coalescing, disabled mode, failure state. |
| `JellyfinIntegrationServiceTest` | Disabled/unconfigured status, safe library projection, invalid item IDs. |

### 3.3 Package and image

```powershell
docker run --rm -v "${PWD}:/workspace" -w /workspace `
  maven:3.10.2-eclipse-temurin-25-noble mvn -B -ntp -DskipTests package

docker build -t media-importer:local .
```

Both succeeded in the recorded run. The final image is a Temurin 25 JRE runtime;
it contains no Maven or JDK build tools. The jar embeds `sqlite-jdbc`, including
the `Linux/aarch64` native library.

## 4. Compose smoke test

### 4.1 Start cleanly

```bash
cp .env.example .env
# Set TRANSMISSION_RPC_PASSWORD to a test value; optionally IMPORT_AUTO_ENABLED=false.
docker compose up -d --build
```

Wait for health:

```bash
docker compose ps
docker inspect --format \
  '{{.Name}} state={{.State.Status}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' \
  media-importer transmission
```

Expected:

```text
/media-importer state=running health=healthy
/transmission state=running health=healthy
```

### 4.2 Check application status

```bash
curl -fsS http://127.0.0.1:8080/actuator/health
curl -fsS http://127.0.0.1:8080/api/v1/status
```

Expected status response highlights:

```json
{
  "status": "UP",
  "transmission": {
    "connected": true,
    "version": "4.1.4",
    "rpcVersion": "6.0.1",
    "downloadDir": "/media/downloads/completed",
    "incompleteDir": "/media/downloads/incomplete"
  },
  "storage": {
    "completedDir": "/media/downloads/completed",
    "incompleteDir": "/media/downloads/incomplete",
    "moviesDir": "/media/movies",
    "sameFileStore": true
  },
  "autoImportEnabled": false
}
```

The exact version strings depend on the pinned Transmission image and session.

### 4.3 Check Swagger/OpenAPI

```bash
curl -fsS http://127.0.0.1:8080/v3/api-docs > /dev/null
curl -fsS http://127.0.0.1:8080/swagger-ui.html > /dev/null
```

Both should return HTTP 200. The create endpoint should document `202`.

## 5. API lifecycle drill (no real download)

This uses a syntactically valid but fake magnet. It is enough to exercise
submission, pause, resume, and cancel against Transmission, but it will not
produce a real movie.

### 5.1 Create

```bash
curl -sS -X POST http://127.0.0.1:8080/api/v1/jobs \
  -H 'Content-Type: application/json' \
  -d '{
    "source": "magnet:?xt=urn:btih:1234567890abcdef1234567890abcdef12345678",
    "title": "API Lifecycle Test",
    "year": 2022
  }'
```

Capture the `id`. The response is `202`, status `QUEUED`, and includes
`allowedTransitions`.

### 5.2 Observe submission

```bash
./cli/media-importer watch <id> --interval 5
```

Within one or two scheduler ticks, the job should become `DOWNLOADING`. The
fake torrent has no peers, so progress stays at zero; that is expected.

### 5.3 Pause and resume

```bash
./cli/media-importer pause <id>
./cli/media-importer status <id>
./cli/media-importer resume <id>
./cli/media-importer status <id>
```

Expected: `PAUSED`, then `DOWNLOADING`. Pausing calls `torrent_stop`; resume
calls `torrent_start` when the hash is known.

### 5.4 Cancel

```bash
./cli/media-importer cancel <id>
./cli/media-importer status <id>
```

Expected: `CANCELLED`, terminal. The torrent is removed from Transmission, but
downloaded data is kept unless `--delete-files` / `-DeleteFiles` is passed.

### 5.5 Duplicate and invalid source checks

```bash
# Same hash again -> 409 conflict
curl -sS -o /dev/null -w '%{http_code}\n' -X POST \
  http://127.0.0.1:8080/api/v1/jobs \
  -H 'Content-Type: application/json' \
  -d '{"source":"magnet:?xt=urn:btih:1234567890abcdef1234567890abcdef12345678"}'

# Not a magnet or URL -> 400 with a structured error
curl -sS -o /dev/null -w '%{http_code}\n' -X POST \
  http://127.0.0.1:8080/api/v1/jobs \
  -H 'Content-Type: application/json' \
  -d '{"source":"not-a-source"}'
```

Expected: `409` and `400`.

## 6. Deterministic offline import drill

This bypasses the network by seeding a verified job. It is the most reliable way
to test the import path, naming, checksum, and cleanup without a tracker.

> Stop the importer before modifying SQLite. Editing the database while the
> container is running has caused `SQLITE_CORRUPT_INDEX` in testing.

### 6.1 Create fixture files

From the repository root (host paths shown for the default Compose layout):

```powershell
# Windows
New-Item -ItemType Directory -Force `
  data\media\downloads\completed\Test.Movie.2024.1080p | Out-Null
# A small non-empty file is enough; content is arbitrary.
[IO.File]::WriteAllBytes(
  "data\media\downloads\completed\Test.Movie.2024.1080p\movie.mkv",
  (New-Object byte[] 65536))
[IO.File]::WriteAllText(
  "data\media\downloads\completed\Test.Movie.2024.1080p\movie.en.srt",
  "1`n00:00:00,000 --> 00:00:02,000`nHello`n")
```

```bash
# Linux / Pi
mkdir -p data/media/downloads/completed/Test.Movie.2024.1080p
head -c 65536 /dev/zero > data/media/downloads/completed/Test.Movie.2024.1080p/movie.mkv
printf '1\n00:00:00,000 --> 00:00:02,000\nHello\n' \
  > data/media/downloads/completed/Test.Movie.2024.1080p/movie.en.srt
```

The importer does not inspect video codecs; it only copies and verifies bytes.
Use a real video later for a Jellyfin playback test.

### 6.2 Seed the job and files

Stop the app:

```bash
docker compose stop media-importer
```

Use a SQLite client against
`data/appdata/media-importer/db/media-importer.db`. If you do not have one on
the host, run a disposable container:

```bash
docker run --rm -it \
  -v "$PWD/data/appdata/media-importer:/data" \
  --entrypoint sqlite3 keinos/sqlite3:latest \
  /data/db/media-importer.db
```

Then run (adjust timestamps; ISO-8601 UTC strings are accepted):

```sql
INSERT INTO jobs (
  id, source, source_type, source_redacted, title_hint, resolved_title,
  resolved_year, torrent_hash, torrent_name, status, progress, download_rate,
  eta_seconds, total_bytes, downloaded_bytes, download_dir, target_path,
  library_path, failure_code, failure_message, review_reason,
  selected_file_index, retry_count, next_attempt_at, created_at, updated_at,
  completed_at, version
) VALUES (
  'e2e-import-1',
  'magnet:?xt=urn:btih:eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee',
  'MAGNET',
  'magnet:?xt=urn:btih:eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee',
  NULL, 'Test Movie', 2024, NULL, 'Test.Movie.2024.1080p',
  'READY_TO_IMPORT', 1.0, 0, 0, 65596, 65596,
  '/media/downloads/completed', NULL, NULL, NULL, NULL, NULL, 0, 0, NULL,
  '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z', NULL, 0
);

INSERT INTO job_events (job_id, from_status, to_status, reason, created_at)
VALUES ('e2e-import-1', NULL, 'READY_TO_IMPORT', 'offline fixture', '2026-01-01T00:00:00Z');

INSERT INTO job_files
  (job_id, file_index, path, size, bytes_completed, wanted, video)
VALUES
  ('e2e-import-1', 0, 'Test.Movie.2024.1080p/movie.mkv', 65536, 65536, 1, 1),
  ('e2e-import-1', 1, 'Test.Movie.2024.1080p/movie.en.srt', 60, 60, 1, 0);
```

Start the app:

```bash
docker compose start media-importer
```

With `IMPORT_AUTO_ENABLED=true`, the import coordinator claims the job within a
few seconds. With auto-import disabled, call:

```bash
curl -sS -X POST http://127.0.0.1:8080/api/v1/jobs/e2e-import-1/import
```

Watch it:

```bash
./cli/media-importer watch e2e-import-1 --interval 2
```

### 6.3 Expected result

- Job status `COMPLETED`, `selectedFileIndex=0`.
- `libraryPath` points at:
  `/media/movies/Test Movie (2024)/Test Movie (2024).mkv`
- On the host:
  `data/media/movies/Test Movie (2024)/Test Movie (2024).mkv`
  and `.../Test Movie (2024).en.srt`.
- `data/media/downloads/completed/Test.Movie.2024.1080p` is gone.
- `data/media/movies/.media-importer-incoming/e2e-import-1` is gone.
- `GET /api/v1/jobs/e2e-import-1/files` shows the stored torrent file list.

The recorded run produced exactly these names and cleanup behavior.

## 7. NEEDS_REVIEW and resolve drill

### 7.1 Trigger review

Seed a second `READY_TO_IMPORT` job whose torrent/file name has no year, with
`resolved_title`/`resolved_year` left `NULL`. Stop the importer first, create the
source file, then insert the job and its file list:

```powershell
New-Item -ItemType Directory -Force `
  data\media\downloads\completed\Unknown.Movie.1080p | Out-Null
[IO.File]::WriteAllBytes(
  "data\media\downloads\completed\Unknown.Movie.1080p\movie.mkv",
  (New-Object byte[] 32768))
```

```sql
INSERT INTO jobs (
  id, source, source_type, source_redacted, title_hint, resolved_title,
  resolved_year, torrent_hash, torrent_name, status, progress, download_rate,
  eta_seconds, total_bytes, downloaded_bytes, download_dir, target_path,
  library_path, failure_code, failure_message, review_reason,
  selected_file_index, retry_count, next_attempt_at, created_at, updated_at,
  completed_at, version
) VALUES (
  'e2e-review-1',
  'magnet:?xt=urn:btih:ffffffffffffffffffffffffffffffffffffffff',
  'MAGNET',
  'magnet:?xt=urn:btih:ffffffffffffffffffffffffffffffffffffffff',
  NULL, NULL, NULL, NULL, 'Unknown.Movie.1080p',
  'READY_TO_IMPORT', 1.0, 0, 0, 32768, 32768,
  '/media/downloads/completed', NULL, NULL, NULL, NULL, NULL, 0, 0, NULL,
  '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z', NULL, 0
);

INSERT INTO job_files
  (job_id, file_index, path, size, bytes_completed, wanted, video)
VALUES
  ('e2e-review-1', 0, 'Unknown.Movie.1080p/movie.mkv', 32768, 32768, 1, 1);
```

Start the importer. The planner raises:

```text
Could not determine the release year; provide title and year explicitly
```

The job becomes `NEEDS_REVIEW` with that reason. No library files are written.
(You can also trigger review through the normal pipeline with any release name
that lacks a year.)

### 7.2 Resolve

```bash
curl -sS -X POST http://127.0.0.1:8080/api/v1/jobs/e2e-review-1/resolve \
  -H 'Content-Type: application/json' \
  -d '{"title":"Resolved Movie","year":2021,"fileIndex":0}'
```

Expected: status `READY_TO_IMPORT`, title/year/index persisted. Then:

```bash
curl -sS -X POST http://127.0.0.1:8080/api/v1/jobs/e2e-review-1/import
./cli/media-importer watch e2e-review-1 --interval 2
```

Expected: `COMPLETED` at
`Resolved Movie (2021)/Resolved Movie (2021).mkv`. This was verified in the
recorded run.

### 7.3 Existing-library conflict

Create a non-empty directory matching a job's planned target, then import:

```bash
mkdir -p "data/media/movies/Test Movie (2024)"
echo keep > "data/media/movies/Test Movie (2024)/existing.txt"
```

Expected: the job becomes `NEEDS_REVIEW` with a message about the destination
already existing; `existing.txt` is untouched. Remove the conflict and retry.

## 8. CLI checks

Set the endpoint if needed:

```bash
export CLI_API_BASE_URL=http://127.0.0.1:8080
```

Bash:

```bash
bash -n cli/media-importer
./cli/media-importer health
./cli/media-importer list --status COMPLETED --size 1
./cli/media-importer status <id>
./cli/media-importer files <id>
./cli/media-importer add 'magnet:?xt=urn:btih:...' --title 'CLI Movie' --year 2023
./cli/media-importer cancel <id>
```

PowerShell:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File cli\media-importer.ps1 health
powershell -NoProfile -ExecutionPolicy Bypass -File cli\media-importer.ps1 list -Status COMPLETED -Size 1
powershell -NoProfile -ExecutionPolicy Bypass -File cli\media-importer.ps1 add 'magnet:?xt=urn:btih:...' -Title 'CLI Movie' -Year 2023
powershell -NoProfile -ExecutionPolicy Bypass -File cli\media-importer.ps1 cancel <id>
```

Expected: JSON on stdout, non-zero exit for HTTP errors, and a structured error
body from the API (for example `404 NOT_FOUND` for a missing job).

Recorded checks: health, list/filter/pagination, status, files, add with
title/year, cancel, and error handling all worked for both clients.

For the movie lifecycle drill, use a completed job in a disposable media
library. Follow the [delete and re-download commands](../README.md#delete-an-imported-movie-and-download-it-again)
in either CLI. Confirm that the video and imported subtitles disappear, the
same job ID appears with `movieDeletedAt`, and re-download returns a different
queued job ID. Repeat deletion with the original ID to check idempotence.

## 9. Real torrent walkthrough

Use **legal content only** (for example a public-domain film or a Creative
Commons release with a torrent). The importer cannot verify licensing.

1. Find a magnet or `.torrent` URL for a movie release with a clear title and
   year.
2. Add it with an explicit title and year to avoid ambiguity:
   ```bash
   ./cli/media-importer add '<magnet-or-url>' --title 'Movie Title' --year 1999
   ```
3. Watch until `READY_TO_IMPORT`:
   ```bash
   ./cli/media-importer watch <id> --interval 10
   ```
   Expected progression: `QUEUED → SUBMITTING → DOWNLOADING → VERIFYING →
   READY_TO_IMPORT`.
4. Inspect files:
   ```bash
   ./cli/media-importer files <id>
   ```
   Exactly one wanted video should be selected; subtitles in the same folder
   should be wanted.
5. Import (automatic if enabled, otherwise):
   ```bash
   ./cli/media-importer import <id>
   ```
6. Verify:
   - `COMPLETED` with a `libraryPath`;
   - movie and subtitles under `data/media/movies/Movie Title (1999)/`;
   - source downloads removed;
   - torrent removed from Transmission;
   - Jellyfin recognizes the movie after a library scan.
7. Test pause/resume during the download and cancel on a second job.

### Real-torrent status note

This was **not** executed in the recorded run because no legal torrent/peer
environment was available. Treat it as a required manual acceptance test before
relying on the deployment.

## 10. Failure drills

| Drill | How | Expected |
| --- | --- | --- |
| Invalid source | POST `{"source":"nope"}` | `400`, structured error. |
| Duplicate torrent | POST the same magnet twice | `409 CONFLICT`. |
| Private torrent URL | Post `http://127.0.0.1/x.torrent` with defaults | `400` / `SOURCE_ERROR`; no fetch. |
| Oversized torrent | Point at a > `MAX_TORRENT_BYTES` file | Rejected, job `FAILED` (`SOURCE_ERROR`). |
| Transmission down | `docker compose stop transmission`, submit a job | Submission retries with backoff; status `DEGRADED`; after `MAX_RETRIES`, `FAILED`. Restart Transmission and `retry`. |
| Transmission auth wrong | Change only `TRANSMISSION_RPC_PASSWORD` in `.env`, recreate app | `FAILED` with `TRANSMISSION_AUTH`; fix both services. |
| Stopped outside importer | Stop the torrent in Transmission while incomplete | Next poll → `NEEDS_REVIEW`. |
| Missing year | Release name without a year | `NEEDS_REVIEW`; resolve title/year. |
| Multiple videos | Torrent with two wanted videos and no selection | `NEEDS_REVIEW`; resolve with `--file-index`. |
| Library conflict | Pre-create the target folder with a file | `NEEDS_REVIEW`; existing data untouched. |
| Not enough space | Set `MIN_FREE_DISK_BYTES` absurdly high, retry | `NEEDS_REVIEW` ("not enough free space"); reset the value. |
| Crash during import | Kill `media-importer` while copying | Restart; staging is cleaned/reused; no partial library files; job resumes or adopts. |
| Crash after publish | Kill after the folder appears, before DB commit | Restart. The ownership marker and matching video size allow import completion. |
| Interrupted movie deletion | On a disposable test library, interrupt the app after the move into `.media-importer-trash` | Repeat the same delete command. The importer resumes cleanup from staging and retains the torrent source. |
| Cancel with delete | `cancel --delete-files` | Torrent removed, known files below download roots deleted, roots preserved. |
| Traversal / symlink | Covered by unit tests; do not create malicious fixtures on production | Rejected; `NEEDS_REVIEW`/error. |

### Simulating a crash during import

Large files make the copy window easy to hit:

```bash
docker compose kill media-importer   # during IMPORTING
docker compose start media-importer
docker compose logs -f media-importer
```

Expected: no partially named movie files in `movies/`; the job is retried; any
stale staging directory is removed.

## 11. Results recorded in this workspace

The personal catalog update passed 98 Java tests and packaged with
`mvn verify` in the Java 25 container. The frontend passed 17 unit tests,
the Astro production build, and six Chromium tests. New coverage includes a
V4 to V5 database upgrade, repeated backfill and ambiguous matches, offline
journal entries, retention after deletion, provider failures and ratings,
and submitting a protected Prowlarr selection through the importer. TMDB,
OMDb, and Prowlarr responses were mocked in automated tests.

On Windows Docker Desktop, isolated Compose services passed the API health,
Transmission connectivity, and Nginx page and API checks. Creating an
offline TV title, marking it watched, and logging a dated rewatch left two
persisted viewings after restarting the importer. The live smoke test used
temporary storage and disabled all optional providers.

The TV and deployment update passed all 89 Java tests and packaged with
`mvn verify` in the Java 25 container. The frontend passed 17 unit tests and
3 Chromium tests. Isolated checks verified the Nginx outage response,
TV submission through both CLI clients, Windows preflight and bind-mount
hard links, and Linux setup with both a simulated mount and an absent mount.

The movie-library update passed the 87-test backend suite and package build,
17 frontend unit tests, and 2 Chromium tests with mocked APIs. The Java
integration tests exercised real HTTP and temporary media folders. Both CLI
clients passed mocked request and confirmation checks. Compose validation passed
for the default stack and both optional profiles.

Earlier deployment drills recorded the following results.

- `mvn test` in the Maven/Temurin 25 image: **81 tests, 0 failures, 0 errors**
  (59 core tests plus 22 Jellyfin tests: WireMock client, scan coordinator, and
  integration service).
- `mvn -DskipTests package`: success.
- `cd web && npm run test` in `node:22-alpine`: **17 tests, 0 failures**
  (formatting, add-job form, job card actions, Jellyfin library panel).
- `cd web && npm run build`: success (`astro check` + static build).
- `cd web && npm run test:e2e` in `mcr.microsoft.com/playwright:v1.65.2-noble`:
  **1 Playwright test, 0 failures** (build + mocked API navigation/add flow).
- Multi-stage Docker backend and web images: both built successfully.
- `docker compose --profile web up -d`: importer and web containers healthy;
  `http://127.0.0.1:3000/healthz` returned `ok`; the Nginx `/api` proxy
  returned `/api/v1/status` `UP` (Transmission connected) and
  `/api/v1/jellyfin/status` `DISABLED` with `indexingVerification: unknown`.
- `docker compose up -d --build` on Docker Desktop AMD64: both containers
  healthy; `/api/v1/status` reported `UP`, Transmission `4.1.4`, RPC `6.0.1`,
  and the configured completed/incomplete directories.
- Offline import drill: `Test Movie (2024)` movie + `.en.srt` imported, source
  downloads and staging removed.
- Review drill: missing year → `NEEDS_REVIEW` → resolve `Resolved Movie` /
  `2021` → `READY_TO_IMPORT` → `COMPLETED`.
- Live API lifecycle against Transmission with a fake magnet: `QUEUED` →
  `DOWNLOADING`, pause → `PAUSED`, resume → `DOWNLOADING`, cancel →
  `CANCELLED`.
- Duplicate-hash drill on the rebuilt image: the magnet hash is persisted at
  creation, a second submission while the first job is active returns `409`,
  and the same magnet is accepted again (`202`) after the first job is
  cancelled.
- CLI smoke tests for Bash and PowerShell (health, list/filter/paging, status,
  files, add with title/year, cancel, error handling).
- `bash -n cli/media-importer`: syntax OK.
- `docker compose config`: valid.
- Base images inspected for `linux/amd64` and `linux/arm64`; `sqlite-jdbc`
  contains `Linux/aarch64` and `Windows/aarch64` native libraries.

Not executed:

- A real public torrent download (tracker/peer dependency).
- Running an ARM64 image on ARM64 hardware. Cross-building was attempted, but
  this Docker Desktop host cannot execute ARM64 `RUN` steps (`exec format
  error`), so it is not evidence that the ARM64 runtime works.
- A live Jellyfin 10.11 instance and the `jellyfin` Compose profile (client
  behavior is covered by WireMock; the profile config was validated but the
  container was not started).
- Playback recognition inside a live Jellyfin instance.
- Long-duration soak testing or multi-day downloads.

Report these gaps honestly when handing the project over.

## 12. Cleanup after testing

The recorded run used a temporary `.env` and test rows in `data/`. Before
delivering or committing:

```bash
docker compose down
```

Then remove test artifacts:

```bash
rm -rf data/media/downloads/completed/Test.Movie.2024.1080p
rm -rf data/media/downloads/completed/Unknown.Movie.1080p
rm -rf "data/media/movies/Test Movie (2024)"
rm -rf "data/media/movies/Resolved Movie (2021)"
rm -rf data/media/movies/.media-importer-incoming
```

For a full reset, remove `data/` entirely (it is git-ignored) and re-create it
with the ownership steps in `docs/deployment.md`. Replace `.env` with a real
deployment file, or delete it and keep only `.env.example`; never commit `.env`
or the test RPC password.

Database rows can be removed while the app is stopped:

```sql
DELETE FROM job_files WHERE job_id LIKE 'e2e-%';
DELETE FROM job_events WHERE job_id LIKE 'e2e-%';
DELETE FROM jobs WHERE id LIKE 'e2e-%';
```

Use a backup or a fresh database if you are unsure.
