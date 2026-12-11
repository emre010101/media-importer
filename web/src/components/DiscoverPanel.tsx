import { ArrowLeft, BookmarkPlus, Check, ChevronLeft, ChevronRight, Search } from 'lucide-react';
import { type SubmitEvent, useEffect, useRef, useState } from 'react';
import { api, type CatalogCapabilities, type CatalogTitle, type DiscoveryPage, type MediaType,
  type Metadata, type RatingSource } from '../lib/api';
import { Poster, RatingText, TitleMetadata } from './CatalogArtwork';
import type { TorrentTarget } from './TorrentPicker';

type Props = {
  active: boolean;
  capabilities: CatalogCapabilities | null;
  attachTo?: CatalogTitle;
  onLinked: () => void;
  onTorrents: (target: TorrentTarget) => void;
};

interface Filters {
  q: string;
  mediaType: MediaType;
  fromYear: string;
  toYear: string;
  minimumRating: string;
  minimumVotes: string;
  genre: string;
  ratingSource: RatingSource;
  hideWatched: boolean;
}

export function DiscoverPanel({ active, capabilities, attachTo, onLinked, onTorrents }: Props) {
  const [filters, setFilters] = useState<Filters>({
    q: attachTo?.title ?? '', mediaType: attachTo?.mediaType ?? 'MOVIE', fromYear: attachTo ? '' : '2020',
    toYear: '', minimumRating: attachTo ? '' : '7.0', minimumVotes: '', genre: '', ratingSource: 'TMDB', hideWatched: false,
  });
  const [applied, setApplied] = useState<Filters | null>(null);
  const [genres, setGenres] = useState<{ id: number; name: string }[]>([]);
  const [genreError, setGenreError] = useState('');
  const [results, setResults] = useState<DiscoveryPage | null>(null);
  const [selected, setSelected] = useState<Metadata | null>(null);
  const [fullDetails, setFullDetails] = useState<Metadata | null>(null);
  const [saved, setSaved] = useState<Record<string, { watched: boolean }>>({});
  const [error, setError] = useState('');
  const [detailError, setDetailError] = useState('');
  const [notice, setNotice] = useState('');
  const [searching, setSearching] = useState(false);
  const [busy, setBusy] = useState(false);
  const searchRequest = useRef<AbortController | null>(null);

  useEffect(() => {
    if (!active || !capabilities?.tmdb) return;
    const request = new AbortController();
    setGenres([]);
    setGenreError('');
    api.discoveryGenres(filters.mediaType, request.signal).then(setGenres).catch(() => {
      if (!request.signal.aborted) setGenreError('Genre filters are temporarily unavailable.');
    });
    return () => request.abort();
  }, [active, capabilities?.tmdb, filters.mediaType]);

  useEffect(() => () => searchRequest.current?.abort(), []);

  useEffect(() => {
    if (!active || !selected) return;
    const request = new AbortController();
    setFullDetails(null);
    setDetailError('');
    api.discoveryDetails(selected.mediaType, selected.tmdbId, applied?.ratingSource === 'IMDB', request.signal)
      .then(setFullDetails).catch((failure: unknown) => {
        if (!request.signal.aborted) setDetailError(message(failure));
      });
    return () => request.abort();
  }, [active, applied?.ratingSource, selected]);

  function change<K extends keyof Filters>(key: K, value: Filters[K]) {
    setFilters(current => ({ ...current, [key]: value, ...(key === 'mediaType' ? { genre: '' } : {}) }));
  }

  async function search(criteria: Filters, page: number) {
    searchRequest.current?.abort();
    const request = new AbortController();
    searchRequest.current = request;
    setError('');
    setNotice('');
    setSearching(true);
    const query = new URLSearchParams({ page: String(page) });
    for (const [key, value] of Object.entries(criteria)) {
      if (value !== '') query.set(key, String(value));
    }
    try {
      const response = await api.discover(query, request.signal);
      if (request.signal.aborted) return;
      setResults(response);
      setApplied(criteria);
    } catch (failure) {
      if (!request.signal.aborted) setError(message(failure));
    } finally {
      if (!request.signal.aborted) setSearching(false);
    }
  }

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (filters.fromYear && filters.toYear && Number(filters.fromYear) > Number(filters.toYear)) {
      setError('The start year must be on or before the end year.');
      return;
    }
    void search(filters, 1);
  }

  async function save(item: Metadata, watched: boolean) {
    setBusy(true);
    setNotice('');
    setError('');
    try {
      const title = await api.saveCatalogMetadata(item.mediaType, item.tmdbId, watched, attachTo?.id);
      setSaved(previous => ({ ...previous, [keyOf(item)]: { watched: title.watched } }));
      setNotice(watched ? `${item.title} marked watched.` : `${item.title} added to the catalog.`);
      if (attachTo) onLinked();
    } catch (failure) {
      setError(message(failure));
    } finally {
      setBusy(false);
    }
  }

  function actions(item: Metadata) {
    const state = saved[keyOf(item)];
    return <div className="flex flex-wrap gap-2">
      <button type="button" className="btn btn-primary" disabled={busy || Boolean(state)}
        onClick={() => void save(item, false)}>
        <BookmarkPlus size={15} aria-hidden="true" /> {attachTo ? 'Use this match' : state ? 'In catalog' : 'Add to catalog'}
      </button>
      {!attachTo ? <>
        <button type="button" className="btn" disabled={busy || state?.watched}
          onClick={() => void save(item, true)}>
          <Check size={15} aria-hidden="true" /> {state?.watched ? 'Watched' : 'Mark watched'}
        </button>
        <button type="button" className="btn" onClick={() => onTorrents({
          title: item.title, source: { type: item.mediaType, tmdbId: item.tmdbId },
        })}>Find torrents</button>
      </> : null}
    </div>;
  }

  const items = results?.results.filter(item => !applied?.hideWatched || !saved[keyOf(item)]?.watched);
  const metadata = fullDetails && selected
    ? { ...fullDetails, imdbRating: fullDetails.imdbRating ?? selected.imdbRating } : selected;
  const disabled = capabilities?.tmdb === false;

  if (!active) return null;

  return (
    <section className="space-y-5" aria-label="Discover titles">
      {attachTo && !selected ? <button type="button" className="btn" onClick={onLinked}>
        <ArrowLeft size={16} aria-hidden="true" /> Back to catalog
      </button> : null}
      {error ? <p className="feedback feedback-error" role="alert">{error}</p> : null}
      {notice ? <p className="feedback feedback-success" role="status">{notice}</p> : null}
      {metadata ? <>
        <button type="button" className="btn" onClick={() => { setSelected(null); setFullDetails(null); setError(''); }}>
          <ArrowLeft size={16} aria-hidden="true" /> Back to results
        </button>
        <article className="card flex items-start gap-4 sm:gap-6">
          <div className="w-16 shrink-0 sm:w-32">
            <Poster key={metadata.posterRef} reference={metadata.posterRef} type={metadata.mediaType} />
          </div>
          <div className="min-w-0 space-y-3">
            <h2 className="break-words text-2xl font-semibold">{metadata.title}</h2>
            <p className="text-sm text-muted">{mediaLine(metadata)}</p>
            <TitleMetadata metadata={metadata} />
            {detailError ? <p className="feedback feedback-error" role="alert">{detailError}</p> : null}
            {!fullDetails && !detailError ? <p className="text-sm text-muted" role="status">Loading title details…</p> : null}
            {actions(metadata)}
          </div>
        </article>
      </> : <>
        <form className="card space-y-4" onSubmit={submit}>
          {attachTo ? <p className="font-semibold">Find a metadata match for {attachTo.title}</p> : null}
          {disabled ? <p className="feedback border-edge text-muted">TMDB is disabled. Configure TMDB_READ_TOKEN to use Discover.</p> : null}
          <fieldset disabled={disabled || searching} className="space-y-4 disabled:opacity-70">
            <div className="grid items-end gap-3 sm:grid-cols-[minmax(0,2fr)_minmax(0,1fr)_auto]">
              <label className="catalog-field">Title search<input className="input" type="search" maxLength={250}
                placeholder="Title (optional)" value={filters.q} onChange={(e) => change('q', e.target.value)} /></label>
              <label className="catalog-field">Media type<select className="input" value={filters.mediaType}
                disabled={Boolean(attachTo)} onChange={(e) => change('mediaType', e.target.value === 'TV' ? 'TV' : 'MOVIE')}>
                <option value="MOVIE">Movies</option><option value="TV">TV shows</option>
              </select></label>
              <button type="submit" className="btn btn-primary"><Search size={16} aria-hidden="true" /> Search</button>
            </div>
            <div className="grid gap-3 sm:grid-cols-3 xl:grid-cols-6">
              <label className="catalog-field">From year<input className="input" type="number" min={1800} max={2200}
                value={filters.fromYear} onChange={(e) => change('fromYear', e.target.value)} /></label>
              <label className="catalog-field">To year<input className="input" type="number" min={1800} max={2200}
                value={filters.toYear} onChange={(e) => change('toYear', e.target.value)} /></label>
              <label className="catalog-field">Rating source<select className="input" value={filters.ratingSource}
                onChange={(e) => change('ratingSource', e.target.value === 'IMDB' ? 'IMDB' : 'TMDB')}>
                <option value="TMDB">TMDB</option>
                <option value="IMDB" disabled={capabilities?.imdb === false}>IMDb via OMDb</option>
              </select></label>
              <label className="catalog-field">Minimum rating<input className="input" type="number" min={0} max={10}
                step="any" value={filters.minimumRating} onChange={(e) => change('minimumRating', e.target.value)} /></label>
              <label className="catalog-field">Minimum votes<input className="input" type="number" min={0} step={1}
                value={filters.minimumVotes} onChange={(e) => change('minimumVotes', e.target.value)} /></label>
              <label className="catalog-field">Genre<select className="input" value={filters.genre}
                onChange={(e) => change('genre', e.target.value)}>
                <option value="">All genres</option>
                {genres.map(genre => <option value={genre.id} key={genre.id}>{genre.name}</option>)}
              </select></label>
            </div>
            <div className="flex flex-wrap items-center gap-x-5 gap-y-2">
              <label className="catalog-check"><input type="checkbox" checked={filters.hideWatched}
                onChange={(e) => change('hideWatched', e.target.checked)} /> Hide watched</label>
              {genreError ? <p className="text-xs text-muted">{genreError}</p> : null}
            </div>
          </fieldset>
        </form>
        {searching ? <p className="text-sm text-muted" role="status">Searching TMDB…</p> : null}
        {results && applied?.ratingSource === 'IMDB' ? <p className="card text-sm text-muted">
          IMDb filtering covers the candidates fetched on this page. Verified IMDb ratings for {results.imdbRated} of{' '}
          {results.candidates} titles returned by TMDB.
          {results.imdbUnavailable ? ` Rating lookups unavailable for ${results.imdbUnavailable} titles. The provider may be busy or rate limited.` : ''}
        </p> : null}
        {results && items?.length === 0 && !searching ? <p className="card text-sm text-muted">
          No titles match these filters on this page.{results.hasMore ? ' More candidates are available on the next page.' : ''}
        </p> : null}
        <ul className="grid gap-4 2xl:grid-cols-2">
          {items?.map(item => {
            const rating = applied?.ratingSource === 'IMDB' ? item.imdbRating : item.tmdbRating;
            return <li key={keyOf(item)} className="card flex items-start gap-4">
              <div className="w-16 shrink-0 sm:w-24">
                <Poster key={item.posterRef} reference={item.posterRef} type={item.mediaType} />
              </div>
              <div className="min-w-0 flex-1 space-y-2.5">
                <button type="button" className="break-words text-left text-lg font-semibold hover:text-accent"
                  onClick={() => setSelected(item)}>{item.title}</button>
                <p className="text-sm text-muted">{mediaLine(item)}</p>
                {rating ? <RatingText rating={rating} /> : <p className="text-xs text-muted">No TMDB rating</p>}
                {item.overview ? <p className="line-clamp-3 text-sm text-muted">{item.overview}</p> : null}
                <button type="button" className="text-sm text-accent hover:underline" onClick={() => setSelected(item)}>
                  Details &amp; trailer
                </button>
                {actions(item)}
              </div>
            </li>;
          })}
        </ul>
        {results && applied && (results.hasMore || results.page > 1) ? <nav className="flex items-center justify-between gap-2" aria-label="Discovery pages">
          <button type="button" className="btn" disabled={searching || results.page === 1}
            onClick={() => void search(applied, results.page - 1)}><ChevronLeft size={16} /> Previous</button>
          <span className="text-sm text-muted">Page {results.page}</span>
          <button type="button" className="btn" disabled={searching || !results.hasMore}
            onClick={() => void search(applied, results.page + 1)}>Next <ChevronRight size={16} /></button>
        </nav> : null}
      </>}
    </section>
  );
}

function keyOf(item: Metadata) {
  return `${item.mediaType}-${item.tmdbId}`;
}

function mediaLine(item: Metadata) {
  return [item.mediaType === 'TV' ? 'TV show' : 'Movie', item.year].filter(Boolean).join(' · ');
}

function message(error: unknown) {
  return error instanceof Error ? error.message : 'The discovery request failed.';
}
