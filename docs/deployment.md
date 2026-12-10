# Deployment guide

This guide covers the supported self-hosted deployments:

- **Windows** with Docker Desktop (AMD64)
- **Raspberry Pi 5** with 64-bit Raspberry Pi OS (ARM64)
- Any Linux host with Docker Engine + Compose v2 (AMD64 or ARM64)

The default Compose stack is the importer plus Transmission. Optional profiles add a web dashboard (`--profile web`) and/or a Jellyfin container (`--profile jellyfin`). You can also keep Jellyfin external; the importer writes a Jellyfin-compatible library.

Optional/Jellyfin-specific behavior is documented in `docs/jellyfin-integration.md` and the dashboard in `docs/frontend.md`.

## 1. Prerequisites

| Requirement | Notes |
| --- | --- |
| Docker Engine 24+ / Docker Desktop | Compose v2 (`docker compose`, not `docker-compose`). |
| 64-bit host | AMD64 or ARM64. Raspberry Pi 5 must run a 64-bit OS (`uname -m` → `aarch64`). |
| 2 GB RAM | Default limits are 512 MB per container. |
| A real disk for media | Do not use the Pi's SD card for a movie library. Use an SSD/NVMe/USB disk. |
| Free space | The import copies the movie into the library, so keep at least one movie's size plus `MIN_FREE_DISK_BYTES` free. |

### Prepare and check a deployment

On Linux, use `bash scripts/setup.sh --web --jellyfin`. On Windows PowerShell,
use `.\scripts\setup.ps1 -Web -Jellyfin`. Omit either profile flag to skip that
service. These commands create missing directories, generate a Transmission
password for a new `.env`, and print the dashboard and Jellyfin addresses.
With `--up` or `-Up`, they also build and run a write probe as the importer
container user before Compose starts. The probe reports if the TV library
filesystem lacks hard-link support.

On Linux, set `MEDIA_ROOT` to a directory **under** your mounted USB or NVMe
filesystem and pass `--mount /your/mountpoint` to check the mount before
creating directories. Mount the disk persistently before Docker starts at boot.
Use a media path such as `/mnt/media-usb/media` that exists only on the mounted
volume. Compose refuses to create a missing host media path. On Windows,
`MEDIA_ROOT` can stay relative or point to a Docker-accessible drive, such as
`D:/media-importer`.

Run the setup command when upgrading an existing deployment so it creates
`shows/` before the Jellyfin container gets its new read-only mount. Create a
Jellyfin Shows library at `/media/shows` after the restart.

Only the API port is published, and only on loopback. Transmission's RPC port
is not published. The BitTorrent peer port (`51413` TCP/UDP) is published.

## 2. Directory layout

From the repository root:

```text
media-importer/
├── .env                     # your deployment settings (not committed)
├── compose.yaml
├── data/
│   ├── media/
│   │   ├── downloads/
│   │   │   ├── incomplete/
│   │   │   └── completed/
│   │   ├── movies/          # Jellyfin Movies library
│   │   └── shows/           # Jellyfin Shows library
│   └── appdata/
│       ├── media-importer/  # SQLite DB
│       ├── transmission/    # Transmission config/state
│       └── jellyfin/        # optional profile: config/ + cache/
└── ...
```

Compose creates the bind-mount parents if needed, but create them explicitly so
you can set ownership before the first start.

### Linux / Raspberry Pi ownership

The importer image runs as `${PUID}:${PGID}` (default `1000:1000`). Transmission
uses the same values. The host directories must be writable by that identity:

```bash
mkdir -p data/media/shows data/media/downloads/incomplete \
         data/media/downloads/completed \
         data/media/movies \
         data/appdata/media-importer \
         data/appdata/transmission

# Only when using the optional Jellyfin profile:
mkdir -p data/appdata/jellyfin/config data/appdata/jellyfin/cache

sudo chown -R 1000:1000 data
```

If your login user is not UID/GID 1000, either set `PUID`/`PGID` in `.env` to
your user's IDs (`id -u`, `id -g`) or keep 1000 and ensure the directories are
owned by 1000. Jellyfin needs read access to `data/media/movies`; the simplest
setup is a shared group or the same `1000:1000` ownership.

The image reuses UID/GID 1000 if it already exists in the base image (Temurin
ships an `ubuntu` user), otherwise it creates an `importer` user. The container
always runs as the numeric `${APP_UID}:${APP_GID}`.

### Windows

Docker Desktop with the WSL 2 backend handles ownership on the Linux side. Create
the directories from PowerShell:

```powershell
New-Item -ItemType Directory -Force `
  data\media\downloads\incomplete, `
  data\media\downloads\completed, `
  data\media\movies, `
  data\media\shows, `
  data\appdata\media-importer, `
  data\appdata\transmission | Out-Null

# Only when using the optional Jellyfin profile:
New-Item -ItemType Directory -Force `
  data\appdata\jellyfin\config, `
  data\appdata\jellyfin\cache | Out-Null
```

Keep the repository on a local NTFS drive (not a network share). SQLite over
SMB/NFS is not supported.

## 3. Configure `.env`

```bash
cp .env.example .env
```

Edit at least these values:

```dotenv
# Required: change the password. The same value is used by Transmission and
# the importer's RPC client.
TRANSMISSION_RPC_USERNAME=media-importer
TRANSMISSION_RPC_PASSWORD=use-a-long-random-password

# Your timezone
TZ=Europe/Dublin

# Host port for the API/UI. Published on 127.0.0.1 only.
APP_PORT=8080

# Host paths (relative to compose.yaml)
MEDIA_ROOT=./data/media
DATA_ROOT=./data/appdata

# Container identity on Linux/Pi
PUID=1000
PGID=1000
```

Common optional changes:

```dotenv
# Queue larger downloads; each active torrent counts against this limit.
MAX_CONCURRENT_DOWNLOADS=2

# Require an explicit POST /jobs/{id}/import for verified jobs.
IMPORT_AUTO_ENABLED=false

# Keep 5 GiB free on the library filesystem before copying.
MIN_FREE_DISK_BYTES=5368709120

# More headroom on a Pi that also runs Jellyfin.
APP_MEMORY_LIMIT=768m
TRANSMISSION_MEMORY_LIMIT=768m

# Change the published peer port if 51413 is taken.
TRANSMISSION_PEER_PORT=51413
```

Optional services:

```dotenv
# Web dashboard (profile web), loopback by default.
WEB_BIND_ADDRESS=127.0.0.1
WEB_PORT=3000
WEB_MEMORY_LIMIT=128m

# Jellyfin container (profile jellyfin), loopback by default.
JELLYFIN_BIND_ADDRESS=127.0.0.1
JELLYFIN_PORT=8096
JELLYFIN_MEMORY_LIMIT=1g

# Backend Jellyfin integration (optional; needs an API key).
JELLYFIN_INTEGRATION_ENABLED=false
JELLYFIN_BASE_URL=http://jellyfin:8096
JELLYFIN_PUBLIC_URL=http://localhost:8096
JELLYFIN_API_KEY=
JELLYFIN_AUTO_SCAN=true
```

Only enable the backend integration after creating an API key in Jellyfin. See
`docs/jellyfin-integration.md`.

Do not expose `9091`. If you change `TRANSMISSION_RPC_USERNAME` or
`TRANSMISSION_RPC_PASSWORD`, keep both services in sync; Compose passes the same
values to both.

PowerShell note: environment variables set with `$env:NAME = ...` do **not**
persist to later `docker compose` calls. Edit `.env` or pass `--env-file`.

## 4. Start the stack

```bash
docker compose up -d --build
docker compose ps
```

Optional profiles:

```bash
docker compose --profile web up -d --build
docker compose --profile jellyfin up -d --build
docker compose --profile web --profile jellyfin up -d --build
```

Disable an optional service by recreating without its profile (for example
`docker compose up -d`), or stop it with
`docker compose --profile web stop web`. Volumes under `data/` are retained.
On Windows PowerShell the same commands work in the repository directory.

Expected state: both containers `running`, and both become `healthy` within the
start period (the importer allows up to 60 seconds).

Verify:

```bash
curl -fsS http://127.0.0.1:8080/actuator/health
curl -fsS http://127.0.0.1:8080/api/v1/status
```

`/api/v1/status` should report `"status":"UP"` and
`"transmission":{"connected":true,...}` with the expected version and
`downloadDir`/`incompleteDir` values. If Transmission is not ready yet, the app
still starts and reports `DEGRADED`; the scheduler retries.

Open Swagger UI at `http://127.0.0.1:8080/swagger-ui.html`.

### First API smoke test

```bash
curl -sS http://127.0.0.1:8080/api/v1/status

curl -sS -X POST http://127.0.0.1:8080/api/v1/jobs \
  -H 'Content-Type: application/json' \
  -d '{"source":"magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567","title":"Test Movie","year":2024}'

curl -sS http://127.0.0.1:8080/api/v1/jobs
```

Creating a job only queues it. Without a real torrent it will eventually fail or
need review; use a legitimate torrent for a real download.

## 5. Raspberry Pi 5 specifics

### 5.1 64-bit OS and Docker

```bash
uname -m                     # must print aarch64
cat /etc/os-release          # 64-bit Raspberry Pi OS / Debian
```

Install Docker Engine + Compose plugin using Docker's official instructions for
Debian, or:

```bash
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker "$USER"
newgrp docker
docker version
docker compose version
```

### 5.2 Build natively on the Pi

The `Dockerfile` uses multi-arch `eclipse-temurin:25-*` base images, and
`sqlite-jdbc` ships a `Linux/aarch64` native library. Building on the Pi
produces an ARM64 image directly:

```bash
docker compose build
docker compose up -d
```

A Pi 5 build is CPU-heavy but works. If memory is tight, stop other services
during the build, or build on a more powerful ARM64 machine and copy the image
with `docker save` / `docker load`.

### 5.3 Cross-building ARM64 elsewhere

On an AMD64 machine with QEMU/binfmt support:

```bash
docker buildx build --platform linux/arm64 -t media-importer:arm64 --load .
```

Building does not prove the image runs on ARM64; if your host cannot execute
ARM64 binaries, test the image on the Pi or an ARM64 VM. The project's own
verification used an AMD64 host and could not execute an ARM64 container.

### 5.4 Storage and power

- Put `data/` on the SSD/NVMe/USB disk, not the SD card.
- Use a powered USB enclosure or a proper SSD HAT; avoid undervoltage.
- Keep the downloads and movies directories on the same physical disk when
  possible. They may be on different filesystems; staging still lives under
  `movies/`, but the copy cost and free-space requirements remain.
- Set `MIN_FREE_DISK_BYTES` high enough to avoid filling the disk during a
  copy-and-verify import.

## 6. Jellyfin integration

Jellyfin can run on the host, in another container, or on another machine as
long as it can read the library. You can also start the optional container with
`docker compose --profile jellyfin up -d --build`; it mounts `data/media/movies`
read-only and binds to loopback by default. See `docs/jellyfin-integration.md`
for API-key configuration and scan behavior.

For a host install, another container, or another machine:

| Jellyfin deployment | Library path to add |
| --- | --- |
| Host install on the same machine | `/path/to/media-importer/data/media/movies` |
| Container on the same Docker host | Mount `/path/to/media-importer/data/media/movies` into the Jellyfin container, then add that container path. |
| Another machine | Share the movies directory read-only (NFS/SMB) and add the mount. |

Add a **Movies** library pointing at `movies/` and a **Shows** library pointing
at `shows/` when you import TV. The importer does not write
Jellyfin metadata, images, or NFO files. Jellyfin performs its own scan and
metadata lookup. Avoid pointing Jellyfin at `downloads/`; only `movies/` is a
stable library.

If Jellyfin cannot see new files, trigger a library scan or enable real-time
monitoring. File permissions must allow the Jellyfin user to read the movie
files and traverse the directories.

## 7. Optional web dashboard

The dashboard is a static Astro/React app served by Nginx. Enable it with:

```bash
docker compose --profile web up -d --build
```

It listens on `127.0.0.1:${WEB_PORT}` (default `3000`) and proxies `/api/*` to
`media-importer` over the Docker network. The browser never receives Jellyfin or
Transmission credentials. As with the API, there is no dashboard authentication
yet; keep it on loopback or a trusted network.

See `docs/frontend.md` for UI development, tests, and environment variables.

## 8. Remote access

The API and dashboard have no authentication. Do not publish them beyond loopback.

SSH tunnel from your workstation:

```bash
ssh -L 8080:127.0.0.1:8080 pi@raspberrypi.local
```

Then use `http://127.0.0.1:8080` locally, including Swagger UI. If you must
expose it through a reverse proxy, terminate TLS and add authentication at the
proxy; do not forward the port directly.

## 9. Operations

### Logs

```bash
docker compose logs -f media-importer
docker compose logs -f transmission
```

Compose limits logs to 3 × 10 MB per container. Set `LOG_LEVEL=DEBUG` only
temporarily; debug logs are noisy and may include more operational detail.

### Status and health

```bash
curl -fsS http://127.0.0.1:8080/actuator/health
curl -fsS http://127.0.0.1:8080/api/v1/status
./cli/media-importer health
./cli/media-importer list --status NEEDS_REVIEW
```

### Pause / stop / upgrade

```bash
docker compose stop media-importer
docker compose up -d --build media-importer
```

The database migrates automatically on startup. Stop the importer before
copying or editing the database from the host. Never edit the DB while the
container is running; WAL writes from two processes have caused index
corruption in testing.

### Backup

Stop the importer, then copy the state and media:

```bash
docker compose stop media-importer
cp -a data/appdata/media-importer "backup-media-importer-$(date +%F)"
cp -a .env "backup-env-$(date +%F)"
# Media backup is separate; use your normal backup tool for data/media.
docker compose start media-importer
```

Back up `data/appdata/transmission` if you want to preserve torrent session
state. A database backup must include the SQLite file; if you copy it while the
container is running, also copy `-wal` and `-shm` consistently, or simply stop
the container first.

### Restore

```bash
docker compose stop media-importer
rm -rf data/appdata/media-importer
cp -a backup-media-importer-YYYY-MM-DD data/appdata/media-importer
docker compose start media-importer
```

Restore media separately. Keep the matching `.env` so RPC credentials and paths
line up.

### Upgrade

```bash
docker compose stop media-importer
cp -a data/appdata/media-importer "backup-before-upgrade-$(date +%F)"
docker compose build --pull
docker compose up -d
docker compose ps
```

If a new release fails, restore the backup and the previous image. Schema
migrations are forward-only; do not run an older image against a newer schema
without a database restore.

## 10. Resource tuning

| Setting | Default | Guidance |
| --- | --- | --- |
| `APP_MEMORY_LIMIT` | `512m` | The JVM uses `-XX:MaxRAMPercentage=50`, so about 256 MB heap. Raise to `768m`/`1g` for very large libraries or busy scheduling. |
| `TRANSMISSION_MEMORY_LIMIT` | `512m` | Raise for many active torrents or large piece caches. |
| `MAX_CONCURRENT_DOWNLOADS` | `2` | More concurrency increases disk and network load; the Pi handles a few torrents fine. |
| `MAX_CONCURRENT_IMPORTS` | `1` | Keep at 1 on a Pi to avoid competing large copies. |
| `DOWNLOAD_POLL_INTERVAL_SECONDS` | `15` | Lower values increase RPC/log traffic; 10–30s is reasonable. |
| `MIN_FREE_DISK_BYTES` | `1 GiB` | Increase to at least the size of your largest movie. |
| `cpus` (Compose) | `1.0` | Raise only if the host has spare cores and imports are slow. |

Do not lower the JVM stack (`-Xss512k`) or remove `--enable-native-access`;
those are deliberate settings for the constrained runtime.

## 11. Troubleshooting

### Container restarts or is unhealthy

```bash
docker compose ps
docker compose logs --tail=200 media-importer
docker inspect --format '{{json .State.Health}}' media-importer
```

- `failed to map segment from shared object` / SQLite native library errors:
  `/tmp` is mounted `noexec`. This project's Compose file uses
  `/tmp:size=64m,exec,mode=1777`; do not remove `exec`.
- Health check fails but logs look fine: the start period is 60s. Wait, then
  check `/actuator/health` from inside the container.
- `read-only file system`: a path other than `/tmp` is being written. The
  importer writes only `/data` and `/media`, which are mounted volumes.

### Transmission authentication / connection errors

- Confirm `TRANSMISSION_RPC_USERNAME` and `TRANSMISSION_RPC_PASSWORD` are the
  same for both services in `.env`, then recreate both:
  `docker compose up -d --force-recreate`.
- Do not set a custom `TRANSMISSION_RPC_URL` unless you know the service name.
  The default is `http://transmission:9091/transmission/rpc`.
- `HOST_WHITELIST` must include `transmission,localhost,127.0.0.1`. It is set in
  `compose.yaml`; if you override it, RPC calls from the app will be rejected.
- Check `/api/v1/status` for the Transmission error message and version.

### API not reachable from another machine

Expected. The port is published as `127.0.0.1:${APP_PORT}:8080`. Use an SSH
tunnel or an authenticating reverse proxy. Do not change the bind to `0.0.0.0`
on an untrusted network.

### Permission denied on `data/`

```bash
ls -ln data
sudo chown -R 1000:1000 data
```

Then confirm `PUID`/`PGID` match. On Windows, keep the repo on a local NTFS
drive and avoid network shares for `data/`.

### Startup fails with overlapping media directories

`MediaDirectoryInitializer` requires `INCOMPLETE_DOWNLOAD_DIR`,
`COMPLETED_DOWNLOAD_DIR`, and `MOVIES_DIR` to be different paths. The movies
directory must not contain, or be contained by, the completed downloads
directory. Use the default `/media/downloads/...` and `/media/movies` layout, or
choose three non-overlapping paths.

### Database locked / corrupted index

- Stop the container before running `sqlite3` or scripts against the DB.
- Do not run two importer containers against one database.
- Do not place SQLite on SMB/NFS.
- Restore the most recent backup if corruption is confirmed.

### Disk full during import

Imports need free space for a full second copy plus `MIN_FREE_DISK_BYTES`. The
job fails safely (`IMPORT_IO` or `NEEDS_REVIEW`) without publishing partial
files. Free space, then `retry` or `resolve`.

### A job is stuck in `NEEDS_REVIEW`

Read the reason:

```bash
./cli/media-importer status <job-id>
```

Common causes: missing year, multiple videos in the torrent, an existing
library folder, a stopped torrent, or a changed/missing file. Use `resolve` with
a title, year, and/or file index, then `import` (or wait for auto-import).

### Torrent URL is rejected as private/reserved

`NetworkGuard` blocks loopback and LAN addresses by default. This is intended.
Only set `ALLOW_PRIVATE_TORRENT_HOSTS=true` if every submitted URL is trusted
and you accept the SSRF risk.

### Peer connections are poor

- Confirm `51413/tcp` and `51413/udp` are reachable (firewall/router).
- Check Transmission's port test in its web UI.
- Some networks block BitTorrent; the importer cannot fix that.

### Pi build is very slow or runs out of memory

Build on a larger ARM64 machine and transfer the image, or add swap temporarily.
Do not run the build inside the 512 MB runtime limit.
