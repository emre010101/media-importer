import { useCallback, useEffect, useRef, useState } from 'react';
import { ArrowRight, CircleAlert, Download, Film, ListTodo, RefreshCw } from 'lucide-react';
import type { Job, SystemStatus } from '../lib/api';
import { api } from '../lib/api';
import { formatPercent } from '../lib/format';
import { StatusBadge } from './StatusBadge';

interface Props {
  system: SystemStatus | null;
  onRefresh: () => void;
  onShowDownloads: (id?: string) => void;
}

export function OverviewPanel({ system, onRefresh, onShowDownloads }: Props) {
  const [recent, setRecent] = useState<Job[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const request = useRef<AbortController | null>(null);

  const loadRecent = useCallback(async () => {
    request.current?.abort();
    const next = new AbortController();
    request.current = next;
    setLoading(true);
    setError(null);
    try {
      const response = await api.listJobs({ page: 0, size: 5 }, next.signal);
      if (!next.signal.aborted) setRecent(response.content);
    } catch (failure) {
      if (!next.signal.aborted) setError(failure instanceof Error ? failure.message : 'Could not load recent jobs.');
    } finally {
      if (!next.signal.aborted) setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadRecent();
    return () => request.current?.abort();
  }, [loadRecent]);

  const jobs = system?.jobs.byStatus ?? {};
  const stats = [
    { label: 'In progress', value: (jobs.SUBMITTING ?? 0) + (jobs.DOWNLOADING ?? 0) + (jobs.VERIFYING ?? 0) + (jobs.IMPORTING ?? 0), icon: Download },
    { label: 'Queued', value: jobs.QUEUED ?? 0, icon: ListTodo },
    { label: 'Completed imports', value: jobs.COMPLETED ?? 0, icon: Film },
    { label: 'Needs attention', value: (jobs.NEEDS_REVIEW ?? 0) + (jobs.FAILED ?? 0), icon: CircleAlert },
  ];

  return (
    <div className="space-y-5">
      <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
        {stats.map(({ label, value, icon: Icon }) => (
          <article className="card flex flex-col gap-3" key={label}>
            <Icon size={19} className="text-accent" aria-hidden="true" />
            <p className="text-2xl font-semibold tabular-nums">{system ? value : '—'}</p>
            <h2 className="text-sm text-muted">{label}</h2>
          </article>
        ))}
      </div>
      <section className="card overflow-hidden !p-0">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-edge px-4 py-4 sm:px-5">
          <h2 className="font-semibold">Recent jobs</h2>
          <div className="flex gap-2">
            <button className="btn" type="button" aria-label="Refresh overview" disabled={loading} onClick={() => {
              onRefresh();
              void loadRecent();
            }}><RefreshCw size={16} aria-hidden="true" /></button>
            <button className="btn btn-primary" type="button" onClick={() => onShowDownloads()}>
              View downloads <ArrowRight size={16} aria-hidden="true" />
            </button>
          </div>
        </div>

        {error ? <p className="feedback feedback-error m-4" role="alert">{error}</p> : null}
        {loading && !recent.length ? <p className="p-5 text-sm text-muted">Loading recent jobs…</p> : null}
        {!loading && !error && !recent.length ? (
          <p className="p-5 text-sm text-muted">No jobs yet. Open Downloads to queue a magnet link or torrent URL.</p>
        ) : null}
        <ul className="divide-y divide-edge">
          {recent.map((job) => (
            <li key={job.id}>
              <button type="button" className="list-row" onClick={() => onShowDownloads(job.id)}>
                <span className="min-w-0 flex-1">
                  <span className="block truncate text-sm font-medium">{job.title ?? job.torrentName ?? 'Untitled download'}</span>
                  <span className="mt-1 block truncate text-xs text-muted">{job.source}</span>
                </span>
                <span className="hidden text-xs tabular-nums text-muted sm:inline">{formatPercent(job.progress)}</span>
                <StatusBadge status={job.status} />
                <ArrowRight size={16} className="shrink-0 text-muted" aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      </section>
    </div>
  );
}
