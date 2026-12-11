# Frontend dashboard (optional `web` profile)

The optional web dashboard is a **static** Astro + React app served by **Nginx**. It is enabled by the Compose profile `web`.

## Goals

- Monitor jobs, add downloads, and perform safe job actions (pause/resume/retry/import/cancel/resolve) through the existing Media Importer API.
- Browse the **Jellyfin movie library** via the Media Importer backend (no direct browser access to Jellyfin).
- Stay resource-light (one Nginx container, built assets only, no Node.js runtime in production).

## Architecture

```text
Browser
  └─► http://127.0.0.1:<WEB_PORT> (Nginx, web profile)
        ├─► /            static SPA shell + React islands
        ├─► /api/*       reverse proxy to http://media-importer:8080 (Docker network)
        └─► /healthz     container health check
```

Pages:

- **Overview** — import counts and recent jobs with direct links to job details
- **Downloads** — job list with search, status filtering, pagination, and job actions (pause/resume/retry/import/cancel/resolve)
- **Library** — search and manage imported movies, re-download from Saved
  torrents, or browse Jellyfin and request a scan
- **Catalog** — maintain a movie and TV journal, view file and download
  history, and review possible matches
- **Discover** — search or browse TMDB, open title details and trailers,
  add catalog entries, or choose a Prowlarr release
- **History** — completed, failed, and cancelled jobs, with a badge when a
  completed job's movie was deleted
- **System** — Transmission, storage, jobs, and Jellyfin integration status
- **Settings** — read-only deployment configuration and reference information

A responsive sidebar (desktop) / hamburger menu (mobile) provides navigation.
An "Open Jellyfin" action appears when a public Jellyfin URL is configured.

Dark and light themes are supported, defaulting to the OS preference and
persisting in localStorage.

Discover keeps filters and the result page when you return from a title's
details. The Catalog and Discover pages use lazy poster references from the
same-origin API. Torrent selection uses a modal and sends only the selected
result ID to the backend. Settings includes the provider credits.

Imported movies and Saved torrents query the importer with
`movieDeleted=false` and `movieDeleted=true`, respectively. Deletion requires
confirmation and keeps the original source in the backend. A re-download opens
the new job in Downloads.

Open **Library → Shows** to search and inspect completed TV imports. **Add TV
download** opens the Downloads form with **TV episodes** selected. The Shows
view uses `status=COMPLETED&mediaType=TV` so search and pagination exclude
movies. Browse and play episodes in the Shows library in Jellyfin.

If the backend is offline, the dashboard shows one message with a retry
button. It continues checking the API and restores the current screen once
the importer responds.

Important rules:

- The browser calls **only** same-origin `/api/v1/*` through Nginx.
- The dashboard never calls Transmission or Jellyfin directly.
- The Jellyfin API key and Transmission credentials remain on the backend (or in Compose env), never in browser code.
- There is **no authentication** in this dashboard yet; keep ports bound to `127.0.0.1` or use a trusted private network.

## Development

Use Node 22.23.4 or newer in the Node 22 line, or another version listed in
`web/package.json`. From the repository root, run the following commands.

```bash
cd web
npm ci
npm run dev
```

`web/astro.config.mjs` proxies `/api` to `API_DEV_URL` or `http://127.0.0.1:8080` during development. Run the backend (and optionally Transmission/Jellyfin) separately, or point `API_DEV_URL` at a reachable Media Importer instance.

## Production build

The production image is built from `web/Dockerfile`:

- `node:22-alpine` builds `npm ci && npm run build`
- `nginx:1.27-alpine` serves `dist/` and templates `nginx/default.conf.template`

The backend upstream defaults to `API_UPSTREAM=http://media-importer:8080` (set in Compose for the `web` service).

## Tests

From `web/`:

```bash
npm ci
npm run test        # Vitest + Testing Library
npm run build       # astro check + astro build
npm run test:e2e    # Playwright against `npm run preview` (requires built app)
```

Frontend unit tests cover job actions, add-job validation, and Jellyfin
library states. Playwright mocks `/api/v1/*` to cover queueing, desktop
navigation, and the delete and re-download workflow on a narrow viewport.

## Environment (web service)

See `.env.example`:

| Variable | Default | Notes |
| --- | --- | --- |
| `WEB_PORT` | `3000` | Host port mapped to container `8080`. |
| `WEB_BIND_ADDRESS` | `127.0.0.1` | Bind to localhost by default. |
| `WEB_MEMORY_LIMIT` | `128m` | Conservative limit for Raspberry Pi 5. |

## Raspberry Pi / resource notes

- Use the static Nginx image only; avoid enabling dev servers in production.
- Keep `WEB_MEMORY_LIMIT` small (128 MB is a reasonable starting point).
- If you run Jellyfin, Transmission, and the dashboard together, size Pi storage and memory accordingly; the dashboard is the lightest of the three optional profiles. 

## Limitations

- No login/logout, CSRF protection beyond normal browser behavior, or role model.
- Swagger/OpenAPI remains available from the backend (`/swagger-ui.html`), not proxied through the dashboard.
- Large libraries may be slow if Jellyfin returns many results; search is performed via the backend’s `q` parameter.
