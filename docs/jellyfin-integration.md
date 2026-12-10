# Jellyfin integration (optional)

Media Importer can optionally notify Jellyfin after a successful import,
recovery of a published import, or movie deletion. The importer can complete
each operation while Jellyfin is disabled or unavailable.

## Modes

1. **Disabled (default)**: `JELLYFIN_INTEGRATION_ENABLED=false`. No HTTP calls to Jellyfin; status endpoints report the integration as disabled.
2. **Enabled, not configured**: integration enabled but `JELLYFIN_API_KEY` missing. API returns stable errors (`JELLYFIN_NOT_CONFIGURED`) and the dashboard shows a configuration message.
3. **Enabled and configured**: backend calls Jellyfin’s HTTP API using the API key (sent only by the backend via `X-Emby-Token`).

## Configuration

Set these in `.env` (see `.env.example`):

| Variable | Purpose |
| --- | --- |
| `JELLYFIN_INTEGRATION_ENABLED` | Master switch. |
| `JELLYFIN_BASE_URL` | Container/base URL used by the backend (e.g. `http://jellyfin:8096`). |
| `JELLYFIN_PUBLIC_URL` | Browser URL shown in the dashboard (e.g. `http://localhost:8096`). |
| `JELLYFIN_API_KEY` | Jellyfin API key created in Jellyfin **Dashboard → API Keys**. |
| `JELLYFIN_AUTO_SCAN` | When `true`, successful imports and movie deletions schedule a coalesced library refresh. |
| `JELLYFIN_CONNECT_TIMEOUT_SECONDS` / `JELLYFIN_READ_TIMEOUT_SECONDS` | Bounded backend HTTP timeouts for Jellyfin calls. |
| `JELLYFIN_SCAN_DEBOUNCE_SECONDS` | Minimum delay between refresh requests. |
| `JELLYFIN_SCAN_CHECK_INTERVAL_SECONDS` | How often the scheduler checks for a pending scan. |
| `JELLYFIN_MAX_POSTER_BYTES` | Maximum poster download size proxied by the backend. |

## API surface (v1)

All endpoints are served by Media Importer:

| Method | Path | Notes |
| --- | --- | --- |
| GET | `/api/v1/jellyfin/status` | Integration status, reachability, scan state. Always `indexingVerification: "unknown"` when known unknown. |
| POST | `/api/v1/jellyfin/scan` | Requests a coalesced scan (returns `202`). |
| POST | `/api/v1/jellyfin/library/scan` | Alias for `/api/v1/jellyfin/scan`. |
| GET | `/api/v1/jellyfin/library?q=&limit=` | Lists movies from Jellyfin (backend proxies). |
| GET | `/api/v1/jellyfin/libraries` | Lists Jellyfin libraries/drives. |
| GET | `/api/v1/jellyfin/movies/{itemId}` | Details for a single Jellyfin movie item. |
| GET | `/api/v1/jellyfin/sessions` | Active playback sessions (item name, year, type only). |
| GET | `/api/v1/jellyfin/items/{itemId}/poster?width=` | Proxies the primary image (validated 32-hex item ID, size cap, timeouts). |

Error codes are stable: `JELLYFIN_DISABLED`, `JELLYFIN_NOT_CONFIGURED`, `JELLYFIN_UNAUTHORIZED`, `JELLYFIN_TIMEOUT`, `JELLYFIN_UNAVAILABLE`, `JELLYFIN_NOT_FOUND`, `JELLYFIN_INVALID_RESPONSE`.

## Behavior and guarantees

- **Never a hard dependency**: Jellyfin failures/timeouts do not fail imports or job transitions.
- **Scan coalescing**: multiple import events are debounced via `JellyfinScanCoordinator` so Jellyfin is not hammered.
- `ImportCoordinator` and `MovieLibraryService` call `requestAutoScan()` after
  their library changes commit.
- **Indexing verification is unknown**: a successful scan request does not prove Jellyfin indexed a specific title. The API and UI state this explicitly.

## Connecting to an external Jellyfin

If Jellyfin is not part of the Compose project, point `JELLYFIN_BASE_URL` at an
address the **media-importer container** can reach (not the browser’s URL):

- **Same Docker network / another container**: use its service name, for
  example `http://jellyfin:8096`.
- **Jellyfin on the Docker host, Windows/macOS Docker Desktop**:
  `http://host.docker.internal:8096` usually works.
- **Jellyfin on the Docker host, Linux**: add an explicit host mapping to the
  importer service, for example:
  ```yaml
  extra_hosts:
    - "host.docker.internal:host-gateway"
  ```
  then use `http://host.docker.internal:8096`.
- **Another machine**: use its LAN address, for example
  `http://192.168.1.20:8096`.

`JELLYFIN_PUBLIC_URL` is the link shown in the dashboard (for example
`http://localhost:8096` or a LAN address). It is not used for backend calls.

## Security

- The API key is read only by the backend container.
- The dashboard and CLI never receive the key.
- Poster/item responses are filtered to fields needed by the UI; raw Jellyfin admin payloads are not exposed.

## Jellyfin container notes (optional profile)

In the Jellyfin container, configure a Movies library at `/media/movies` and
a Shows library at `/media/shows`. Both are read-only bind mounts. Running
the setup script before upgrading creates the host directory for TV imports.

The Compose `jellyfin` profile runs `jellyfin/jellyfin:10.11.6` (pin updated intentionally in the Phase 2 stack). It mounts:

- Jellyfin config/cache under `data/appdata/jellyfin/*`
- Movies at `/media/movies` **read-only**

Bind address defaults to `127.0.0.1` (`JELLYFIN_BIND_ADDRESS`). Do not publish Jellyfin publicly without proper network controls and authentication strategy (out of scope here).

## Troubleshooting

- **`JELLYFIN_UNAVAILABLE`**: check `JELLYFIN_BASE_URL`, container health, and that the importer can reach the Jellyfin hostname on the Docker network.
- **`JELLYFIN_UNAUTHORIZED`**: regenerate the API key in Jellyfin and update `.env`.
- **Posters missing**: verify movies are visible in Jellyfin and that `JELLYFIN_MAX_POSTER_BYTES` is large enough; transient timeouts return `504` with a Jellyfin error code, other upstream failures return `502`.
