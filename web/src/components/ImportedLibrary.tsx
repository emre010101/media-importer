import { useEffect, useRef, useState } from 'react';
import { Archive, Download, Film, Plus, RefreshCw, Search, Trash2, Tv } from 'lucide-react';
import { api, ApiError, type Job, type PageResponse } from '../lib/api';
import { formatTimestamp } from '../lib/format';

interface Props {
  view: 'movies' | 'shows' | 'saved';
  onQueued: (job: Job) => void;
  onSelectJob: (id: string) => void;
  onAddShow: () => void;
}

const VIEWS = {
  movies: {
    label: 'Imported movies', items: 'movies', empty: 'No imported movies yet',
    description: 'Movies appear here when an import completes.', icon: Film,
  },
  shows: {
    label: 'Imported shows', items: 'shows', empty: 'No imported shows yet',
    description: 'TV episodes and season packs appear here when an import completes.', icon: Tv,
  },
  saved: {
    label: 'Saved torrents', items: 'saved torrents', empty: 'No saved torrents yet',
    description: 'Sources from deleted movies appear here for re-download.', icon: Archive,
  },
} as const;

function itemTitle(job: Job) {
  return job.title ?? job.torrentName ?? (job.mediaType === 'TV' ? 'Untitled show' : 'Untitled movie');
}

export function ImportedLibrary({ view, onQueued, onSelectJob, onAddShow }: Props) {
  const { label, items: itemLabel, empty, description, icon: ItemIcon } = VIEWS[view];
  const saved = view === 'saved';
  const shows = view === 'shows';
  const [query, setQuery] = useState('');
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(0);
  const [result, setResult] = useState<PageResponse<Job> | null>(null);
  const [revision, setRevision] = useState(0);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [listError, setListError] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [selected, setSelected] = useState<Job | null>(null);
  const [deletionIds, setDeletionIds] = useState<string[] | null>(null);
  const dialog = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const request = new AbortController();
    setLoading(true);
    setListError(null);
    const filter = shows ? { status: 'COMPLETED', mediaType: 'TV' as const } : { movieDeleted: saved };
    void api.listJobs({ ...filter, page, q: search || undefined }, request.signal)
      .then((response) => {
        if (request.signal.aborted) return;
        const lastPage = Math.max(0, response.totalPages - 1);
        if (page > lastPage) {
          setPage(lastPage);
        } else {
          setResult(response);
          setLoading(false);
        }
      })
      .catch((failure: unknown) => {
        if (request.signal.aborted) return;
        setListError(failure instanceof Error ? failure.message : 'Could not load the library.');
        setLoading(false);
      });
    return () => request.abort();
  }, [page, revision, saved, search, shows]);

  useEffect(() => {
    if (!selected) return;
    const request = new AbortController();
    dialog.current?.showModal();
    void api.previewMovieDeletion(selected.id, request.signal).then(({ jobIds }) => {
      if (request.signal.aborted) return;
      setDeletionIds(jobIds);
      if (!jobIds.length) {
        setActionError('This movie has already been deleted.');
        setRevision((value) => value + 1);
      }
    }).catch((failure: unknown) => {
      if (!request.signal.aborted) {
        setActionError(failure instanceof Error ? failure.message : 'Could not check which imports share this movie.');
      }
    });
    return () => request.abort();
  }, [selected]);

  async function deleteSelected() {
    if (!selected || !deletionIds?.length || busy) return;
    setBusy(true);
    setActionError(null);
    setNotice(null);
    try {
      await api.deleteMovie(selected.id, deletionIds.length);
      setResult((current) => current && {
        ...current,
        content: current.content.filter((job) => !deletionIds.includes(job.id)),
        totalElements: Math.max(0, current.totalElements - deletionIds.length),
      });
      setNotice(deletionIds.length > 1
        ? `${itemTitle(selected)} was deleted. All ${deletionIds.length} sources are in Saved torrents.`
        : `${itemTitle(selected)} was deleted. Its source is in Saved torrents.`);
      dialog.current?.close();
      setRevision((value) => value + 1);
    } catch (failure) {
      if (failure instanceof ApiError && failure.code === 'MOVIE_DELETION_CHANGED') {
        setDeletionIds(null);
        setActionError('The imports sharing this movie changed. Close this dialog and reopen it to review the deletion.');
      } else {
        setActionError(failure instanceof Error ? failure.message : 'Could not delete the movie.');
      }
    } finally {
      setBusy(false);
    }
  }

  async function redownload(job: Job) {
    if (busy) return;
    setBusy(true);
    setActionError(null);
    try {
      onQueued(await api.redownload(job.id));
    } catch (failure) {
      setActionError(failure instanceof Error ? failure.message : 'Could not queue the download.');
    } finally {
      setBusy(false);
    }
  }

  const items = result?.content ?? [];
  const deletionCount = deletionIds?.length ?? 0;
  const confirmLabel = deletionCount === 2 ? 'Delete both'
    : deletionCount > 2 ? `Delete all ${deletionCount} imports` : 'Permanently delete';
  return (
    <section className="card overflow-hidden !p-0" aria-label={label}>
      <div className="flex flex-wrap items-end justify-between gap-3 p-4 sm:p-5">
        <form className="flex min-w-0 flex-1 items-end gap-2 sm:max-w-md" role="search" onSubmit={(event) => {
          event.preventDefault();
          setPage(0);
          setSearch(query.trim());
        }}>
          <label className="min-w-0 flex-1 text-sm">
            <span className="mb-1.5 block font-medium">Search {itemLabel}</span>
            <input className="input" type="search" maxLength={200} value={query} placeholder="Title or torrent name"
              onChange={(event) => setQuery(event.target.value)} />
          </label>
          <button type="submit" className="btn" aria-label="Run search"><Search size={16} aria-hidden="true" /></button>
        </form>
        <button type="button" className="btn" disabled={loading} onClick={() => setRevision((value) => value + 1)}>
          <RefreshCw size={15} aria-hidden="true" /> Refresh
        </button>
        {shows ? (
          <button type="button" className="btn btn-primary" onClick={onAddShow}>
            <Plus size={15} aria-hidden="true" /> Add TV download
          </button>
        ) : null}
      </div>

      {listError ? <p className="feedback feedback-error mx-4 mb-4" role="alert">{listError}</p> : null}
      {actionError && !selected ? <p className="feedback feedback-error mx-4 mb-4" role="alert">{actionError}</p> : null}
      {notice ? <p className="feedback feedback-success mx-4 mb-4" role="status">{notice}</p> : null}

      <div className="border-t border-edge" aria-busy={loading}>
        {loading && !items.length ? <p className="p-5 text-sm text-muted">Loading {itemLabel}…</p> : null}
        {!loading && !listError && !items.length ? (
          <div className="grid justify-items-center gap-2 px-4 py-12 text-center">
            <ItemIcon size={28} className="mb-1 text-accent" aria-hidden="true" />
            <h2 className="font-semibold">{search ? `No matching ${itemLabel}` : empty}</h2>
            <p className="text-sm text-muted">
              {search ? 'Try another title or torrent name.' : description}
            </p>
            {search ? <button className="btn mt-2" type="button" onClick={() => {
              setQuery('');
              setSearch('');
              setPage(0);
            }}>Clear search</button> : null}
          </div>
        ) : null}
        <ul className="divide-y divide-edge">
          {items.map((job) => (
            <li key={job.id} className="flex flex-wrap items-center gap-x-4 gap-y-3 px-4 py-4 sm:px-5">
              <span className="grid size-11 shrink-0 place-items-center rounded-lg border border-edge bg-ink text-accent">
                <ItemIcon size={19} aria-hidden="true" />
              </span>
              <div className="min-w-0 flex-1">
                <h2 className="break-words text-sm font-semibold">{itemTitle(job)}</h2>
                <p className="mt-1 truncate text-xs text-muted" title={saved ? job.source : job.libraryPath ?? undefined}>
                  {job.year ? `${job.year} · ` : ''}{saved ? job.source : job.libraryPath}
                </p>
              </div>
              <div className="ml-auto flex flex-wrap items-center justify-end gap-3">
                <span className="hidden text-xs text-muted lg:block">
                  {formatTimestamp(saved ? job.movieDeletedAt : job.completedAt)}
                </span>
                {saved ? (
                  <button type="button" className="btn btn-primary" disabled={busy} onClick={() => void redownload(job)}>
                    <Download size={15} aria-hidden="true" /> Download again
                  </button>
                ) : shows ? (
                  <button type="button" className="btn" onClick={() => onSelectJob(job.id)}>View import</button>
                ) : (
                  <button type="button" className="btn btn-danger" disabled={busy} onClick={() => {
                    setActionError(null);
                    setDeletionIds(null);
                    setSelected(job);
                  }}>
                    <Trash2 size={15} aria-hidden="true" /> Delete movie
                  </button>
                )}
              </div>
            </li>
          ))}
        </ul>
      </div>

      {result && result.totalPages > 1 ? (
        <div className="flex items-center justify-between gap-2 border-t border-edge p-4 text-sm text-muted">
          <button className="btn" type="button" disabled={page === 0 || loading} onClick={() => setPage(page - 1)}>Previous</button>
          <span>Page {page + 1} of {result.totalPages}</span>
          <button className="btn" type="button" disabled={page + 1 >= result.totalPages || loading} onClick={() => setPage(page + 1)}>Next</button>
        </div>
      ) : null}

      <dialog ref={dialog} className="card w-[calc(100%_-_2rem)] max-w-md space-y-4"
        aria-labelledby="delete-movie-heading" onClose={() => {
          setSelected(null);
          setActionError(null);
        }} onCancel={(event) => {
          if (busy) event.preventDefault();
        }}>
        <h2 id="delete-movie-heading" className="text-lg font-semibold">Delete {selected ? itemTitle(selected) : 'movie'}?</h2>
        {deletionCount > 1 ? (
          <p className="text-sm text-muted">
            {deletionCount} imports share this movie file. Confirming deletes the video and its imported subtitles once
            and marks all {deletionCount} imports as deleted. Their sources stay in Saved torrents.
          </p>
        ) : deletionCount === 1 ? (
          <p className="text-sm text-muted">This permanently deletes the imported video and its imported subtitles. You can download it again from Saved torrents.</p>
        ) : !actionError ? <p className="text-sm text-muted">Checking for imports that share this movie…</p> : null}
        {actionError ? <p className="feedback feedback-error" role="alert">{actionError}</p> : null}
        <div className="flex flex-wrap justify-end gap-2">
          <button type="button" className="btn" autoFocus disabled={busy} onClick={() => dialog.current?.close()}>Keep movie</button>
          <button type="button" className="btn btn-danger" disabled={busy || deletionCount === 0} onClick={() => void deleteSelected()}>
            {busy ? 'Deleting…' : confirmLabel}
          </button>
        </div>
      </dialog>
    </section>
  );
}
