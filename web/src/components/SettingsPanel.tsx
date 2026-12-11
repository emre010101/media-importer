import type { JellyfinStatus, SystemStatus } from '../lib/api';

interface Props {
  system: SystemStatus | null;
  jellyfin: JellyfinStatus | null;
}

export function SettingsPanel({ system, jellyfin }: Props) {
  return (
    <section className="space-y-4">
      <div className="card space-y-2">
        <h2 className="text-base font-semibold">Configuration is environment-driven</h2>
        <p className="text-sm text-muted">
          This dashboard is read-only for configuration. Change values in <code>.env</code> and recreate the
          Compose services. Secrets such as the Transmission password and the Jellyfin API key are never sent
          to the browser.
        </p>
      </div>

      <div className="grid gap-4 md:grid-cols-2">
        <article className="card space-y-2">
          <h3 className="text-sm font-semibold text-fg">Importer</h3>
          <dl className="space-y-1 text-sm text-muted">
            <div className="flex justify-between gap-3">
              <dt>Auto import</dt>
              <dd className="text-fg">{system?.autoImportEnabled ? 'enabled' : 'manual'}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Poll interval</dt>
              <dd className="text-fg">{system ? `${system.pollIntervalSeconds}s` : '—'}</dd>
            </div>
            <div>
              <dt>Movies directory</dt>
              <dd className="truncate font-mono text-xs text-fg">{system?.storage.moviesDir ?? '—'}</dd>
            </div>
            <div>
              <dt>Completed downloads</dt>
              <dd className="truncate font-mono text-xs text-fg">{system?.storage.completedDir ?? '—'}</dd>
            </div>
          </dl>
        </article>

        <article className="card space-y-2">
          <h3 className="text-sm font-semibold text-fg">Jellyfin</h3>
          <dl className="space-y-1 text-sm text-muted">
            <div className="flex justify-between gap-3">
              <dt>Integration</dt>
              <dd className="text-fg">{jellyfin?.integrationEnabled ? 'enabled' : 'disabled'}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Configured</dt>
              <dd className="text-fg">{jellyfin?.configured ? 'yes' : 'no'}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Public URL</dt>
              <dd className="truncate text-fg">{jellyfin?.publicUrl ?? '—'}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Auto scan</dt>
              <dd className="text-fg">{jellyfin?.scanState ?? '—'}</dd>
            </div>
          </dl>
        </article>
      </div>

      <div className="card space-y-2">
        <h3 className="text-sm font-semibold text-fg">Reference</h3>
        <ul className="list-inside list-disc space-y-1 text-sm text-muted">
          <li>
            API documentation is served by the backend at <code>/swagger-ui.html</code> and{' '}
            <code>/v3/api-docs</code>. It is not proxied through this dashboard.
          </li>
          <li>
            The dashboard uses only same-origin <code>/api/v1/*</code> calls. It never talks to Transmission or
            Jellyfin directly.
          </li>
          <li>
            There is no authentication yet. Keep the web and API ports bound to <code>127.0.0.1</code> or use a
            trusted private network until central authentication exists.
          </li>
          <li>
            Jellyfin scan requests are coalesced by the backend and never block imports.
          </li>
        </ul>
      </div>
      <div className="card space-y-3">
        <h3 className="text-sm font-semibold">Credits</h3>
        <a href="https://www.themoviedb.org" target="_blank" rel="noreferrer" className="inline-block">
          <img src="/tmdb-logo.svg" alt="TMDB" width={56} height={40} loading="lazy" />
        </a>
        <p className="text-sm text-muted">This product uses the TMDB API but is not endorsed or certified by TMDB.</p>
        <p className="text-sm text-muted">IMDb ratings are supplied by <a href="https://www.omdbapi.com/"
          target="_blank" rel="noreferrer">OMDb</a> under <a href="https://creativecommons.org/licenses/by-nc/4.0/"
          target="_blank" rel="noreferrer">CC BY-NC 4.0</a>.</p>
      </div>
    </section>
  );
}
