import { useEffect, useState } from 'react';
import { api, type JellyfinItem, type JellyfinStatus } from '../lib/api';

interface Props {
  status: JellyfinStatus | null;
  scanBusy: boolean;
  onScan: () => void;
  onRefresh: () => void;
}

export function LibraryPanel({ status, scanBusy, onScan, onRefresh }: Props) {
  const [items, setItems] = useState<JellyfinItem[]>([]);
  const [query, setQuery] = useState('');
  const [appliedQuery, setAppliedQuery] = useState('');
  const [loading, setLoading] = useState(false);
  const [revision, setRevision] = useState(0);
  const [error, setError] = useState<string | null>(null);

  const reachable = status?.integrationEnabled === true
    && status.configured === true
    && status.reachable === true;

  useEffect(() => {
    if (!reachable) {
      setItems([]);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    api
      .jellyfinLibrary(appliedQuery || undefined)
      .then((next) => {
        if (!cancelled) {
          setItems(next);
        }
      })
      .catch((failure: unknown) => {
        if (!cancelled) {
          setError(failure instanceof Error ? failure.message : 'Could not load the Jellyfin library.');
        }
      })
      .finally(() => {
        if (!cancelled) {
          setLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [reachable, appliedQuery, revision]);

  const search = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setAppliedQuery(query.trim());
  };

  if (!status) {
    return <p className="text-sm text-muted">Checking the Jellyfin integration…</p>;
  }

  if (!status.integrationEnabled) {
    return (
      <section className="card space-y-2">
        <h2 className="text-base font-semibold">Jellyfin is optional and currently disabled</h2>
        <p className="text-sm text-muted">
          Set <code>JELLYFIN_INTEGRATION_ENABLED=true</code> and provide <code>JELLYFIN_API_KEY</code> to see
          library items and request scans from this dashboard. Imports do not depend on Jellyfin.
        </p>
        {status.publicUrl ? (
          <p className="text-sm text-muted">
            Public Jellyfin URL: <code className="text-fg">{status.publicUrl}</code>
          </p>
        ) : null}
      </section>
    );
  }

  if (!status.configured) {
    return (
      <section className="card space-y-2">
        <h2 className="text-base font-semibold">API key missing</h2>
        <p className="text-sm text-muted">{status.message ?? 'Set JELLYFIN_API_KEY for the backend.'}</p>
        <p className="text-sm text-muted">
          The key stays in the backend container; it is never sent to this dashboard.
        </p>
      </section>
    );
  }

  if (!status.reachable) {
    return (
      <section className="card space-y-3">
        <h2 className="text-base font-semibold">Jellyfin is not reachable</h2>
        <p className="text-sm text-rose-300">{status.message ?? 'The backend could not contact Jellyfin.'}</p>
        <p className="text-sm text-muted">
          Downloads and imports continue normally. Check <code>JELLYFIN_BASE_URL</code> and that the
          Jellyfin container is running.
        </p>
        <button className="btn" type="button" onClick={onRefresh}>
          Check again
        </button>
      </section>
    );
  }

  return (
    <section className="space-y-4">
      <div className="card flex flex-wrap items-end justify-between gap-3">
        <div>
          <h2 className="text-base font-semibold">{status.serverName ?? 'Jellyfin'} library</h2>
          <p className="text-sm text-muted">
            Version {status.version ?? 'unknown'} · scan state {status.scanState}
            {status.indexingVerification === 'unknown' ? ' · indexing not verified' : ''}
          </p>
        </div>
        <div className="flex gap-2">
          <button className="btn" type="button" onClick={() => {
            onRefresh();
            setRevision((value) => value + 1);
          }} disabled={loading}>
            Refresh
          </button>
          <button className="btn btn-primary" type="button" onClick={onScan} disabled={scanBusy}>
            {scanBusy ? 'Requesting…' : 'Scan library'}
          </button>
        </div>
      </div>

      <form className="flex flex-wrap gap-2" onSubmit={search} aria-label="Search Jellyfin library">
        <input
          className="input max-w-sm flex-1"
          aria-label="Movie title"
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          placeholder="Search movies"
        />
        <button className="btn" type="submit">
          Search
        </button>
      </form>

      {status.message ? (
        <p className="rounded-lg border border-amber-500/30 bg-amber-500/10 px-3 py-2 text-sm text-amber-200">
          {status.message}
        </p>
      ) : null}
      {error ? (
        <p className="rounded-lg border border-rose-500/30 bg-rose-500/10 px-3 py-2 text-sm text-rose-200" role="alert">
          {error}
        </p>
      ) : null}
      {loading ? <p className="text-sm text-muted">Loading library…</p> : null}
      {!loading && items.length === 0 && !error ? (
        <p className="text-sm text-muted">No movies matched. Jellyfin may still be indexing this library.</p>
      ) : null}

      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6">
        {items.map((item) => (
          <article key={item.id} className="overflow-hidden rounded-xl border border-edge bg-panel/80">
            <img
              className="aspect-[2/3] w-full bg-ink object-cover"
              src={item.posterUrl}
              alt={`Poster for ${item.name}`}
              loading="lazy"
              onError={(event) => {
                event.currentTarget.style.visibility = 'hidden';
              }}
            />
            <div className="p-2">
              <h3 className="truncate text-sm font-medium" title={item.name}>
                {item.name}
              </h3>
              <p className="text-xs text-muted">{item.year ?? 'Year unknown'}</p>
            </div>
          </article>
        ))}
      </div>

      {status.publicUrl ? (
        <p className="text-sm text-muted">
          Continue in Jellyfin:{' '}
          <a href={status.publicUrl} target="_blank" rel="noreferrer">
            {status.publicUrl}
          </a>
        </p>
      ) : null}
    </section>
  );
}
