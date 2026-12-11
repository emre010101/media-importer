import { Film, Play, Tv } from 'lucide-react';
import { useState } from 'react';
import { api, type ExternalRating, type MediaType, type Metadata } from '../lib/api';

export function Poster({ reference, type }: { reference?: string | null; type: MediaType }) {
  const [failed, setFailed] = useState(false);
  const Icon = type === 'TV' ? Tv : Film;
  return (
    <div className="relative grid aspect-[2/3] w-full place-items-center overflow-hidden rounded-lg border border-edge bg-ink text-muted">
      {reference && !failed ? (
        <img src={api.posterUrl(reference)} alt="" loading="lazy" decoding="async" width={342} height={513}
          className="absolute inset-0 size-full object-cover" onError={() => setFailed(true)} />
      ) : <Icon size={28} aria-hidden="true" />}
    </div>
  );
}

export function RatingText({ rating }: { rating: ExternalRating }) {
  return (
    <span className="inline-flex flex-wrap gap-x-1.5 rounded-lg border border-edge bg-ink px-2 py-1 text-xs text-muted">
      <strong className="text-fg">{rating.value.toFixed(1)}/10</strong>
      {rating.source}{rating.votes == null ? '' : ` · ${rating.votes.toLocaleString()} votes`}
    </span>
  );
}

export function TitleMetadata({ metadata }: { metadata: Metadata }) {
  const details = [metadata.runtimeMinutes ? `${metadata.runtimeMinutes} min` : null, ...metadata.genres].filter(Boolean);
  return (
    <div className="space-y-3">
      {details.length ? <p className="text-sm text-muted">{details.join(' · ')}</p> : null}
      <div className="flex flex-wrap gap-2">
        {metadata.tmdbRating ? <RatingText rating={metadata.tmdbRating} /> : null}
        {metadata.imdbRating ? <RatingText rating={metadata.imdbRating} /> : null}
      </div>
      {metadata.overview ? <p className="max-w-3xl text-sm leading-relaxed text-fg">{metadata.overview}</p> : null}
      {metadata.trailerKey && /^[a-zA-Z0-9_-]{11}$/.test(metadata.trailerKey) ? (
        <a href={`https://www.youtube.com/watch?v=${metadata.trailerKey}`} target="_blank" rel="noreferrer" className="btn">
          <Play size={15} aria-hidden="true" /> Watch trailer
        </a>
      ) : null}
    </div>
  );
}
