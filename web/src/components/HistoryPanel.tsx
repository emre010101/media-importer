import { useCallback, useEffect, useState } from 'react';
import type { Job } from '../lib/api';
import { api } from '../lib/api';
import { formatPercent } from '../lib/format';
import { StatusBadge } from './StatusBadge';

type HistoryStatus = 'COMPLETED' | 'FAILED' | 'CANCELLED';
const STATUS_OPTIONS: HistoryStatus[] = ['COMPLETED', 'FAILED', 'CANCELLED'];

interface Props {
  onSelectJob: (id: string) => void;
}

export function HistoryPanel({ onSelectJob }: Props) {
  const [jobs, setJobs] = useState<Job[]>([]);
  const [statusFilter, setStatusFilter] = useState<HistoryStatus | ''>('');
  const [query, setQuery] = useState('');
  const [appliedQuery, setAppliedQuery] = useState('');
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [revision, setRevision] = useState(0);

  const refreshJobs = useCallback(async (signal: AbortSignal) => {
    setLoading(true);
    setError(null);
    try {
      const response = await api.listJobs({
        page,
        size: 20,
        status: statusFilter || STATUS_OPTIONS.join(','),
        q: appliedQuery || undefined,
      }, signal);
      if (signal.aborted) return;
      setJobs(response.content);
      setTotalPages(Math.max(1, response.totalPages));
    } catch (failure) {
      if (!signal.aborted) setError(failure instanceof Error ? failure.message : 'Could not load job history.');
    } finally {
      if (!signal.aborted) setLoading(false);
    }
  }, [page, statusFilter, appliedQuery]);

  useEffect(() => {
    const request = new AbortController();
    void refreshJobs(request.signal);
    return () => request.abort();
  }, [refreshJobs, revision]);

  return (
    <section className="space-y-4">
      <div className="card space-y-3">
        <form
          className="flex flex-wrap items-end gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            setPage(0);
            setAppliedQuery(query.trim());
          }}
          aria-label="Filter history"
        >
          <label className="block min-w-0 flex-1 text-sm">
            <span className="mb-1 block text-fg">Search</span>
            <input
              className="input"
              value={query}
              maxLength={200}
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Title or source"
            />
          </label>
          <label className="block text-sm">
            <span className="mb-1 block text-fg">Status</span>
            <select
              className="input"
              value={statusFilter}
              onChange={(event) => {
                setStatusFilter(event.target.value as HistoryStatus);
                setPage(0);
              }}
            >
              <option value="">All</option>
              {STATUS_OPTIONS.map((status) => (
                <option key={status} value={status}>
                  {status.replaceAll('_', ' ')}
                </option>
              ))}
            </select>
          </label>
          <button className="btn" type="submit">
            Apply
          </button>
          <button
            className="btn"
            type="button"
            onClick={() => {
              setQuery('');
              setAppliedQuery('');
              setStatusFilter('');
              setPage(0);
            }}
          >
            Clear
          </button>
        </form>

        <div className="flex items-center justify-between text-sm text-muted">
          <span>
            {loading ? 'Loading…' : `${jobs.length} item${jobs.length === 1 ? '' : 's'}`}
          </span>
          <button className="btn" type="button" disabled={loading} onClick={() => setRevision((value) => value + 1)}>
            Refresh
          </button>
        </div>

        {error ? <p className="feedback feedback-error" role="alert">{error}</p> : null}
        <div className="divide-y divide-edge rounded-lg border border-edge">
          {jobs.map((job) => (
            <button type="button"
              key={job.id}
              className="list-row"
              onClick={() => onSelectJob(job.id)}
            >
              <span className="min-w-0 flex-1">
                <span className="block truncate text-sm font-medium">{job.title ?? job.torrentName ?? 'Untitled download'}</span>
                <span className="mt-1 block truncate text-xs text-muted">{job.source}</span>
              </span>
              <span className="hidden text-xs text-muted sm:inline">{formatPercent(job.progress)}</span>
              <StatusBadge status={job.movieDeletedAt ? 'MOVIE_DELETED' : job.status} />
            </button>
          ))}
          {!loading && !error && jobs.length === 0 ? (
            <p className="p-4 text-sm text-muted">
              No history items match this filter.
            </p>
          ) : null}
        </div>

        {totalPages > 1 ? (
          <div className="flex items-center justify-between text-sm text-muted">
            <button
              className="btn"
              type="button"
              disabled={page === 0}
              onClick={() => setPage((value) => Math.max(0, value - 1))}
            >
              Previous
            </button>
            <span>
              Page {page + 1} of {totalPages}
            </span>
            <button
              className="btn"
              type="button"
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((value) => value + 1)}
            >
              Next
            </button>
          </div>
        ) : null}
      </div>
    </section>
  );
}
