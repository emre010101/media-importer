# Future homelab integration ideas

This document lists **non-goals implemented now** and plausible next steps for a homelab setup. Nothing here is part of the current release scope.

## Potential future additions

- **Central authentication** (reverse proxy SSO, Authelia, Authentik, or Traefik-forward-auth) protecting Media Importer API and the web dashboard. Today the app assumes a private/trusted network.
- **TLS termination** via a reverse proxy (Caddy/Traefik/Nginx) with certificates; keep internal container traffic simple.
- **Library notifications beyond refresh**: if Jellyfin exposes reliable per-item indexing webhooks/events, correlate them to jobs (still best-effort).
- **Additional TV metadata** could support manual episode numbering, multi-episode
  files, or metadata provider identifiers. Labeled TV episodes already import
  into their Jellyfin Shows library.
- **Metrics/alerting**: optional Prometheus metrics or log shipping; must remain lightweight for Raspberry Pi.
- **Multiple import workers**: not planned while SQLite is the sole store; would need a different locking/story.

## Explicit non-goals (reaffirmed)

- Public internet exposure, port forwarding guides as a supported path, or built-in WAF.
- Torrent search/indexer integration, RSS automation, or “auto-grab” features.
- Video playback, transcoding management, or replacing Jellyfin.
- Kubernetes manifests, service mesh, Kafka/Redis, or multi-node orchestration.
- Privileged host monitoring, Docker socket mounting into app containers, or AI-driven agents.
- Media deletion/retention policies beyond explicit cancel/delete-flags already documented.

## Integration principles

- Keep Jellyfin and Transmission optional boundaries clear.
- Prefer bounded HTTP calls, coalescing, and background work that never blocks the import pipeline.
- Any new dependency must justify Raspberry Pi 5 (8 GB) impact.
