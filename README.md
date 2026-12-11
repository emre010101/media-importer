# media-importer

Self-hosted movie and TV importer with a personal viewing catalog. Give it a magnet link or an HTTP(S)
`.torrent` URL; it submits the torrent to Transmission over JSON-RPC, watches
the download, verifies it, and publishes a clean movie folder into your
Jellyfin library. The core stack is two Docker services: **media-importer** and
**Transmission**. Jellyfin and an optional **web dashboard** (Nginx + static Astro/React app) can be enabled with Compose profiles. Jellyfin can be run as an optional third service or used as an existing external server.

- Java 25 / Spring Boot 4.2, Maven Wrapper, SQLite (WAL), Flyway, Actuator,
  OpenAPI/Swagger.
- Optional frontend: Astro (static), React islands, TypeScript, Tailwind, served by Nginx (no Node.js in production).
- No PostgreSQL, Redis, Kafka, message broker, or native image.
- Works on Linux ARM64 (Raspberry Pi 5) and AMD64 (Windows Docker Desktop,
  Linux servers) with the same `compose.yaml`.
- The API exposes a redacted torrent source and its hash. SQLite retains the
  original source for re-download.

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
  `.en.sdh`, ...). The import planner infers names offline and requires a movie year.
- **Review workflow** for ambiguous files, missing years, conflicts, or
  external changes; resolve title/year/file index and re-import.
- **Versioned API** under `/api/v1`, pagination/filtering, structured errors,
  health/status endpoints, and redacted source values.
- **Optional Jellyfin integration**: backend-only API key, bounded timeouts,
  coalesced library refreshes after imports, safe library summary and poster
  proxy. Jellyfin failures never fail an import; indexing is reported as
  unknown rather than assumed.
- **Optional web dashboard**: static Astro + React + Tailwind UI served by
  Nginx, same-origin `/api` proxy, no Node.js runtime, no direct Transmission
  or Jellyfin credentials in the browser.
- **CLI** in Bash and PowerShell with JSON output.
- **Movie deletion and re-download** through the dashboard, CLI, or API. Saved
  torrent sources stay available after the imported files are removed.
- **TV episode imports** place individual episodes and labeled season packs in
  a separate Jellyfin Shows library.
- **Personal Catalog** logs movies and TV shows with watched status, viewing
  history, favourites, a watchlist, personal ratings, and private notes.
- **On-demand Discover and torrent search** use optional TMDB, OMDb, and
  Prowlarr connections. A selected release enters the regular Transmission queue.
- **Recovery** after restart for interrupted submissions and imports, plus
  detection of duplicate jobs and interrupted deletions.

## Architecture

```mermaid
flowchart LR
    CLI["CLI<br/>Bash / PowerShell"] -->|"JSON over HTTP"| API["media-importer<br/>Spring Boot 4.2 / Java 25"]
    WEB["Web dashboard<br/>(optional)"] -->|"/api proxy"| API
    API --> DB[("SQLite<br/>jobs, events, files")]
    API --> SCHED["Coordinators<br/>download / verify / import"]
    SCHED <-->|"JSON-RPC 2.0<br/>session_get / torrent_add / torrent_get"| TR["Transmission 4.1"]
    SCHED -->|"optional API calls"| JF["Jellyfin<br/>(external or profile)"]
    TR --> DL[("downloads/<br/>incomplete + completed")]
    SCHED -->|"copy + SHA-256 +<br/>atomic rename"| LIB[("movies/<br/>Jellyfin library")]
    LIB --> JF
```

The importer and Transmission containers mount the same media root; the
optional Jellyfin profile mounts `movies` read-only:

```text
<MEDIA_ROOT>/
├── downloads/incomplete   # Transmission incomplete dir
├── downloads/completed    # Transmission completed dir
├── movies                 # Jellyfin Movies library
└── shows                  # Jellyfin Shows library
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

Run the setup command from the repo on first install or before upgrading to
TV support. It prepares the configured storage and preserves an existing
`.env`. Add `--up` on Linux or `-Up` on Windows to build, test that the importer
can write to the mounts, and start Compose.

```bash
bash scripts/setup.sh --web --jellyfin --up
```

```powershell
.\scripts\setup.ps1 -Web -Jellyfin -Up
```

For a Linux media path on a separate filesystem, set `MEDIA_ROOT` to a
directory on it in `.env`, and pass its mount point to `--mount`. For example,
`bash scripts/setup.sh --mount /mnt/media-usb --web --jellyfin --up`. The same
option works for USB and NVMe. The default `./data/media` works with local
storage on Linux and Windows.

Requirements: Docker Engine 24+ with Compose v2 (Docker Desktop on Windows),
and a 64-bit host. Two GB of RAM is enough for the default 512 MB container
limits.

```bash
cp .env.example .env
# Edit .env: at minimum change TRANSMISSION_RPC_PASSWORD and TZ.

mkdir -p data/media/shows data/media/downloads/incomplete \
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
.\scripts\setup.ps1 -Up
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

## Personal Catalog and Discover

Open **Catalog** in the web dashboard. Choose **Add manually** to log a title
with its type and optional year, or save a metadata result from **Discover**.
**Mark watched** records a viewing in one click. Use **Add viewing** to record
a date, location or service, or a rewatch. The journal form accepts a rating
from 0 to 10. Clear the rating field or notes and save to remove them.

The startup migration links completed imports using their recorded library
paths. It groups TV seasons in the same show folder. Catalog details list
current local availability, file versions, and linked jobs. Use **Link
metadata** to select a verified match for an imported or manually added title.
Review **Possible matches** before linking downloads across catalog entries.
File deletion and Transmission cleanup preserve the journal, job history,
and reusable sources. If a link expires, **Find torrents** can locate a new one.

**Discover** supports title searches and filter-only browsing. Clear the title
field for filter-only browsing. The editable defaults are 2020 onward and 7.0+.
IMDb mode verifies up to five candidates per page through OMDb and applies
the requested score and vote thresholds to IMDb data. Use **Next** to check
additional candidates, including when a filtered page is empty. **Hide watched**
uses the verified TMDB identity of titles in your catalog.

### Configure providers

Set the optional values in the importer's `.env`. Manual catalog logging
and the core downloader work with all three providers disabled.

| Variable | Purpose |
| --- | --- |
| `TMDB_READ_TOKEN` | TMDB API Read Access Token from your account API settings. Enables Discover and catalog metadata matches. |
| `TMDB_TIMEOUT` | Metadata and poster request deadline, default `3s`. |
| `OMDB_API_KEY` | Optional OMDb key for verified IMDb scores and vote counts. |
| `OMDB_TIMEOUT` | OMDb request deadline, default `2s`. |
| `PROWLARR_BASE_URL` | Base URL reachable from the importer, including any configured URL prefix. Include the scheme and omit `/api/v1`. |
| `PROWLARR_API_KEY` | API key under Prowlarr **Settings → General**. |
| `PROWLARR_TIMEOUT` | Prowlarr request deadline, default `12s`. |
| `PROWLARR_INDEXER_IDS` | Optional comma-separated numeric IDs of torrent indexers to query. Blank selects all eligible torrent indexers. |

Use your own keys. Provider data is attributed in dashboard **Settings →
Credits**. The personal catalog saves selected metadata snapshots and
poster references for local use. Review your provider terms before reuse
or redistribution. [TMDB API and attribution](https://developer.themoviedb.org/docs/faq)
· [OMDb key and licence](https://www.omdbapi.com/apikey.aspx)
· [Prowlarr API](https://prowlarr.com/docs/api/)

For an existing Prowlarr install, provide its URL and key and enable interactive
search on at least one torrent indexer. To run it beside this stack, start the
importer first, then attach Prowlarr to the same Docker network. This command
works in PowerShell and Bash with Docker in Linux-container mode.

```text
docker run -d --name prowlarr --network media-importer_default -p 127.0.0.1:9696:9696 -v media-importer-prowlarr:/config --restart unless-stopped lscr.io/linuxserver/prowlarr:latest
```

Open `http://127.0.0.1:9696` on the Docker host. For a remote Pi use an SSH
forward to port 9696. In the importer's `.env`, set
`PROWLARR_BASE_URL=http://prowlarr:9696` and the Prowlarr API key. Replace the
network name if you use a custom Compose project name. If the stack network is
recreated, reconnect the standalone Prowlarr container to it.

**Find torrents** lists releases and shows unknown values where the indexer
omits fields. If the structured search returns no releases, the importer
retries in the same category with the title and year as keywords, then with the
title alone if needed. Check the release name before choosing **Queue release**. TV search
offers labelled single episodes and single-season releases. Actual files still
go through the TV planner and may require review. Keep Prowlarr's configuration
volume when migrating hosts so its protected download links can still be resolved.
An indexer can expire a saved link at any time.

### Test on Windows and update the Raspberry Pi

On Windows, start Docker Desktop and build from PowerShell in your checkout.

```powershell
.\scripts\setup.ps1 -Web -Jellyfin -Up
Invoke-RestMethod http://127.0.0.1:3000/api/v1/catalog/capabilities
```

Open `http://127.0.0.1:3000`. Add a title manually, mark it watched, and log a
rewatch to test the journal without provider keys. Restart the stack to check
that your catalog persists. To apply new provider settings after editing
`.env`, run `docker compose --profile web up -d media-importer`.

On an existing Pi checkout, update the code and run the setup script using the
same `.env` and persisted app data.

```bash
cd ~/media-importer
git pull --ff-only
bash scripts/setup.sh --web --jellyfin --up
```

For media on a separate filesystem, add `--mount /mnt/media-usb`, or substitute
your NVMe mount point. Use the command as shown for local storage. Open the web
dashboard using the Pi's configured bind address or an SSH forward. Protect
the SQLite app data in your backups because it includes the journal and saved
sources. The dashboard shares the existing access boundary for that host.

## Delete an imported movie and download it again

In the dashboard, open **Library → Imported movies**, find the movie, and
confirm **Delete movie**. The importer permanently deletes the video and its
imported subtitles. The completed job and its original magnet link or torrent
URL stay in SQLite. In **Library → Saved torrents**, select **Download again**
to queue a new job. These views work with Jellyfin disabled. When Jellyfin
auto-scan is enabled, deleting a movie also queues a library refresh.

The importer refuses deletion if it cannot verify the movie folder or if the
folder contains files outside the recorded import, such as manually added
posters. Move those extra files elsewhere before retrying. An interrupted
deletion can be finished by running the same command again.

If multiple completed imports point to the same movie file, the dashboard
shows **Delete both** or **Delete all imports** before deleting it. The video
is removed once and every confirmed source stays in Saved torrents. In the
CLI, confirm the number of matching imports with `--expected-jobs N` in Bash
or `-ExpectedJobs N` in PowerShell.

Set `job_id` or `$jobId` to the completed job ID returned by the first command.

```bash
./cli/media-importer list --movie-deleted false
./cli/media-importer delete-movie "$job_id" --yes
./cli/media-importer list --movie-deleted true
./cli/media-importer redownload "$job_id"
```

```powershell
.\cli\media-importer.ps1 list -MovieDeleted false
.\cli\media-importer.ps1 delete-movie $jobId -Yes
.\cli\media-importer.ps1 list -MovieDeleted true
.\cli\media-importer.ps1 redownload $jobId
```

A new download needs the original torrent to be available. A saved URL is
fetched again and may have expired. Magnet re-downloads also reuse the selected
file index when the previous import used one.

## Import TV episodes

Add a **Shows** library in Jellyfin at `/media/shows` and keep the Movies library
at `/media/movies`. In the dashboard, open **Library → Shows → Add TV download**
or select **TV episodes** in the Downloads form. Finished TV imports appear
under **Library → Shows**. The CLI accepts `--type tv` in Bash or `-Type tv`
in PowerShell. The API accepts `"mediaType":"TV"` on job creation. Existing
jobs and requests without a media type use `MOVIE`.

TV filenames need an episode ID such as `S01E01`. A torrent can contain several
separately labeled episodes of one show. Supply the series title or year when
you want to control the folder name. Use consistent overrides across downloads
for the same show. For example, a TV import can create
`shows/Example Show (2024)/Season 01/Example Show (2024) S01E01.mkv` and matching
subtitles. [Jellyfin naming and folder structure](https://jellyfin.org/docs/general/server/media/shows/)

The TV filesystem must support hard links within `shows/` so verified files
can appear without overwriting existing episodes. Ambiguous names, duplicate
episode IDs, and files that combine multiple episodes require review. The
dashboard’s delete and saved-torrent actions apply to movie imports.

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
| `POST` | `/api/v1/jobs` | Queue a magnet or HTTP(S) `.torrent` URL. Optional `mediaType` is `MOVIE` or `TV`. Returns `202` and `Location`. |
| `GET` | `/api/v1/jobs` | List jobs. Filter by comma-separated `status`, `mediaType`, search `q`, or `movieDeleted=true\|false` for movie imports. Pagination uses `page` (0-based) and `size` (1–100). |
| `GET` | `/api/v1/jobs/{id}` | Job details, including `allowedTransitions` and nullable `movieDeletedAt`. |
| `GET` | `/api/v1/jobs/{id}/events` | Persisted job history, including movie deletion. |
| `GET` | `/api/v1/jobs/{id}/files` | Torrent file list with wanted/video flags. |
| `GET` | `/api/v1/jobs/{id}/movie` | Preview the IDs of completed imports that share a movie file. |
| `DELETE` | `/api/v1/jobs/{id}/movie` | Delete the file once and mark the confirmed jobs deleted. Supply `expectedJobs` for a shared file. Defaults to one. |
| `POST` | `/api/v1/jobs/{id}/redownload` | Queue a new job from a deleted movie's saved source. Returns `202` and a new `Location`. |
| `POST` | `/api/v1/jobs/{id}/pause` | Pause a queued/downloading job. |
| `POST` | `/api/v1/jobs/{id}/resume` | Resume a paused job. |
| `POST` | `/api/v1/jobs/{id}/retry` | Retry a `FAILED` or `NEEDS_REVIEW` job. |
| `POST` | `/api/v1/jobs/{id}/cancel?deleteFiles=false` | Cancel; files are kept unless `deleteFiles=true`. |
| `POST` | `/api/v1/jobs/{id}/resolve` | Resolve `NEEDS_REVIEW` with `title`, `year`, `fileIndex`. |
| `POST` | `/api/v1/jobs/{id}/import` | Explicitly import a `READY_TO_IMPORT` job (needed when auto-import is disabled). |
| `GET` | `/api/v1/status` | App/Transmission/storage/job summary. |
| `GET`, `POST` | `/api/v1/catalog` | Page through catalog summaries or add a manual title. |
| `GET` | `/api/v1/catalog/{id}` | Catalog metadata, journal, matches, files, and linked downloads. |
| `POST` | `/api/v1/catalog/from-metadata` | Save verified metadata and optionally attach or mark watched. |
| `PUT` | `/api/v1/catalog/{id}/journal` | Save watched, favourite, watchlist, personal rating, and notes. |
| `POST` | `/api/v1/catalog/{id}/watched`, `/api/v1/catalog/{id}/viewings` | Mark watched or record another viewing. |
| `GET` | `/api/v1/catalog/capabilities`, `/api/v1/discover` | Configured providers and filtered discovery results. |
| `GET` | `/api/v1/catalog/{id}/torrents`, `/api/v1/discover/{type}/{id}/torrents` | List Prowlarr releases with temporary selection IDs. |
| `POST` | `/api/v1/catalog/torrent-selections/{id}/queue` | Queue the chosen release through Transmission. |
| `GET` | `/api/v1/jellyfin/status` | Optional Jellyfin integration status (never fails import pipeline). |
| `POST` | `/api/v1/jellyfin/scan` | Request a coalesced Jellyfin library refresh (`202`). |
| `POST` | `/api/v1/jellyfin/library/scan` | Alias for `/api/v1/jellyfin/scan`. |
| `GET` | `/api/v1/jellyfin/library?q=&limit=` | List movies through the backend (poster URLs point back to this API). |
| `GET` | `/api/v1/jellyfin/libraries` | List Jellyfin libraries/drives. |
| `GET` | `/api/v1/jellyfin/movies/{itemId}` | Details for a single Jellyfin movie item. |
| `GET` | `/api/v1/jellyfin/sessions` | Active Jellyfin playback sessions. |
| `GET` | `/api/v1/jellyfin/items/{itemId}/poster` | Backend-proxied poster image (validated ID + size cap). |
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
| `JELLYFIN_INTEGRATION_ENABLED` | `false` | Enable optional Jellyfin API integration. |
| `JELLYFIN_BASE_URL` | `http://jellyfin:8096` | Backend-to-Jellyfin URL (Docker network for the profile). |
| `JELLYFIN_PUBLIC_URL` | `http://localhost:8096` | URL shown as a link in the dashboard. |
| `JELLYFIN_API_KEY` | unset | Jellyfin API key (backend only). Required when integration is enabled. |
| `JELLYFIN_AUTO_SCAN` | `true` | Refresh Jellyfin after successful imports and movie deletions. |
| `JELLYFIN_SCAN_DEBOUNCE_SECONDS` | `30` | Coalescing window for scan requests. |
| `JELLYFIN_SCAN_CHECK_INTERVAL_SECONDS` | `5` | Scheduler check interval for pending scans. |
| `JELLYFIN_MAX_POSTER_BYTES` | `5242880` | Maximum poster size proxied by the backend. |
| `WEB_PORT` | `3000` | Host port for the optional web profile. |
| `WEB_BIND_ADDRESS` | `127.0.0.1` | Bind address for the web dashboard. |
| `WEB_MEMORY_LIMIT` | `128m` | Web container memory limit. |
| `JELLYFIN_PORT` | `8096` | Host port for the optional Jellyfin container. |
| `JELLYFIN_BIND_ADDRESS` | `127.0.0.1` | Bind address for the Jellyfin container. |
| `JELLYFIN_CONFIG_DIR` / `JELLYFIN_CACHE_DIR` | `./data/appdata/jellyfin/...` | Host paths for Jellyfin config and cache. |
| `JELLYFIN_MEMORY_LIMIT` | `1g` | Jellyfin container memory limit. |
| `TORRENT_MAX_REDIRECTS` | `5` | Maximum manually validated redirects. |
| `ALLOW_HTTP_TORRENT_URLS` | `true` | Allow plain HTTP `.torrent` URLs (HTTPS is recommended). |
| `ALLOW_PRIVATE_TORRENT_HOSTS` | `false` | Allow LAN/private addresses for torrent URLs; leave off unless you trust every source. |
| `PUID` / `PGID` | `1000` | Container identity; should own the host `data/` tree on Linux. |
| `TRANSMISSION_PEER_PORT` | `51413` | Published BitTorrent peer port (TCP/UDP). |
| `APP_MEMORY_LIMIT` | `512m` | Importer container memory limit. |
| `TRANSMISSION_MEMORY_LIMIT` | `512m` | Transmission container memory limit. |
| `SCHEDULER_ENABLED` | `true` | Disable background scheduling for special/maintenance runs. |

See `docs/frontend.md` and `docs/jellyfin-integration.md` for the optional
profiles and their behavior.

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
- After a crash between publish and the database commit, recovery checks the
  folder's importer ownership marker and the verified video size before
  completing the job.
- Source downloads are deleted only after a successful publish. Cancellation
  keeps files by default; destructive cleanup is opt-in and cannot delete the
  configured roots themselves.
- The copy-and-verify design temporarily needs free space for a second copy of
  the movie in the library filesystem.

## Security model

- API access is localhost-only by default. Compose publishes the API on
  `127.0.0.1:${APP_PORT}:8080`; Transmission RPC is not published at all.
- The API has no authentication: expose it only through an SSH tunnel or a
  reverse proxy that adds authentication and TLS.
- Torrent URLs are fetched by the application with manual redirect validation,
  scheme checks, size limits, and a DNS-based private/reserved address guard.
  The DNS guard reduces but cannot completely eliminate DNS-rebinding races
  (`HttpClient` re-resolves the name); keep `ALLOW_PRIVATE_TORRENT_HOSTS=false`
  and only submit sources you trust.
- SQLite keeps the original source for resubmission. API responses and logs
  use redacted values such as `magnet:?xt=urn:btih:<hash>` and
  `https://host/<redacted>`.
- Containers run non-root with a read-only root filesystem (the importer), a
  dedicated exec-capable `/tmp` tmpfs for the SQLite native library, dropped
  privileges via `no-new-privileges`, and resource/log limits.
- Transmission is reachable only on the private Compose network, with a host
  whitelist limited to `transmission,localhost,127.0.0.1`.
- The optional `web` and `jellyfin` containers bind to `127.0.0.1` by default.
  The dashboard is a static Nginx image with no credentials or server runtime;
  it proxies only same-origin `/api/*`. The Jellyfin API key stays on the
  backend and is never returned to the dashboard or CLI. The poster endpoint
  validates item IDs and caps image bytes.

## Tests and verification

The movie-library update passed all 87 backend tests and packaged successfully
with `mvn verify` in the Java 25 Docker image. The frontend passed 17 unit tests,
2 Chromium tests, and the static build. `npm audit` reported zero vulnerabilities
after the Astro and Vitest updates. Bash and PowerShell smoke checks verified
confirmation, request routes, and search encoding with mocked HTTP calls.
Compose configuration validated for the default stack and each optional profile.

Earlier deployment drills in this workspace recorded the following results.

- `mvn test` inside `maven:3.10.2-eclipse-temurin-25-noble`: **81 tests, 0
  failures, 0 errors** (state machine, naming/subtitles, path safety, redaction,
  SQLite/Flyway repositories, media planning, file import/staging/conflict
  handling, SSRF guard, torrent fetching/redirects, WireMock Transmission RPC
  including stop confirmation, completion detection, magnet metadata timeout,
  active-only torrent hash uniqueness, and WireMock Jellyfin client/scan
  integration).
- `cd web && npm run test` (Vitest + Testing Library in `node:22-alpine`):
  **17 tests, 0 failures**. `npm run build` (`astro check` + static build):
  success.
- `cd web && npm run test:e2e` in `mcr.microsoft.com/playwright:v1.65.2-noble`:
  **1 Playwright smoke test, 0 failures** (build + mocked API navigation/add
  flow, no live backend needed).
- `docker compose config`, `docker compose --profile web config`, and
  `docker compose --profile jellyfin config`: valid (services resolve as
  expected). Backend and web images built successfully.
- `docker compose --profile web up -d`: `media-importer` and
  `media-importer-web` healthy. `http://127.0.0.1:3000/healthz` returned `ok`;
  the Nginx `/api` proxy returned `/api/v1/status` `UP` with Transmission
  connected and `/api/v1/jellyfin/status` `DISABLED` / `indexing=unknown`.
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
was available in the test environment), a live Jellyfin 10.11 instance or the
`jellyfin` Compose profile (Jellyfin calls are covered by WireMock; the profile
config validates but the container was not started), a full ARM64 image build or
ARM64 runtime (Docker Desktop lacks ARM64 binfmt execution on this AMD64 host;
the multi-arch base images and the Linux/aarch64 SQLite native library were
verified instead), and Raspberry Pi 5 runtime resource measurements. See
[docs/e2e.md](docs/e2e.md) for a real-torrent walkthrough and failure drills.

## Documentation

- [docs/architecture.md](docs/architecture.md) — components, state machine,
  persistence, concurrency, recovery, design decisions.
- [docs/deployment.md](docs/deployment.md) — Windows and Raspberry Pi 5
  deployment, permissions, backups, upgrades, troubleshooting.
- [docs/frontend.md](docs/frontend.md) — optional dashboard architecture,
  development, tests, and limits.
- [docs/jellyfin-integration.md](docs/jellyfin-integration.md) — optional
  Jellyfin client, scan coalescing, API key handling, and errors.
- [docs/future-homelab-integration.md](docs/future-homelab-integration.md) —
  explicit non-goals and plausible next steps.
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
- Jellyfin remains optional: either an external server or the `jellyfin`
  Compose profile. The importer only writes a Jellyfin-compatible folder
  structure; it never manages Jellyfin metadata.
- The web dashboard enforces no authentication of its own; keep it on loopback
  or behind a trusted reverse proxy until central auth exists.
