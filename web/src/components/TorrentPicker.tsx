import { Download, X } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { api, type Job, type MediaType, type TorrentRelease } from '../lib/api';
import { formatBytes } from '../lib/format';

export interface TorrentTarget {
  title: string;
  source: { catalogId: string } | { type: MediaType; tmdbId: number };
}

export function TorrentPicker({ target, onClose, onQueued }: {
  target: TorrentTarget;
  onClose: () => void;
  onQueued: (job: Job) => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [releases, setReleases] = useState<TorrentRelease[] | null>(null);
  const [searchError, setSearchError] = useState('');
  const [queueError, setQueueError] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const element = dialog.current;
    element?.showModal();
    return () => element?.close();
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    api.findTorrents(target.source, controller.signal).then(setReleases).catch((failure: unknown) => {
      if (!controller.signal.aborted) {
        setSearchError(failure instanceof Error ? failure.message : 'Torrent search failed.');
      }
    });
    return () => controller.abort();
  }, [target]);

  async function queue(id: string) {
    setBusy(true);
    setQueueError('');
    try {
      const job = await api.queueTorrent(id);
      onQueued(job);
      onClose();
    } catch (failure) {
      setQueueError(failure instanceof Error ? failure.message : 'Could not queue this torrent.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <dialog ref={dialog} onCancel={(event) => { event.preventDefault(); if (!busy) onClose(); }}
      aria-labelledby="torrent-picker-title" className="card fixed inset-0 m-auto max-h-[85dvh] w-[min(94vw,48rem)] overflow-auto">
      <div className="mb-4 flex items-start justify-between gap-4">
        <div className="min-w-0">
          <h2 id="torrent-picker-title" className="text-xl font-semibold">Find torrents</h2>
          <p className="break-words text-sm text-muted">{target.title}</p>
        </div>
        <button type="button" className="btn" aria-label="Close torrent search" autoFocus disabled={busy} onClick={onClose}>
          <X size={16} aria-hidden="true" />
        </button>
      </div>
      {searchError ? <p className="feedback feedback-error" role="alert">{searchError}</p> : null}
      {!searchError && !releases ? <p className="text-sm text-muted" role="status">Searching indexers…</p> : null}
      {releases?.length === 0 ? <p className="text-sm text-muted">No torrent releases found.</p> : null}
      {queueError ? <p className="feedback feedback-error mb-3" role="alert">{queueError}</p> : null}
      <ul className="divide-y divide-edge">
        {releases?.map((release, index) => (
          <li key={release.selectionId ?? `${release.name}-${index}`} className="flex flex-wrap items-start gap-3 py-3">
            <div className="min-w-0 flex-1">
              <p className="break-words text-sm font-medium">{release.name}</p>
              <p className="mt-1 text-xs leading-relaxed text-muted">
                {release.indexer ?? 'Unknown indexer'} · {release.resolution ?? 'Unknown resolution'} · {release.codec ?? 'Unknown codec'} ·
                {' '}{release.size == null ? 'Unknown size' : formatBytes(release.size)} ·
                {' '}{release.seeders == null ? 'Unknown seeders' : `${release.seeders} seeders`} ·
                {' '}{release.leechers == null ? 'Unknown leechers' : `${release.leechers} leechers`}
              </p>
              {release.unavailableReason ? <p className="mt-1 text-xs text-muted">{release.unavailableReason}</p> : null}
            </div>
            {release.selectionId ? (
              <button type="button" className="btn btn-primary" disabled={busy} onClick={() => void queue(release.selectionId!)}>
                <Download size={15} aria-hidden="true" /> Queue release
              </button>
            ) : null}
          </li>
        ))}
      </ul>
    </dialog>
  );
}
