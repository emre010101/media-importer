import { useCallback, useEffect, useRef, useState } from 'react';
import { Archive, Film, Library, Tv } from 'lucide-react';
import {
  api,
  isImporterUnavailable,
  type CatalogCapabilities,
  type CatalogTitle,
  type CreateJobInput,
  type Job,
  type JellyfinStatus,
  type ResolveJobInput,
  type SystemStatus,
} from '../lib/api';
import { AddJobForm } from './AddJobForm';
import { CatalogPanel } from './CatalogPanel';
import { DiscoverPanel } from './DiscoverPanel';
import { TorrentPicker, type TorrentTarget } from './TorrentPicker';
import { JobCard, type JobAction } from './JobCard';
import { LibraryPanel } from './LibraryPanel';
import { ImportedLibrary } from './ImportedLibrary';
import { SettingsPanel } from './SettingsPanel';
import { SystemPanel } from './SystemPanel';
import { OverviewPanel } from './OverviewPanel';
import { HistoryPanel } from './HistoryPanel';
import { Sidebar, type Page } from './Sidebar';
import { ThemeProvider } from '../lib/theme';

const PAGE_TITLES: Record<Page, string> = {
  overview: 'Overview',
  downloads: 'Downloads',
  library: 'Library',
  catalog: 'Catalog',
  discover: 'Discover',
  history: 'Job history',
  system: 'System',
  settings: 'Settings',
};

const STATUS_OPTIONS = [
  '',
  'QUEUED',
  'SUBMITTING',
  'DOWNLOADING',
  'VERIFYING',
  'READY_TO_IMPORT',
  'IMPORTING',
  'NEEDS_REVIEW',
  'COMPLETED',
  'PAUSED',
  'FAILED',
  'CANCELLED',
];

function AppContent() {
  const [hydrated, setHydrated] = useState(false);
  const [page, setPage] = useState<Page>('overview');
  const [capabilities, setCapabilities] = useState<CatalogCapabilities | null>(null);
  const [metadataMatch, setMetadataMatch] = useState<CatalogTitle | undefined>();
  const [torrentTarget, setTorrentTarget] = useState<TorrentTarget | null>(null);
  const [focusedJobId, setFocusedJobId] = useState<string | null>(null);
  const [focusedJob, setFocusedJob] = useState<Job | null>(null);
  const [libraryView, setLibraryView] = useState<'movies' | 'shows' | 'saved' | 'jellyfin'>('movies');
  const [initialMediaType, setInitialMediaType] = useState<'MOVIE' | 'TV'>('MOVIE');
  const [jobs, setJobs] = useState<Job[]>([]);
  const [total, setTotal] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [pageIndex, setPageIndex] = useState(0);
  const [statusFilter, setStatusFilter] = useState('');
  const [query, setQuery] = useState('');
  const [appliedQuery, setAppliedQuery] = useState('');
  const [loadingJobs, setLoadingJobs] = useState(true);
  const [busyJob, setBusyJob] = useState<string | null>(null);
  const [scanBusy, setScanBusy] = useState(false);
  const [system, setSystem] = useState<SystemStatus | null>(null);
  const [systemUnavailable, setSystemUnavailable] = useState(false);
  const [jellyfin, setJellyfin] = useState<JellyfinStatus | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const jobsRequest = useRef<AbortController | null>(null);

  useEffect(() => {
    setHydrated(true);
  }, []);

  const refreshJobs = useCallback(async () => {
    jobsRequest.current?.abort();
    const request = new AbortController();
    jobsRequest.current = request;
    try {
      const [response, selected] = await Promise.all([
        api.listJobs({ page: pageIndex, size: 20, status: statusFilter || undefined, q: appliedQuery || undefined }, request.signal),
        focusedJobId ? api.getJob(focusedJobId, request.signal).catch(() => null) : Promise.resolve(null),
      ]);
      if (request.signal.aborted) return;
      setJobs(response.content);
      setFocusedJob(selected);
      setTotal(response.totalElements);
      setTotalPages(Math.max(1, response.totalPages));
    } catch (failure) {
      if (!request.signal.aborted) {
        if (isImporterUnavailable(failure)) setSystemUnavailable(true);
        else setError(failure instanceof Error ? failure.message : 'Could not load jobs.');
      }
    } finally {
      if (!request.signal.aborted) setLoadingJobs(false);
    }
  }, [pageIndex, statusFilter, appliedQuery, focusedJobId]);

  const refreshStatuses = useCallback(async () => {
    const systemCheck = api.status().then((status) => {
      setSystem(status);
      setSystemUnavailable(false);
    }).catch(() => setSystemUnavailable(true));
    const jellyfinCheck = api.jellyfinStatus().then(setJellyfin).catch(() => setJellyfin(null));
    await Promise.all([systemCheck, jellyfinCheck]);
  }, []);

  useEffect(() => {
    if (page !== 'downloads' || systemUnavailable) return;
    setLoadingJobs(true);
    void refreshJobs();
    const jobsTimer = window.setInterval(() => {
      if (document.visibilityState === 'visible') {
        void refreshJobs();
      }
    }, 5000);
    return () => {
      jobsRequest.current?.abort();
      window.clearInterval(jobsTimer);
    };
  }, [page, refreshJobs, systemUnavailable]);

  useEffect(() => {
    void refreshStatuses();
    const statusTimer = window.setInterval(() => {
      if (document.visibilityState === 'visible') {
        void refreshStatuses();
      }
    }, 15000);
    return () => {
      window.clearInterval(statusTimer);
    };
  }, [refreshStatuses]);

  const showDownloads = (id: string | null = null, mediaType: 'MOVIE' | 'TV' = 'MOVIE') => {
    setFocusedJobId(id);
    setFocusedJob(null);
    setPageIndex(0);
    setQuery('');
    setAppliedQuery('');
    setStatusFilter('');
    setInitialMediaType(mediaType);
    setPage('downloads');
  };

  const runAction = async (action: JobAction, job: Job) => {
    if (action === 'cancel' && !window.confirm('Cancel this job? This cannot be undone.')) {
      return;
    }
    setBusyJob(job.id);
    setError(null);
    setNotice(null);
    try {
      if (action === 'pause') {
        await api.pauseJob(job.id);
      } else if (action === 'resume') {
        await api.resumeJob(job.id);
      } else if (action === 'retry') {
        await api.retryJob(job.id);
      } else if (action === 'import') {
        await api.importJob(job.id);
      } else if (action === 'cancel') {
        await api.cancelJob(job.id);
      }
      const messages: Record<JobAction, string> = {
        pause: 'Job paused.', resume: 'Job resumed.', retry: 'Retry queued.',
        import: 'Import requested.', cancel: 'Job cancelled.',
      };
      setNotice(messages[action]);
      await Promise.all([refreshJobs(), refreshStatuses()]);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'The action failed.');
    } finally {
      setBusyJob(null);
    }
  };

  const createJob = async (input: CreateJobInput) => {
    const job = await api.createJob(input);
    queued(job);
  };

  const queued = (job: Job) => {
    setNotice(`Queued ${job.title ?? job.torrentName ?? 'download'}.`);
    showDownloads(job.id, job.mediaType ?? 'MOVIE');
    setFocusedJob(job);
    void refreshStatuses();
  };

  useEffect(() => {
    if (page !== 'catalog' && page !== 'discover') return;
    const request = new AbortController();
    api.catalogCapabilities(request.signal).then(setCapabilities).catch(() => {
      // Action requests surface their own connectivity errors.
    });
    return () => request.abort();
  }, [page]);

  function openDiscover(title?: CatalogTitle) {
    setMetadataMatch(title);
    setPage('discover');
  }

  function closeMetadataMatch() {
    setMetadataMatch(undefined);
    setPage('catalog');
  }

  const resolveJob = async (job: Job, input: ResolveJobInput) => {
    setBusyJob(job.id);
    setError(null);
    try {
      await api.resolveJob(job.id, input);
      setNotice('Job resolved.');
      await Promise.all([refreshJobs(), refreshStatuses()]);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Could not resolve the job.');
    } finally {
      setBusyJob(null);
    }
  };

  const requestScan = async () => {
    setScanBusy(true);
    setError(null);
    try {
      const response = await api.jellyfinScan();
      setNotice(response.message ?? `Jellyfin scan ${response.scanState.toLowerCase()}.`);
      await refreshStatuses();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Could not request a Jellyfin scan.');
    } finally {
      setScanBusy(false);
    }
  };

  const openJellyfin = () => {
    const url = jellyfin?.publicUrl;
    if (url) {
      window.open(url, '_blank', 'noopener,noreferrer');
    }
  };

  return (
    <div className="min-h-screen md:grid md:grid-cols-[15rem_minmax(0,1fr)]" inert={!hydrated}>
      <Sidebar
        page={page}
        setPage={(next) => { setMetadataMatch(undefined); setPage(next); }}
        system={system}
        jellyfin={jellyfin}
        onOpenJellyfin={openJellyfin}
      />
      <main id="main-content" className="mx-auto w-full max-w-[90rem] space-y-6 px-4 py-6 sm:px-7 lg:px-10 lg:py-9">
        <header className="flex flex-wrap items-center justify-between gap-3 border-b border-edge pb-5">
          <h1 className="text-3xl font-semibold tracking-tight sm:text-4xl">{PAGE_TITLES[page]}</h1>
          <span className="inline-flex items-center gap-2 rounded-full border border-edge bg-panel px-3 py-1.5 text-xs font-medium text-muted">
            <span className={`size-2 rounded-full ${systemUnavailable || system?.status === 'DEGRADED'
              ? 'bg-amber-500' : system?.status === 'UP' ? 'bg-emerald-500' : 'bg-slate-400'}`} aria-hidden="true" />
            {systemUnavailable ? 'API unavailable' : system?.status === 'UP' ? 'System online'
              : system ? 'System degraded' : 'Checking system'}
          </span>
        </header>
        {systemUnavailable ? (
          <div className="feedback feedback-error flex flex-wrap items-center justify-between gap-3" role="alert">
            <div>
              <p className="font-semibold">Media Importer is offline</p>
              <p>Check that the importer is running and its media storage is mounted and writable.</p>
            </div>
            <button type="button" className="btn" onClick={() => void refreshStatuses()}>Try again</button>
          </div>
        ) : null}
        {error && !systemUnavailable ? (
          <div className="feedback feedback-error flex items-start justify-between gap-3" role="alert">
            <span>{error}</span>
            <button className="underline" type="button" onClick={() => setError(null)}>
              Dismiss
            </button>
          </div>
        ) : null}
        {notice ? (
          <div className="feedback feedback-success flex items-start justify-between gap-3" role="status">
            <span>{notice}</span>
            <button className="underline" type="button" onClick={() => setNotice(null)}>
              Dismiss
            </button>
          </div>
        ) : null}

        <div className="space-y-6" hidden={systemUnavailable}>
        {page === 'overview' ? (
          <OverviewPanel
            system={system}
            onRefresh={() => void refreshStatuses()}
            onShowDownloads={showDownloads}
          />
        ) : null}

        {page === 'downloads' ? (
          <div className="grid items-start gap-5 xl:grid-cols-[21rem_minmax(0,1fr)]">
            <AddJobForm initialMediaType={initialMediaType} onSubmit={createJob} />
            <section className="min-w-0 space-y-3" aria-label="Download jobs">
              {focusedJobId && focusedJob?.id === focusedJobId ? (
                <div className="space-y-2">
                  <div className="flex items-center justify-between gap-2">
                    <h2 className="text-sm font-semibold">Selected job</h2>
                    <button className="btn" type="button" onClick={() => setFocusedJobId(null)}>Close details</button>
                  </div>
                  <JobCard
                    job={focusedJob}
                    busy={busyJob !== null}
                    highlighted
                    onAction={(action, target) => void runAction(action, target)}
                    onResolve={(target, input) => void resolveJob(target, input)}
                  />
                </div>
              ) : null}
              <form
                className="card flex flex-wrap items-end gap-2"
                onSubmit={(event) => {
                  event.preventDefault();
                  setPageIndex(0);
                  setAppliedQuery(query.trim());
                }}
                aria-label="Filter jobs"
              >
                <label className="block min-w-0 flex-1 text-sm">
                  <span className="mb-1 block text-fg">Search</span>
                  <input
                    className="input"
                    value={query}
                    maxLength={200}
                    onChange={(event) => setQuery(event.target.value)}
                    placeholder="Title, torrent name or source"
                  />
                </label>
                <label className="block text-sm">
                  <span className="mb-1 block text-fg">Status</span>
                  <select
                    className="input"
                    value={statusFilter}
                    onChange={(event) => {
                      setStatusFilter(event.target.value);
                      setPageIndex(0);
                    }}
                  >
                    {STATUS_OPTIONS.map((status) => (
                      <option key={status || 'all'} value={status}>
                        {status ? status.replaceAll('_', ' ') : 'All statuses'}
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
                    setPageIndex(0);
                  }}
                >
                  Clear
                </button>
              </form>

              <div className="flex items-center justify-between text-sm text-muted">
                <span>
                  {loadingJobs ? 'Loading…' : `${total} job${total === 1 ? '' : 's'}`}
                </span>
                <button className="btn" type="button" onClick={() => void refreshJobs()}>
                  Refresh
                </button>
              </div>

              <div className="space-y-3">
                {jobs.filter((job) => job.id !== focusedJob?.id || !focusedJobId).map((job) => (
                  <JobCard
                    key={job.id}
                    job={job}
                    busy={busyJob !== null}
                    highlighted={focusedJobId === job.id}
                    onAction={(action, target) => void runAction(action, target)}
                    onResolve={(target, input) => void resolveJob(target, input)}
                  />
                ))}
                {!loadingJobs && jobs.length === 0 ? (
                  <p className="card text-sm text-muted">
                    No jobs match this filter. Add a magnet link to get started.
                  </p>
                ) : null}
              </div>

              {totalPages > 1 ? (
                <div className="flex items-center justify-between text-sm text-muted">
                  <button
                    className="btn"
                    type="button"
                    disabled={pageIndex === 0}
                    onClick={() => setPageIndex((value) => Math.max(0, value - 1))}
                  >
                    Previous
                  </button>
                  <span>
                    Page {pageIndex + 1} of {totalPages}
                  </span>
                  <button
                    className="btn"
                    type="button"
                    disabled={pageIndex + 1 >= totalPages}
                    onClick={() => setPageIndex((value) => value + 1)}
                  >
                    Next
                  </button>
                </div>
              ) : null}
            </section>
          </div>
        ) : null}

        {page === 'library' ? (
          <div className="space-y-4">
            <div className="view-switcher" role="group" aria-label="Library views">
              <button type="button" aria-pressed={libraryView === 'movies'} onClick={() => setLibraryView('movies')}>
                <Film size={16} aria-hidden="true" /> Imported movies
              </button>
              <button type="button" aria-pressed={libraryView === 'shows'} onClick={() => setLibraryView('shows')}>
                <Tv size={16} aria-hidden="true" /> Shows
              </button>
              <button type="button" aria-pressed={libraryView === 'saved'} onClick={() => setLibraryView('saved')}>
                <Archive size={16} aria-hidden="true" /> Saved torrents
              </button>
              <button type="button" aria-pressed={libraryView === 'jellyfin'} onClick={() => setLibraryView('jellyfin')}>
                <Library size={16} aria-hidden="true" /> Jellyfin
              </button>
            </div>
            {libraryView === 'jellyfin' ? (
              <LibraryPanel
                status={jellyfin}
                scanBusy={scanBusy}
                onScan={() => void requestScan()}
                onRefresh={() => void refreshStatuses()}
              />
            ) : (
              <ImportedLibrary key={libraryView} view={libraryView} onQueued={queued}
                onSelectJob={showDownloads} onAddShow={() => showDownloads(null, 'TV')} />
            )}
          </div>
        ) : null}

        <div hidden={page !== 'catalog'}>
          <CatalogPanel active={page === 'catalog' && !systemUnavailable} capabilities={capabilities}
            onDiscover={openDiscover} onTorrents={setTorrentTarget} onJob={showDownloads} />
        </div>
        <div hidden={page !== 'discover' || Boolean(metadataMatch)}>
          <DiscoverPanel active={page === 'discover' && !metadataMatch && !systemUnavailable}
            capabilities={capabilities} onLinked={closeMetadataMatch} onTorrents={setTorrentTarget} />
        </div>
        {page === 'discover' && metadataMatch ? <DiscoverPanel key={metadataMatch.id} active={!systemUnavailable}
          capabilities={capabilities} attachTo={metadataMatch} onLinked={closeMetadataMatch} onTorrents={setTorrentTarget} /> : null}
        {torrentTarget ? <TorrentPicker target={torrentTarget} onClose={() => setTorrentTarget(null)} onQueued={queued} /> : null}

        {page === 'history' ? (
          <HistoryPanel onSelectJob={showDownloads} />
        ) : null}

        {page === 'system' ? (
          <SystemPanel system={system} jellyfin={jellyfin} onRefresh={() => void refreshStatuses()} />
        ) : null}

        {page === 'settings' ? <SettingsPanel system={system} jellyfin={jellyfin} /> : null}
        </div>
      </main>

    </div>
  );
}

export function App() {
  return (
    <ThemeProvider>
      <AppContent />
    </ThemeProvider>
  );
}
