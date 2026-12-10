import { useState } from 'react';
import type { Job, ResolveJobInput } from '../lib/api';
import { formatBytes, formatEta, formatPercent, formatRate, formatTimestamp } from '../lib/format';
import { StatusBadge } from './StatusBadge';

export type JobAction = 'pause' | 'resume' | 'retry' | 'import' | 'cancel';

interface Props {
  job: Job;
  busy?: boolean;
  highlighted?: boolean;
  onAction: (action: JobAction, job: Job) => void;
  onResolve: (job: Job, input: ResolveJobInput) => void;
}

export function JobCard({ job, busy = false, highlighted = false, onAction, onResolve }: Props) {
  const [resolving, setResolving] = useState(false);
  const [title, setTitle] = useState(job.title ?? '');
  const [year, setYear] = useState(job.year ? String(job.year) : '');
  const [fileIndex, setFileIndex] = useState(
    job.selectedFileIndex !== null ? String(job.selectedFileIndex) : '',
  );

  const canPause = job.allowedTransitions.includes('PAUSED');
  const canResume = job.status === 'PAUSED';
  const canRetry = job.status === 'FAILED' || job.status === 'NEEDS_REVIEW';
  const canImport = job.status === 'READY_TO_IMPORT';
  const canCancel = job.allowedTransitions.includes('CANCELLED');
  const canResolve = job.status === 'NEEDS_REVIEW';

  const active = ['SUBMITTING', 'DOWNLOADING', 'VERIFYING'].includes(job.status);

  const submitResolve = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const input: ResolveJobInput = {};
    if (title.trim()) {
      input.title = title.trim();
    }
    if (year.trim()) {
      input.year = Number(year.trim());
    }
    if (fileIndex.trim()) {
      input.fileIndex = Number(fileIndex.trim());
    }
    onResolve(job, input);
    setResolving(false);
  };

  return (
    <article className={`card space-y-3 ${highlighted ? 'ring-1 ring-accent' : ''}`} data-testid={`job-${job.id}`}>
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <h3 className="truncate text-sm font-semibold text-fg">
            {job.title ?? job.torrentName ?? 'Untitled download'}
          </h3>
          <p className="mt-1 truncate text-xs text-muted">
            {job.mediaType === 'TV' ? 'TV · ' : ''}
            {job.year ? `${job.year} · ` : ''}
            {job.source}
          </p>
        </div>
        <StatusBadge status={job.movieDeletedAt ? 'MOVIE_DELETED' : job.status} />
      </div>

      {active || (job.progress > 0 && job.status !== 'COMPLETED') ? (
        <div>
          <div className="mb-1 flex justify-between text-xs text-muted">
            <span>{formatPercent(job.progress)}</span>
            <span>
              {formatBytes(job.downloadedBytes)} / {formatBytes(job.totalBytes)}
            </span>
          </div>
          <div className="h-2 overflow-hidden rounded-full bg-edge">
            <div
              className="h-full rounded-full bg-accent transition-[width]"
              style={{ width: formatPercent(job.progress) }}
            />
          </div>
          <div className="mt-1 flex justify-between text-xs text-muted">
            <span>{formatRate(job.downloadRate)}</span>
            <span>ETA {formatEta(job.etaSeconds)}</span>
          </div>
        </div>
      ) : null}

      {job.failureMessage ? (
        <p className="rounded-lg border border-rose-500/30 bg-rose-500/10 px-3 py-2 text-xs text-rose-200">
          {job.failureCode ? `${job.failureCode}: ` : ''}
          {job.failureMessage}
        </p>
      ) : null}

      {job.reviewReason ? (
        <p className="rounded-lg border border-orange-500/30 bg-orange-500/10 px-3 py-2 text-xs text-orange-200">
          {job.reviewReason}
        </p>
      ) : null}

      {job.libraryPath && !job.movieDeletedAt ? (
        <p className="truncate font-mono text-xs text-success" title={job.libraryPath}>
          {job.libraryPath}
        </p>
      ) : null}

      <div className="flex flex-wrap items-center gap-2 text-xs text-muted">
        <span>Updated {formatTimestamp(job.updatedAt)}</span>
        {job.retryCount > 0 ? <span>· {job.retryCount} retries</span> : null}
      </div>

      <div className="flex flex-wrap gap-2">
        {canPause ? (
          <button className="btn" type="button" disabled={busy} onClick={() => onAction('pause', job)}>
            Pause
          </button>
        ) : null}
        {canResume ? (
          <button className="btn btn-primary" type="button" disabled={busy} onClick={() => onAction('resume', job)}>
            Resume
          </button>
        ) : null}
        {canRetry ? (
          <button className="btn" type="button" disabled={busy} onClick={() => onAction('retry', job)}>
            Retry
          </button>
        ) : null}
        {canImport ? (
          <button className="btn btn-primary" type="button" disabled={busy} onClick={() => onAction('import', job)}>
            Import now
          </button>
        ) : null}
        {canResolve ? (
          <button
            className="btn btn-primary"
            type="button"
            disabled={busy}
            onClick={() => setResolving((value) => !value)}
          >
            Resolve
          </button>
        ) : null}
        {canCancel ? (
          <button className="btn" type="button" disabled={busy} onClick={() => onAction('cancel', job)}>
            Cancel
          </button>
        ) : null}
      </div>

      {canResolve && resolving ? (
        <form className="space-y-2 rounded-lg border border-edge bg-ink/60 p-3" onSubmit={submitResolve}>
          <div className="grid gap-2 sm:grid-cols-[1fr_7rem_7rem]">
            <label className="block text-xs">
              <span className="mb-1 block text-muted">Title</span>
              <input className="input" value={title} onChange={(event) => setTitle(event.target.value)} />
            </label>
            <label className="block text-xs">
              <span className="mb-1 block text-muted">Year</span>
              <input className="input" type="number" min={1888} max={2100} value={year}
                onChange={(event) => setYear(event.target.value)} />
            </label>
            <label className="block text-xs">
              <span className="mb-1 block text-muted">File index</span>
              <input
                className="input"
                type="number"
                min={0}
                value={fileIndex}
                onChange={(event) => setFileIndex(event.target.value)}
              />
            </label>
          </div>
          <div className="flex justify-end">
            <button className="btn btn-primary" type="submit" disabled={busy}>
              Save resolution
            </button>
          </div>
        </form>
      ) : null}
    </article>
  );
}
