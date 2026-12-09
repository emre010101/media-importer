# Architecture

This document describes how **media-importer** is put together, why the import
path is shaped the way it is, and which invariants a future change must respect.

## 1. Scope and deployment topology

The system is deliberately small:

- One Spring Boot application (`media-importer`) owns state, scheduling, RPC,
  verification, and file publication.
- One Transmission service performs all downloading.
- Jellyfin is external. The importer only writes a library that Jellyfin already
  watches.

```mermaid
flowchart LR
    subgraph Host
        CLI["CLI<br/>Bash / PowerShell"]
        JF["Jellyfin<br/>(external)"]
        subgraph Compose["Docker Compose network"]
            APP["media-importer<br/>Spring Boot 4.2 / Java 25"]
            TR["Transmission 4.1"]
        end
        DB[("SQLite<br/>jobs / events / files")]
        MEDIA[("Media root<br/>downloads + movies")]
    end
    CLI -->|"HTTP /api/v1<br/>127.0.0.1 only"| APP
    APP <-->|"JSON-RPC 2.0"| TR
    APP --> DB
    APP -->|"staged copy +<br/>atomic rename"| MEDIA
    TR -->|"writes downloads"| MEDIA
    MEDIA -->|"library scan"| JF
```

Compose publishes only `127.0.0.1:${APP_PORT}:8080`. Transmission RPC port
`9091` is reachable only inside the Compose network. The peer port `51413`
(TCP/UDP) is published for BitTorrent traffic.

## 2. Media root contract

Both containers see the same bind mount:

```text
/media/
├── downloads/incomplete/   # Transmission incomplete directory
├── downloads/completed/    # completed torrents; import source
└── movies/                 # Jellyfin library; import destination
    └── .media-importer-incoming/<jobId>/   # hidden staging
```

`MediaDirectoryInitializer` creates these directories at startup and verifies
that each one is a writable directory. It rejects overlapping layouts: the
incomplete, completed, and movies paths must be distinct, and the movie library
must not contain, or be contained by, the completed downloads directory. It logs
whether completed downloads and movies are on the same filesystem. The import
design does not require the same filesystem because staging lives under
`movies/`; a different filesystem only affects copy cost, not correctness.

## 3. Components

| Package / class | Responsibility |
| --- | --- |
| `api.JobController` | Versioned REST endpoints for create, list, detail, events, files, pause, resume, retry, cancel, resolve, explicit import. |
| `api.StatusController` | `GET /api/v1/status` system summary. |
| `common.GlobalExceptionHandler` | Maps `ApiException`, validation, and unexpected errors to a stable JSON error body. |
| `common.PathSafety` | Rejects absolute paths, `..`, empty/unsafe names; resolves paths inside a root; deletes empty parents without deleting roots. |
| `common.Redactor` | Redacts magnets and URLs for logs and API output. |
| `config.AppProperties` | Typed, validated environment configuration. |
| `config.DataSourceConfig` | SQLite JDBC URL, WAL, busy timeout, foreign keys, Hikari pool. |
| `config.DatabaseMigrator` | Explicit Flyway migration at `@PostConstruct` (Boot auto-config disabled). |
| `config.MediaDirectoryInitializer` | Creates/validates media directories, logs free-space filesystem relation. |
| `job.JobStateMachine` | The only legal status transitions. |
| `job.JobService` | Creates jobs, applies transitions/events, pause/resume/retry/cancel/resolve. |
| `job.JobRepository` | SQLite persistence with optimistic `version` checks; unique torrent hash. |
| `job.JobEventRepository` | Append-only transition history. |
| `job.JobFileRepository` | Replaces the torrent file list with one transaction. |
| `job.RecoveryService` | Converts interrupted `SUBMITTING` jobs back to `QUEUED`; leaves `IMPORTING` jobs for the importer's adoption logic. |
| `download.DownloadCoordinator` | Scheduled submission of due `QUEUED` jobs, batch polling of active torrents, progress persistence, verification hand-off. |
| `imports.VerificationService` | Confirms completeness, stops/confirms stopped, validates every wanted file, plans the movie, and moves to `READY_TO_IMPORT`. |
| `imports.ImportCoordinator` | Claims `READY_TO_IMPORT` jobs when automatic import is enabled, runs imports, adopts already-published files after a crash. |
| `imports.FileImporter` | Copy → size/SHA-256 verify → atomic publish → source cleanup. |
| `imports.DownloadedFileCleaner` | Opt-in destructive cleanup constrained to configured download roots. |
| `media.MediaNaming` | Offline title/year heuristics, extension classification, Jellyfin-safe names, subtitle suffix preservation. |
| `media.MediaPlanner` | Selects the video, decides directory/file names, pairs subtitles from the same parent directory. |
| `source.SourceValidator` | Accepts only magnets and HTTP(S) `.torrent` URLs; rejects control characters and oversized input. |
| `source.MagnetLink` | Parses/normalises magnets and validates HTTP URIs. |
| `source.TorrentFetcher` | Fetches `.torrent` bytes with manual redirects, size limit, bencode sanity check, and no automatic redirect following. |
| `source.NetworkGuard` | Rejects loopback, private, link-local, multicast, CGNAT, and other reserved addresses. |
| `source.SourceResolver` | Turns a validated source into a magnet payload or base64 `metainfo` payload. |
| `transmission.TransmissionRpcClient` | JSON-RPC 2.0 client with session-ID/409 negotiation, Basic auth, timeouts, duplicate handling, stop confirmation. |
| `transmission.TransmissionSessionInitializer` | Optionally applies download/incomplete directories at startup. |
| `system.SystemStatusService` | Reports app version, Transmission connection/session info, storage, job counts. |

## 4. Job lifecycle

### 4.1 State machine

```mermaid
stateDiagram-v2
    [*] --> QUEUED
    QUEUED --> SUBMITTING
    QUEUED --> PAUSED
    QUEUED --> CANCELLED
    QUEUED --> FAILED

    SUBMITTING --> DOWNLOADING
    SUBMITTING --> QUEUED
    SUBMITTING --> PAUSED
    SUBMITTING --> NEEDS_REVIEW
    SUBMITTING --> FAILED
    SUBMITTING --> CANCELLED

    DOWNLOADING --> VERIFYING
    DOWNLOADING --> PAUSED
    DOWNLOADING --> NEEDS_REVIEW
    DOWNLOADING --> FAILED
    DOWNLOADING --> CANCELLED

    VERIFYING --> READY_TO_IMPORT
    VERIFYING --> DOWNLOADING
    VERIFYING --> PAUSED
    VERIFYING --> NEEDS_REVIEW
    VERIFYING --> FAILED
    VERIFYING --> CANCELLED

    READY_TO_IMPORT --> IMPORTING
    READY_TO_IMPORT --> NEEDS_REVIEW
    READY_TO_IMPORT --> FAILED
    READY_TO_IMPORT --> CANCELLED

    IMPORTING --> COMPLETED
    IMPORTING --> NEEDS_REVIEW
    IMPORTING --> FAILED
    IMPORTING --> CANCELLED

    PAUSED --> QUEUED
    PAUSED --> DOWNLOADING
    PAUSED --> CANCELLED
    PAUSED --> FAILED

    NEEDS_REVIEW --> QUEUED
    NEEDS_REVIEW --> READY_TO_IMPORT
    NEEDS_REVIEW --> CANCELLED
    NEEDS_REVIEW --> FAILED

    FAILED --> QUEUED
    FAILED --> CANCELLED

    COMPLETED --> [*]
    CANCELLED --> [*]
```

Every transition is validated by `JobStateMachine.requireTransition`, persisted
with an optimistic version check, and appended to `job_events` with a redacted
reason. `READY_TO_IMPORT` cannot be paused; cancel it instead, or resolve it
back to `NEEDS_REVIEW` if the metadata is wrong.

### 4.2 Creation and submission

1. `POST /api/v1/jobs` validates the source, rejects a torrent hash already
   used by a non-terminal job, and inserts a `QUEUED` job with
   `next_attempt_at = now`. The response is `202 Accepted` with a `Location`
   header. `COMPLETED` and `CANCELLED` rows do not reserve their hash, so the
   same torrent can be added again later; migration `V2` enforces this with a
   partial unique index.
2. `DownloadCoordinator.tick()` runs every `DOWNLOAD_POLL_INTERVAL_SECONDS`
   (default 15s). It counts `SUBMITTING`, `DOWNLOADING`, and `VERIFYING` jobs,
   then claims due `QUEUED` jobs up to `MAX_CONCURRENT_DOWNLOADS`.
3. A claimed job becomes `SUBMITTING`. `SourceResolver` returns either the raw
   magnet or a base64 JSON-RPC `metainfo` payload (HTTP torrents are fetched by
   the application first).
4. `torrent_add` is called with the completed directory. The response may be a
   duplicate; the existing hash is adopted. A hash already tracked by another
   job moves this job to `NEEDS_REVIEW`.
5. The torrent hash/name/directory and a zeroed progress snapshot are persisted,
   then the job becomes `DOWNLOADING`.

Transmission failures use exponential backoff (5s, 10s, 20s, ... capped at
300s) and return to `QUEUED` until `MAX_RETRIES`; authentication failures go
straight to `FAILED` with `TRANSMISSION_AUTH`.

### 4.3 Polling and verification

`DownloadCoordinator.pollActive()` fetches all active hashes in a single
`torrent_get` batch. For each job it persists progress and handles:

- torrent missing from Transmission → `NEEDS_REVIEW`;
- Transmission error status ≥ 2 → `NEEDS_REVIEW`;
- torrent stopped externally while incomplete → `NEEDS_REVIEW`;
- no metadata after `DOWNLOAD_METADATA_TIMEOUT_SECONDS` (default 900s) →
  `NEEDS_REVIEW` (a dead magnet never leaves `DOWNLOADING` otherwise);
- files returned by RPC → replace the persisted `job_files` snapshot;
- complete → `VERIFYING`, then verify.

A torrent is considered complete when its metadata is present, no wanted bytes
remain (`left_until_done == 0`), and Transmission either sets `is_finished` or
reports `percent_done >= 1`. Transmission does not always set `is_finished`
(for example when data is moved out of the incomplete directory while the
torrent is still active), and trusting that flag alone stranded finished jobs in
`DOWNLOADING` indefinitely.

`VerificationService.verify` is intentionally strict:

1. The torrent must be complete using the same metadata/remaining-bytes/progress
   rule described above.
2. If Transmission still reports it active (`status != 0`), the importer calls
   `torrent_stop` and polls until Transmission reports status `0`, up to
   `DOWNLOAD_STOP_TIMEOUT_SECONDS` (default 30s). A torrent that has
   disappeared counts as stopped. Failure to confirm → `NEEDS_REVIEW`.
3. Torrent file metadata is refreshed into `job_files`.
4. Every **wanted** file must exist under `COMPLETED_DOWNLOAD_DIR`, must not be
   a symlink, and must match the RPC-reported size.
5. `MediaPlanner` selects one wanted video and derives a title/year. Missing or
   ambiguous year, multiple videos without a selection, or an unsupported file
   type → `NEEDS_REVIEW` with a human-readable reason.
6. The chosen title, year, file index, and target video path are persisted, and
   the job becomes `READY_TO_IMPORT`.

No metadata provider is consulted, and a year is never invented.

### 4.4 Import

When `IMPORT_AUTO_ENABLED=true`, `ImportCoordinator` claims up to
`MAX_CONCURRENT_IMPORTS` jobs from `READY_TO_IMPORT` every 5 seconds and moves
them to `IMPORTING`. When auto-import is disabled, the job stays
`READY_TO_IMPORT` until `POST /api/v1/jobs/{id}/import` is called.

For each `IMPORTING` job:

1. **Adoption check.** If `target_path` already exists inside `movies/` as a
   regular file and its size matches the selected file, the job is marked
   `COMPLETED` without copying again. This recovers the crash window after the
   atomic publish but before the database commit.
2. **Plan.** The planner re-derives the plan from persisted files plus
   `resolved_title` / `title_hint` / `resolved_year` / `selected_file_index`.
3. **File import.** `FileImporter`:
   - verifies the selected file is wanted and is a supported video;
   - rejects an existing non-empty target directory or an existing target file;
   - requires `required bytes + MIN_FREE_DISK_BYTES` free on the library
     filesystem;
   - removes any stale `movies/.media-importer-incoming/<jobId>`;
   - copies each video/subtitle to a `.part-<uuid>` file in staging, fsyncs it,
     checks size, and compares SHA-256 against the source;
   - atomically renames each verified part into its final staged name;
   - atomically renames the complete movie directory into `movies/Title (Year)`;
   - deletes the copied source files (and empty parent directories, never the
     root) **only after** the publish succeeds. The coordinator then runs the
     opt-in cleaner over the remaining torrent paths (samples, NFOs, extra
     files), still constrained to the configured download roots.
4. The job is marked `COMPLETED` with `library_path`, and the torrent is removed
   from Transmission with `delete-local-data = false` (the importer already
   removed the files it imported).

Conflicts (`ImportConflictException`) and planning failures become
`NEEDS_REVIEW`. I/O failures become `FAILED` with `IMPORT_IO`; unexpected
failures become `FAILED` with `IMPORT_ERROR`.

### 4.5 Pause, resume, retry, cancel, resolve

| Action | Behavior |
| --- | --- |
| Pause | Allowed from `QUEUED`, `SUBMITTING`, `DOWNLOADING`, `VERIFYING`; stops the torrent if a hash exists. Idempotent when already paused. |
| Resume | `PAUSED` with a known hash is restarted in Transmission and goes to `DOWNLOADING`; if Transmission cannot be reached it returns to `QUEUED` for resubmission. |
| Retry | `FAILED` or `NEEDS_REVIEW` → `QUEUED`; clears failure/review and resets retry count. |
| Cancel | Any non-terminal state except `COMPLETED`; removes the torrent but keeps data by default. `deleteFiles=true` additionally deletes known files below the download roots. |
| Resolve | `NEEDS_REVIEW` only; accepts title, year, and/or file index, persists them, and moves to `READY_TO_IMPORT`. |

## 5. Persistence

SQLite is configured with WAL journaling, `busy_timeout=5000`,
`foreign_keys=on`, and a small Hikari pool. The database is a **single-writer**
store; do not share one database file between multiple importer instances.

```mermaid
erDiagram
    JOBS ||--o{ JOB_EVENTS : "has"
    JOBS ||--o{ JOB_FILES : "has"
    JOBS {
        text id PK
        text source
        text source_type
        text source_redacted
        text title_hint
        text resolved_title
        integer resolved_year
        text torrent_hash UK
        text torrent_name
        text status
        real progress
        integer total_bytes
        integer downloaded_bytes
        text download_dir
        text target_path
        text library_path
        text failure_code
        text failure_message
        text review_reason
        integer selected_file_index
        integer retry_count
        text next_attempt_at
        text created_at
        text updated_at
        text completed_at
        integer version
    }
    JOB_EVENTS {
        integer id PK
        text job_id FK
        text from_status
        text to_status
        text reason
        text created_at
    }
    JOB_FILES {
        text job_id FK
        integer file_index
        text path
        integer size
        integer bytes_completed
        integer wanted
        integer video
    }
```

- `source` is stored for RPC resubmission but never returned raw; API/logs use
  `source_redacted` and `torrent_hash`.
- `version` implements optimistic concurrency. A stale update throws
  `JobUpdateConflictException`; schedulers skip and retry on the next tick.
- `torrent_hash` has a partial unique index, so two jobs cannot track the same
  torrent.
- `job_events` is append-only; `job_files` is replaced in one transaction after
  every poll that returns file metadata.
- Flyway is invoked explicitly by `DatabaseMigrator`; `spring.flyway.enabled`
  is false to keep migration ordering deterministic.

## 6. Concurrency and crash recovery

- Spring's scheduler uses four threads; download and import coordinators are
  separate scheduled methods. Capacity is enforced by counting in-flight jobs.
- State changes use optimistic locking, so two schedulers cannot both complete
  the same job silently.
- `RecoveryService` runs at startup after migrations and before the schedulers:
  `SUBMITTING` jobs are returned to `QUEUED`; `IMPORTING` jobs are left in
  place for `ImportCoordinator` to adopt or process.
- A crash during staging leaves only `movies/.media-importer-incoming/<jobId>`,
  which is deleted before the next attempt. The library never sees partial
  files.
- A crash after publish but before commit is detected by `adoptExisting`.
- Import source files are only deleted after the published directory is in
  place, so a failed import can be retried without re-downloading.
- Transmission is the source of truth for download progress. The importer
  re-polls by hash after restart rather than relying on in-memory state.

## 7. Naming rules

Given one selected video, the output is:

```text
movies/
└── Movie Title (Year)/
    ├── Movie Title (Year).mkv
    ├── Movie Title (Year).en.srt
    └── Movie Title (Year).en.forced.srt
```

- Title/year come from the torrent name (falling back to the selected file
  name), unless an explicit title/year is stored. Parenthesised years are
  preferred; otherwise the last plausible year token is used. Common release
  tags (`1080p`, `WEB-DL`, `x265`, `HDR`, audio codecs, ...) are stripped.
- Characters unsafe on Windows/Linux (`<>:"/\|?*`, control characters) are
  removed from the title. Names are NFC-normalised and limited in length.
- Subtitle files are included only when they share the selected video's parent
  directory and their base name starts with the selected video's base name.
  The remaining suffix is preserved if it matches `[a-zA-Z0-9._-]{1,64}`, so
  language and accessibility tags survive (`en`, `en.forced`, `en.sdh`, ...).
- Unsupported video/subtitle extensions are ignored. A title without a year is
  not guessed: the job goes to `NEEDS_REVIEW`.

## 8. Security model

- **Network exposure.** The API binds to `127.0.0.1` by default and Compose
  publishes only the loopback port. There is no authentication; use an SSH
  tunnel or an authenticating reverse proxy for remote access. Transmission RPC
  is not published.
- **Source validation.** Only magnets and HTTP(S) URLs are accepted. The raw
  source is length-limited and control characters are rejected. HTTP is
  optional (`ALLOW_HTTP_TORRENT_URLS`).
- **SSRF guard.** `NetworkGuard` resolves the host and rejects loopback,
  private, link-local, multicast, CGNAT, and reserved addresses. Redirects are
  followed manually, each hop is re-validated, scheme downgrades to HTTP are
  blocked when HTTP is disabled, the redirect count is limited, the body is
  capped (`MAX_TORRENT_BYTES`), and the payload must look like a bencoded
  dictionary.
- **Residual risk.** The JDK `HttpClient` resolves the hostname again when
  connecting, so a DNS-rebinding race is theoretically possible. Keep
  `ALLOW_PRIVATE_TORRENT_HOSTS=false` and only submit trusted sources.
- **Path safety.** Downloads are resolved inside the completed root; absolute
  paths, traversal, and symlinks are rejected. Library targets are resolved
  inside `movies/`, and staged names are checked to remain in the staging
  directory.
- **Secrets.** Passwords are never logged. Redaction covers magnet hashes and
  URL paths/query strings. API responses expose only `source_redacted` and the
  torrent hash.
- **Container hardening.** The importer runs non-root with a read-only root
  filesystem, `no-new-privileges`, dropped capabilities via Compose defaults,
  memory/CPU limits, and bounded JSON logs. `/tmp` is a dedicated `exec` tmpfs
  because `sqlite-jdbc` extracts and loads a native library there.

## 9. Design decisions

| Decision | Rationale |
| --- | --- |
| Transmission JSON-RPC, no CLI | Stable machine-readable API, session handling, and batch polling without shell parsing. |
| SQLite + WAL | Zero external services; adequate for a single host and a handful of jobs. Short transactions keep the write lock brief. |
| Explicit state machine | Makes recovery and the API's `allowedTransitions` predictable; avoids ad-hoc status writes. |
| Copy + verify + atomic rename | A crash, full disk, or short read cannot leave partial files in the library. The cost is temporary double space. |
| Staging under `movies/` | Keeps the final rename on the same filesystem, so it is atomic even when downloads live elsewhere. |
| HTTP torrents fetched in-app | Allows SSRF validation of every redirect and avoids handing an arbitrary URL to Transmission. |
| Offline naming | No external metadata dependency or API keys; missing years require an explicit resolve. |
| NEEDS_REVIEW instead of guessing | Ambiguity is surfaced to the user rather than silently producing a wrong library entry. |
| No public Transmission RPC | Reduces attack surface; all operations go through the importer. |

## 10. Known limits

- One movie per job. Multi-video torrents require an explicit file index.
- The title/year parser is heuristic; unusual release names may need `resolve`.
- The copy-and-verify import temporarily needs free space for a second copy of
  the movie.
- SQLite is single-host. Run one importer per database.
- The database on a bind mount with WAL is fine for this single-container use,
  but do not run the container while editing the database from the host; stop
  the importer first.
- Real BitTorrent connectivity depends on trackers, peers, and the published
  peer port; the importer cannot verify swarm availability.
