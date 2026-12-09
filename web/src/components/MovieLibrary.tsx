import { useEffect, useRef, useState } from 'react';
import { Archive, Download, Film, RefreshCw, Search, Trash2 } from 'lucide-react';
import { api, type Job, type PageResponse } from '../lib/api';
import { formatTimestamp } from '../lib/format';

interface Props {
  saved: boolean;
  onQueued: (job: Job) => void;
}

function movieTitle(job: Job) {
  return job.title ?? job.torrentName ?? 'Untitled movie';
}

export function MovieLibrary({ saved, onQueued }: Props) {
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
  const dialog = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const request = new AbortController();
    setLoading(true);
    setListError(null);
    void api.listJobs({ movieDeleted: saved, page, q: search || undefined }, request.signal)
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
        setListError(failure instanceof Error ? failure.message : 'Could not load the movie list.');
        setLoading(false);
      });
    return () => request.abort();
  }, [page, revision, saved, search]);

  useEffect(() => {
    if (selected) dialog.current?.showModal();
  }, [selected]);

  async function deleteSelected() {
    if (!selected || busy) return;
    setBusy(true);
    setActionError(null);
    setNotice(null);
    try {
      await api.deleteMovie(selected.id);
      setResult((current) => current && {
        ...current,
        content: current.content.filter((job) => job.id !== selected.id),
        totalElements: current.totalElements - 1,
      });
      setNotice(`${movieTitle(selected)} was deleted. Its source is in Saved torrents.`);
      dialog.current?.close();
      setRevision((value) => value + 1);
    } catch (failure) {
      setActionError(failure instanceof Error ? failure.message : 'Could not delete the movie.');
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
  const EmptyIcon = saved ? Archive : Film;

  return (
    <section className="card overflow-hidden !p-0" aria-label={saved ? 'Saved torrents' : 'Imported movies'}>
      <div className="flex flex-wrap items-end justify-between gap-3 p-4 sm:p-5">
        <form className="flex min-w-0 flex-1 items-end gap-2 sm:max-w-md" role="search" onSubmit={(event) => {
          event.preventDefault();
          setPage(0);
          setSearch(query.trim());
        }}>
          <label className="min-w-0 flex-1 text-sm">
            <span className="mb-1.5 block font-medium">Search {saved ? 'saved torrents' : 'movies'}</span>
            <input className="input" type="search" maxLength={200} value={query} placeholder="Title or torrent name"
              onChange={(event) => setQuery(event.target.value)} />
          </label>
          <button type="submit" className="btn" aria-label="Run search"><Search size={16} aria-hidden="true" /></button>
        </form>
        <button type="button" className="btn" disabled={loading} onClick={() => setRevision((value) => value + 1)}>
          <RefreshCw size={15} aria-hidden="true" /> Refresh
        </button>
      </div>

      {listError ? <p className="feedback feedback-error mx-4 mb-4" role="alert">{listError}</p> : null}
      {actionError && !selected ? <p className="feedback feedback-error mx-4 mb-4" role="alert">{actionError}</p> : null}
      {notice ? <p className="feedback feedback-success mx-4 mb-4" role="status">{notice}</p> : null}

      <div className="border-t border-edge" aria-busy={loading}>
        {loading && !items.length ? <p className="p-5 text-sm text-muted">Loading movies…</p> : null}
        {!loading && !listError && !items.length ? (
          <div className="grid justify-items-center gap-2 px-4 py-12 text-center">
            <EmptyIcon size={28} className="mb-1 text-accent" aria-hidden="true" />
            <h2 className="font-semibold">{search ? 'No matching movies' : saved ? 'No saved torrents yet' : 'No imported movies yet'}</h2>
            <p className="text-sm text-muted">
              {search ? 'Try another title or torrent name.' : saved
                ? 'Sources from deleted movies appear here for re-download.'
                : 'Movies appear here when an import completes.'}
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
                <EmptyIcon size={19} aria-hidden="true" />
              </span>
              <div className="min-w-0 flex-1">
                <h2 className="break-words text-sm font-semibold">{movieTitle(job)}</h2>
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
                ) : (
                  <button type="button" className="btn btn-danger" disabled={busy} onClick={() => {
                    setActionError(null);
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
        <h2 id="delete-movie-heading" className="text-lg font-semibold">Delete {selected ? movieTitle(selected) : 'movie'}?</h2>
        <p className="text-sm text-muted">This permanently deletes the imported video and its imported subtitles. You can download it again from Saved torrents.</p>
        {actionError ? <p className="feedback feedback-error" role="alert">{actionError}</p> : null}
        <div className="flex flex-wrap justify-end gap-2">
          <button type="button" className="btn" autoFocus disabled={busy} onClick={() => dialog.current?.close()}>Keep movie</button>
          <button type="button" className="btn btn-danger" disabled={busy} onClick={() => void deleteSelected()}>
            {busy ? 'Deleting…' : 'Permanently delete'}
          </button>
        </div>
      </dialog>
    </section>
  );
}
