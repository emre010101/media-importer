import { ArrowLeft, Bookmark, Check, ChevronLeft, ChevronRight, Film, Heart, Plus, Search, Tv } from 'lucide-react';
import { type SubmitEvent, useEffect, useState } from 'react';
import { api, type CatalogCapabilities, type CatalogDetail, type CatalogSummary, type CatalogTitle,
  type MediaType, type PageResponse } from '../lib/api';
import { formatTimestamp } from '../lib/format';
import { Poster, TitleMetadata } from './CatalogArtwork';
import { StatusBadge } from './StatusBadge';
import type { TorrentTarget } from './TorrentPicker';

interface Props {
  active: boolean;
  capabilities: CatalogCapabilities | null;
  onDiscover: (title?: CatalogTitle) => void;
  onTorrents: (target: TorrentTarget) => void;
  onJob: (id: string, type: MediaType) => void;
}

export function CatalogPanel({ active, capabilities, onDiscover, onTorrents, onJob }: Props) {
  const [results, setResults] = useState<PageResponse<CatalogSummary> | null>(null);
  const [query, setQuery] = useState('');
  const [filter, setFilter] = useState('');
  const [type, setType] = useState<MediaType | ''>('');
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<string | null>(null);
  const [detail, setDetail] = useState<CatalogDetail | null>(null);
  const [adding, setAdding] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [refresh, setRefresh] = useState(0);

  useEffect(() => {
    if (!active) return;
    const request = new AbortController();
    setError('');
    if (selected) {
      api.catalogDetail(selected, request.signal).then(setDetail).catch(report);
    } else {
      api.catalog(filter, type, page, request.signal).then(setResults).catch(report);
    }
    function report(failure: unknown) {
      if (!request.signal.aborted) setError(message(failure));
    }
    return () => request.abort();
  }, [active, filter, page, refresh, selected, type]);

  function show(id: string | null) {
    setNotice('');
    setDetail(null);
    setSelected(id);
  }

  async function mutate(action: () => Promise<unknown>, success: string) {
    setBusy(true);
    setError('');
    setNotice('');
    try {
      await action();
      setRefresh(value => value + 1);
      setNotice(success);
    } catch (failure) {
      setError(message(failure));
    } finally {
      setBusy(false);
    }
  }

  function add(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    void mutate(async () => {
      const item = await api.addCatalogTitle({
        title: String(data.get('title')), mediaType: data.get('type') === 'TV' ? 'TV' : 'MOVIE',
        year: data.get('year') ? Number(data.get('year')) : null,
      });
      setAdding(false);
      show(item.id);
    }, 'Title added to the catalog.');
  }

  if (!active) return null;

  return (
    <section className="space-y-5" aria-label="Personal catalog">
      {selected ? <button className="btn" type="button" disabled={busy} onClick={() => show(null)}>
        <ArrowLeft size={16} aria-hidden="true" /> Back to catalog
      </button> : (
        <div className="card space-y-4">
          <div className="flex flex-wrap gap-2">
            <button type="button" className="btn btn-primary" onClick={() => setAdding(value => !value)} aria-expanded={adding}>
              <Plus size={16} aria-hidden="true" /> Add manually
            </button>
            <button type="button" className="btn" onClick={() => onDiscover()}>Find metadata in Discover</button>
          </div>
          {adding ? (
            <form className="grid items-end gap-3 md:grid-cols-[2fr_1fr_1fr_auto]" onSubmit={add}>
              <label className="catalog-field">New title<input className="input" name="title" required maxLength={250} /></label>
              <label className="catalog-field">Type<select className="input" name="type">
                <option value="MOVIE">Movie</option><option value="TV">TV show</option>
              </select></label>
              <label className="catalog-field">Year (optional)<input className="input" name="year" type="number" min={1800} max={2200} /></label>
              <button type="submit" className="btn" disabled={busy}>Add title</button>
            </form>
          ) : null}
          <form className="grid items-end gap-3 sm:grid-cols-[2fr_1fr_auto]" onSubmit={(event) => {
            event.preventDefault(); setPage(0); setFilter(query.trim()); setRefresh(value => value + 1);
          }}>
            <label className="catalog-field">Search catalog<input className="input" maxLength={250}
              value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Title" /></label>
            <label className="catalog-field">Show<select className="input" value={type} onChange={(event) => {
              const next = event.target.value;
              setType(next === 'MOVIE' || next === 'TV' ? next : ''); setPage(0);
            }}>
              <option value="">All titles</option><option value="MOVIE">Movies</option><option value="TV">TV shows</option>
            </select></label>
            <button type="submit" className="btn"><Search size={16} aria-hidden="true" /> Search</button>
          </form>
        </div>
      )}
      {error ? <p className="feedback feedback-error" role="alert">{error}</p> : null}
      {notice ? <p className="feedback feedback-success" role="status">{notice}</p> : null}
      {selected && detail?.title.item.id === selected ? (
        <TitleDetail key={selected} detail={detail} busy={busy} capabilities={capabilities} mutate={mutate}
          onDiscover={onDiscover} onTorrents={onTorrents} onJob={onJob} onSelect={show} />
      ) : selected ? (!error && <p className="text-sm text-muted" role="status">Loading title…</p>) : (
        <>
          {results?.content.length === 0 ? <p className="card text-sm text-muted">
            {filter || type ? 'No catalog titles match these filters.' : 'Your catalog is empty.'}
          </p> : null}
          {!results && !error ? <p className="text-sm text-muted" role="status">Loading catalog…</p> : null}
          <ul className="grid gap-3 lg:grid-cols-2 2xl:grid-cols-3">
            {results?.content.map(({ item, available }) => (
              <li key={item.id} className="card flex items-start gap-4">
                <div className="w-14 shrink-0"><Poster key={item.metadata?.posterRef} reference={item.metadata?.posterRef}
                  type={item.mediaType} /></div>
                <div className="min-w-0 flex-1 space-y-1">
                  <button type="button" className="break-words text-left font-semibold hover:text-accent" onClick={() => show(item.id)}>
                    {item.title}
                  </button>
                  <p className="text-sm text-muted">{titleLine(item)} · {available ? 'Available locally' : 'No local file'}</p>
                  <div className="flex flex-wrap gap-2 text-xs text-muted">
                    {item.watched ? <span className="inline-flex items-center gap-1"><Check size={14} /> Watched</span>
                      : <button type="button" className="btn mt-1" disabled={busy}
                        aria-label={`Mark ${item.title} watched`}
                        onClick={() => void mutate(() => api.markWatched(item.id), `${item.title} marked watched.`)}>Mark watched</button>}
                    {item.favourite ? <span className="inline-flex items-center gap-1"><Heart size={14} /> Favourite</span> : null}
                    {item.watchlist ? <span className="inline-flex items-center gap-1"><Bookmark size={14} /> On watchlist</span> : null}
                  </div>
                </div>
              </li>
            ))}
          </ul>
          {(results?.totalPages ?? 0) > 1 ? <nav className="flex items-center justify-between gap-2" aria-label="Catalog pages">
            <button type="button" className="btn" disabled={page === 0} onClick={() => setPage(value => value - 1)}>
              <ChevronLeft size={16} /> Previous
            </button>
            <span className="text-sm text-muted">Page {page + 1} of {results?.totalPages}</span>
            <button type="button" className="btn" disabled={page + 1 >= (results?.totalPages ?? 0)} onClick={() => setPage(value => value + 1)}>
              Next <ChevronRight size={16} />
            </button>
          </nav> : null}
        </>
      )}
    </section>
  );
}

interface DetailProps extends Omit<Props, 'active'> {
  detail: CatalogDetail;
  busy: boolean;
  mutate: (action: () => Promise<unknown>, success: string) => Promise<void>;
  onSelect: (id: string) => void;
}

function TitleDetail({ detail, busy, capabilities, mutate, onDiscover, onJob, onTorrents, onSelect }: DetailProps) {
  const { item, available } = detail.title;
  const [watched, setWatched] = useState(item.watched);
  useEffect(() => setWatched(item.watched), [item.watched]);

  return (
    <div className="space-y-4">
      <article className="card flex items-start gap-4 sm:gap-6">
        <div className="w-16 shrink-0 sm:w-32">
          <Poster key={item.metadata?.posterRef} reference={item.metadata?.posterRef} type={item.mediaType} />
        </div>
        <div className="min-w-0 space-y-3">
          <div className="space-y-1">
            <h2 className="break-words text-2xl font-semibold">{item.title}</h2>
            <p className="text-sm text-muted">{titleLine(item)} · {available ? 'Available locally' : 'No local file'}</p>
          </div>
          {item.metadata ? <TitleMetadata metadata={item.metadata} /> : null}
          <p className="flex flex-wrap gap-2 text-xs">
            {item.tmdbId ? <a href={`https://www.themoviedb.org/${item.mediaType === 'TV' ? 'tv' : 'movie'}/${item.tmdbId}`}
              target="_blank" rel="noreferrer">TMDB {item.tmdbId}</a> : null}
            {item.imdbId ? <a href={`https://www.imdb.com/title/${encodeURIComponent(item.imdbId)}/`}
              target="_blank" rel="noreferrer">IMDb {item.imdbId}</a> : null}
          </p>
          <div className="flex flex-wrap gap-2">
            {!item.watched ? <button type="button" className="btn btn-primary" disabled={busy}
              onClick={() => void mutate(() => api.markWatched(item.id), 'Marked watched.')}>
              <Check size={16} aria-hidden="true" /> Mark watched
            </button> : null}
            {!item.tmdbId && capabilities?.tmdb ? <button type="button" className="btn" onClick={() => onDiscover(item)}>
              Link metadata
            </button> : null}
          </div>
        </div>
      </article>
      <div className="grid gap-4 xl:grid-cols-2">
        <form className="card space-y-3" onSubmit={(event) => {
          event.preventDefault();
          const data = new FormData(event.currentTarget);
          void mutate(() => api.saveJournal(item.id, {
            watched, favourite: data.has('favourite'), watchlist: data.has('watchlist'),
            personalRating: data.get('rating') ? Number(data.get('rating')) : null,
            notes: String(data.get('notes')).trim() || null,
          }), 'Journal saved.');
        }}>
          <h3 className="font-semibold">My journal</h3>
          <div className="flex flex-wrap gap-x-4 gap-y-2 text-sm">
            <label className="catalog-check"><input type="checkbox" checked={watched}
              onChange={(event) => setWatched(event.target.checked)} /> Watched</label>
            <label className="catalog-check"><input type="checkbox" name="favourite" defaultChecked={item.favourite} /> Favourite</label>
            <label className="catalog-check"><input type="checkbox" name="watchlist" defaultChecked={item.watchlist} /> Watchlist</label>
          </div>
          <label className="catalog-field max-w-48">Personal rating (/10)<input className="input" name="rating" type="number"
            min={0} max={10} step="any" defaultValue={item.personalRating ?? ''} /></label>
          <label className="catalog-field">Private notes<textarea className="input" name="notes" maxLength={4000}
            rows={4} defaultValue={item.notes ?? ''} /></label>
          <button type="submit" className="btn btn-primary" disabled={busy}>Save journal</button>
        </form>
        <article className="card space-y-3">
          <h3 className="font-semibold">Viewing history</h3>
          <form className="space-y-3" onSubmit={(event) => {
            event.preventDefault();
            const form = event.currentTarget;
            const data = new FormData(form);
            void mutate(async () => {
              await api.addViewing(item.id, String(data.get('date')) || null, String(data.get('platform')) || null);
              form.reset();
            }, 'Viewing recorded.');
          }}>
            <div className="grid gap-3 sm:grid-cols-2">
              <label className="catalog-field">Viewing date (optional)<input className="input min-w-0" name="date" type="date" /></label>
              <label className="catalog-field">Where you watched<input className="input" name="platform" maxLength={100}
                placeholder="Cinema, Jellyfin, …" /></label>
            </div>
            <button type="submit" className="btn" disabled={busy}>Add viewing</button>
          </form>
          {detail.viewings.length ? <ul className="divide-y divide-edge text-sm">
            {detail.viewings.map(viewing => <li key={viewing.id} className="py-2">
              {viewing.viewedOn ?? 'Date unspecified'}{viewing.platform ? ` · ${viewing.platform}` : ''}
              <p className="text-xs text-muted">Recorded {formatTimestamp(viewing.recordedAt)}</p>
            </li>)}
          </ul> : <p className="text-sm text-muted">No viewings recorded.</p>}
        </article>
      </div>
      <article className="card space-y-3">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="space-y-1">
            <h3 className="font-semibold">Files and downloads</h3>
            {!detail.downloads.some(download => download.reusable) ? <p className="text-sm text-muted">
              {available ? 'A local version is available.' : 'No reusable torrent source is available.'}
            </p> : null}
          </div>
          <button type="button" className="btn" onClick={() => onTorrents({ title: item.title, source: { catalogId: item.id } })}>
            <Search size={16} aria-hidden="true" /> Find torrents
          </button>
        </div>
        <ul className="divide-y divide-edge">
          {detail.downloads.map(({ job, reusable, files }) => (
            <li className="flex flex-wrap items-start justify-between gap-3 py-3" key={job.id}>
              <div className="min-w-0 space-y-1">
                <div className="flex flex-wrap items-center gap-2">
                  <button type="button" className="break-words text-left text-sm font-medium hover:text-accent"
                    onClick={() => onJob(job.id, item.mediaType)}>{job.torrentName || job.title || item.title}</button>
                  <StatusBadge status={job.status} />
                </div>
                <p className="break-all text-xs text-muted">{job.source} · {formatTimestamp(job.completedAt ?? job.createdAt)}</p>
                {files.map(file => <p key={file.path} className="break-all text-xs text-muted">
                  {file.available ? 'Available' : 'Missing'} · {file.path}
                </p>)}
              </div>
              {reusable ? <button type="button" className="btn" disabled={busy}
                onClick={() => void mutate(() => api.queueCatalogDownload(item.id, job.id), 'Saved download queued.')}>Download again</button> : null}
            </li>
          ))}
        </ul>
      </article>
      {detail.matches.length ? <article className="card space-y-2">
        <h3 className="font-semibold">Possible matches</h3>
        <p className="text-sm text-muted">Review entries with a matching title and a compatible year before linking downloads.</p>
        <ul className="divide-y divide-edge">
          {detail.matches.map(match => <li key={match.id} className="flex flex-wrap items-center gap-2 py-2 text-sm">
            {item.mediaType === 'TV' ? <Tv size={16} aria-hidden="true" /> : <Film size={16} aria-hidden="true" />}
            <button type="button" className="mr-auto hover:text-accent" onClick={() => onSelect(match.id)}>
              {match.title}{match.year ? ` (${match.year})` : ''}
            </button>
            {match.hasDownloads ? <button type="button" className="btn" disabled={busy} onClick={() => {
              if (window.confirm(`Move downloads from “${match.title}” to this entry? Both journals will be kept.`)) {
                void mutate(() => api.moveCatalogDownloads(item.id, match.id), 'Downloads linked.');
              }
            }}>Link its downloads</button> : null}
          </li>)}
        </ul>
      </article> : null}
    </div>
  );
}

function titleLine(item: CatalogTitle) {
  return [item.mediaType === 'TV' ? 'TV show' : 'Movie', item.year].filter(Boolean).join(' · ');
}

function message(error: unknown) {
  return error instanceof Error ? error.message : 'The catalog request failed.';
}
