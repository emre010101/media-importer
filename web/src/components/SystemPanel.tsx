import type { JellyfinStatus, SystemStatus } from '../lib/api';
import { formatBytes, formatTimestamp } from '../lib/format';

interface Props {
  system: SystemStatus | null;
  jellyfin: JellyfinStatus | null;
  onRefresh: () => void;
}

export function SystemPanel({ system, jellyfin, onRefresh }: Props) {
  if (!system) {
    return <p className="text-sm text-muted">Loading system status…</p>;
  }

  const transmission = system.transmission;

  return (
    <section className="space-y-4">
      <div className="flex items-center justify-between">
        <h2 className="text-base font-semibold">System</h2>
        <button className="btn" type="button" onClick={onRefresh}>
          Refresh
        </button>
      </div>

      <div className="grid gap-4 md:grid-cols-2">
        <article className="card space-y-2">
          <div className="flex items-center justify-between">
            <h3 className="text-sm font-semibold text-fg">Application</h3>
            <span
              className={`rounded-full border px-2 py-0.5 text-xs font-semibold ${
                system.status === 'UP'
                  ? 'border-emerald-500/40 bg-emerald-500/10 text-emerald-300'
                  : 'border-amber-500/40 bg-amber-500/10 text-amber-300'
              }`}
            >
              {system.status}
            </span>
          </div>
          <dl className="space-y-1 text-sm text-muted">
            <div className="flex justify-between gap-3">
              <dt>Version</dt>
              <dd className="text-fg">{system.version}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>API</dt>
              <dd className="text-fg">{system.apiVersion}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Auto import</dt>
              <dd className="text-fg">{system.autoImportEnabled ? 'enabled' : 'manual'}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Poll interval</dt>
              <dd className="text-fg">{system.pollIntervalSeconds}s</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Checked</dt>
              <dd className="text-fg">{formatTimestamp(system.timestamp)}</dd>
            </div>
          </dl>
        </article>

        <article className="card space-y-2">
          <div className="flex items-center justify-between">
            <h3 className="text-sm font-semibold text-fg">Transmission</h3>
            <span
              className={`rounded-full border px-2 py-0.5 text-xs font-semibold ${
                transmission.connected
                  ? 'border-emerald-500/40 bg-emerald-500/10 text-emerald-300'
                  : 'border-rose-500/40 bg-rose-500/10 text-rose-300'
              }`}
            >
              {transmission.connected ? 'connected' : 'offline'}
            </span>
          </div>
          {transmission.connected ? (
            <dl className="space-y-1 text-sm text-muted">
              <div className="flex justify-between gap-3">
                <dt>Version</dt>
                <dd className="text-fg">{transmission.version ?? '—'}</dd>
              </div>
              <div className="flex justify-between gap-3">
                <dt>RPC</dt>
                <dd className="text-fg">{transmission.rpcVersion ?? '—'}</dd>
              </div>
              <div>
                <dt>Completed dir</dt>
                <dd className="truncate font-mono text-xs text-fg">{transmission.downloadDir ?? '—'}</dd>
              </div>
              <div>
                <dt>Incomplete dir</dt>
                <dd className="truncate font-mono text-xs text-fg">{transmission.incompleteDir ?? '—'}</dd>
              </div>
            </dl>
          ) : (
            <p className="text-sm text-rose-300">{transmission.message ?? 'Transmission is unavailable.'}</p>
          )}
        </article>

        <article className="card space-y-2">
          <h3 className="text-sm font-semibold text-fg">Storage</h3>
          <dl className="space-y-1 text-sm text-muted">
            <div className="flex justify-between gap-3">
              <dt>Movies free space</dt>
              <dd className="text-fg">{formatBytes(system.storage.moviesUsableBytes)}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Same file store</dt>
              <dd className="text-fg">{system.storage.sameFileStore ? 'yes' : 'no'}</dd>
            </div>
            <div>
              <dt>Movies dir</dt>
              <dd className="truncate font-mono text-xs text-fg">{system.storage.moviesDir}</dd>
            </div>
            <div>
              <dt>Completed dir</dt>
              <dd className="truncate font-mono text-xs text-fg">{system.storage.completedDir}</dd>
            </div>
          </dl>
        </article>

        <article className="card space-y-2">
          <h3 className="text-sm font-semibold text-fg">Jobs</h3>
          <p className="text-2xl font-semibold text-fg">{system.jobs.total}</p>
          <ul className="grid grid-cols-2 gap-x-4 gap-y-1 text-sm text-muted">
            {Object.entries(system.jobs.byStatus)
              .filter(([, count]) => count > 0)
              .map(([name, count]) => (
                <li key={name} className="flex justify-between gap-2">
                  <span>{name.replaceAll('_', ' ')}</span>
                  <span className="text-fg">{count}</span>
                </li>
              ))}
          </ul>
        </article>
      </div>

      <article className="card space-y-2">
        <h3 className="text-sm font-semibold text-fg">Jellyfin integration</h3>
        {jellyfin ? (
          <dl className="grid gap-2 text-sm text-muted sm:grid-cols-2">
            <div className="flex justify-between gap-3">
              <dt>Enabled</dt>
              <dd className="text-fg">{jellyfin.integrationEnabled ? 'yes' : 'no'}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Configured</dt>
              <dd className="text-fg">{jellyfin.configured ? 'yes' : 'no'}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Reachable</dt>
              <dd className="text-fg">{jellyfin.reachable ? 'yes' : 'no'}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Scan state</dt>
              <dd className="text-fg">{jellyfin.scanState}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Public URL</dt>
              <dd className="truncate text-fg">{jellyfin.publicUrl}</dd>
            </div>
            <div className="flex justify-between gap-3">
              <dt>Indexing verified</dt>
              <dd className="text-fg">{jellyfin.indexingVerification}</dd>
            </div>
          </dl>
        ) : (
          <p className="text-sm text-muted">No Jellyfin status available.</p>
        )}
        <p className="text-xs text-muted">
          A scan request is not proof that a movie has been indexed. Jellyfin does not expose a reliable
          per-item indexing result to this importer.
        </p>
      </article>
    </section>
  );
}
