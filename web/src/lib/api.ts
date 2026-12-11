export type JobStatus =
  | 'QUEUED'
  | 'SUBMITTING'
  | 'DOWNLOADING'
  | 'VERIFYING'
  | 'READY_TO_IMPORT'
  | 'IMPORTING'
  | 'NEEDS_REVIEW'
  | 'COMPLETED'
  | 'PAUSED'
  | 'FAILED'
  | 'CANCELLED';

export interface Job {
  id: string;
  status: JobStatus;
  mediaType?: 'MOVIE' | 'TV';
  sourceType: string;
  source: string;
  title: string | null;
  year: number | null;
  torrentHash: string | null;
  torrentName: string | null;
  progress: number;
  downloadedBytes: number;
  totalBytes: number;
  downloadRate: number;
  etaSeconds: number;
  failureCode: string | null;
  failureMessage: string | null;
  reviewReason: string | null;
  selectedFileIndex: number | null;
  libraryPath: string | null;
  retryCount: number;
  createdAt: string;
  updatedAt: string;
  completedAt: string | null;
  movieDeletedAt: string | null;
  nextAttemptAt: string | null;
  allowedTransitions: JobStatus[];
}

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export type MediaType = 'MOVIE' | 'TV';
export type RatingSource = 'TMDB' | 'IMDB';

export interface ExternalRating {
  value: number;
  votes: number | null;
  source: string;
}

export interface Metadata {
  mediaType: MediaType;
  title: string;
  year: number | null;
  tmdbId: number;
  imdbId: string | null;
  overview: string | null;
  genres: string[];
  runtimeMinutes: number | null;
  posterRef: string | null;
  trailerKey: string | null;
  tmdbRating: ExternalRating | null;
  imdbRating: ExternalRating | null;
}

export interface Journal {
  watched: boolean;
  favourite: boolean;
  watchlist: boolean;
  personalRating: number | null;
  notes: string | null;
}

export interface CatalogTitle extends Journal {
  id: string;
  mediaType: MediaType;
  title: string;
  year: number | null;
  tmdbId: number | null;
  imdbId: string | null;
  metadata: Metadata | null;
}

export interface CatalogSummary {
  item: CatalogTitle;
  available: boolean;
}

export interface CatalogDetail {
  title: CatalogSummary;
  viewings: { id: string; viewedOn: string | null; platform: string | null; recordedAt: string }[];
  downloads: { job: Job; available: boolean; reusable: boolean; files: { path: string; available: boolean }[] }[];
  matches: { id: string; title: string; year: number | null; hasDownloads: boolean }[];
}

export interface CatalogCapabilities {
  tmdb: boolean;
  imdb: boolean;
  prowlarr: boolean;
}

export interface DiscoveryPage {
  results: Metadata[];
  page: number;
  hasMore: boolean;
  candidates: number;
  imdbRated: number;
  imdbUnavailable: number;
}

export interface TorrentRelease {
  selectionId: string | null;
  name: string;
  indexer: string | null;
  resolution: string | null;
  codec: string | null;
  size: number | null;
  seeders: number | null;
  leechers: number | null;
  unavailableReason: string | null;
}

export interface SystemStatus {
  timestamp: string;
  application: string;
  version: string;
  apiVersion: string;
  status: 'UP' | 'DEGRADED' | string;
  transmission: {
    connected: boolean;
    message: string | null;
    version: string | null;
    rpcVersion: string | null;
    downloadDir: string | null;
    incompleteDir: string | null;
  };
  storage: {
    completedDir: string;
    incompleteDir: string;
    moviesDir: string;
    moviesUsableBytes: number;
    sameFileStore: boolean;
  };
  jobs: {
    total: number;
    byStatus: Record<string, number>;
  };
  autoImportEnabled: boolean;
  pollIntervalSeconds: number;
}

export interface JellyfinStatus {
  integrationEnabled: boolean;
  configured: boolean;
  reachable: boolean;
  serverName: string | null;
  version: string | null;
  publicUrl: string;
  scanState: 'DISABLED' | 'IDLE' | 'REQUESTED' | 'SUCCEEDED' | 'FAILED' | string;
  lastScanRequestedAt: string | null;
  lastScanCompletedAt: string | null;
  message: string | null;
  indexingVerification: string;
}

export interface JellyfinItem {
  id: string;
  name: string;
  year: number | null;
  posterUrl: string;
}

export interface ScanResponse {
  accepted: boolean;
  scanState: string;
  lastScanRequestedAt: string | null;
  lastScanCompletedAt: string | null;
  message: string | null;
}

export interface CreateJobInput {
  source: string;
  title?: string;
  year?: number;
  mediaType?: 'MOVIE' | 'TV';
}

export interface ResolveJobInput {
  title?: string;
  year?: number;
  fileIndex?: number;
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}

export function isImporterUnavailable(failure: unknown): boolean {
  return failure instanceof ApiError
    && (failure.code === 'IMPORTER_UNAVAILABLE' || [0, 502, 503, 504].includes(failure.status));
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(path, {
      ...init,
      headers: {
        Accept: 'application/json',
        ...(init?.body ? { 'Content-Type': 'application/json' } : {}),
        ...init?.headers,
      },
    });
  } catch (failure) {
    if (init?.signal?.aborted) throw failure;
    throw new ApiError(0, 'NETWORK_ERROR', 'Could not reach the media importer API.');
  }

  if (!response.ok) {
    let code = 'HTTP_' + response.status;
    let message = `Request failed with HTTP ${response.status}.`;
    try {
      const body = (await response.json()) as { code?: string; message?: string };
      if (typeof body.code === 'string') {
        code = body.code;
      }
      if (typeof body.message === 'string' && body.message.length > 0) {
        message = body.message;
      }
    } catch {
      // Keep the generic message when the body is not JSON.
    }
    throw new ApiError(response.status, code, message);
  }

  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}

export const api = {
  catalogCapabilities(signal?: AbortSignal) {
    return request<CatalogCapabilities>('/api/v1/catalog/capabilities', { signal });
  },

  catalog(q: string, type: MediaType | '', page: number, signal?: AbortSignal) {
    const query = new URLSearchParams({ q, page: String(page) });
    if (type) query.set('mediaType', type);
    return request<PageResponse<CatalogSummary>>(`/api/v1/catalog?${query}`, { signal });
  },

  catalogDetail(id: string, signal?: AbortSignal) {
    return request<CatalogDetail>(`/api/v1/catalog/${encodeURIComponent(id)}`, { signal });
  },

  addCatalogTitle(input: { title: string; mediaType: MediaType; year: number | null }) {
    return request<CatalogTitle>('/api/v1/catalog', { method: 'POST', body: JSON.stringify(input) });
  },

  saveCatalogMetadata(mediaType: MediaType, tmdbId: number, watched: boolean, attachTo?: string) {
    return request<CatalogTitle>('/api/v1/catalog/from-metadata', {
      method: 'POST', body: JSON.stringify({ mediaType, tmdbId, watched, attachTo }),
    });
  },

  saveJournal(id: string, input: Journal) {
    return request<void>(`/api/v1/catalog/${encodeURIComponent(id)}/journal`, {
      method: 'PUT', body: JSON.stringify(input),
    });
  },

  markWatched(id: string) {
    return request<void>(`/api/v1/catalog/${encodeURIComponent(id)}/watched`, { method: 'POST' });
  },

  addViewing(id: string, viewedOn: string | null, platform: string | null) {
    return request<void>(`/api/v1/catalog/${encodeURIComponent(id)}/viewings`, {
      method: 'POST', body: JSON.stringify({ viewedOn, platform }),
    });
  },

  moveCatalogDownloads(to: string, from: string) {
    return request<void>(`/api/v1/catalog/${encodeURIComponent(to)}/imports/${encodeURIComponent(from)}`, {
      method: 'POST',
    });
  },

  queueCatalogDownload(id: string, jobId: string) {
    return request<Job>(`/api/v1/catalog/${encodeURIComponent(id)}/downloads/${encodeURIComponent(jobId)}/queue`,
      { method: 'POST' });
  },

  discover(query: URLSearchParams, signal?: AbortSignal) {
    return request<DiscoveryPage>(`/api/v1/discover?${query}`, { signal });
  },

  discoveryGenres(type: MediaType, signal?: AbortSignal) {
    return request<{ id: number; name: string }[]>(`/api/v1/discover/genres?mediaType=${type}`, { signal });
  },

  discoveryDetails(type: MediaType, id: number, imdb: boolean, signal?: AbortSignal) {
    return request<Metadata>(`/api/v1/discover/${type}/${id}?imdb=${imdb}`, { signal });
  },

  findTorrents(target: { catalogId: string } | { type: MediaType; tmdbId: number }, signal?: AbortSignal) {
    const path = 'catalogId' in target ? `catalog/${encodeURIComponent(target.catalogId)}`
      : `discover/${target.type}/${target.tmdbId}`;
    return request<TorrentRelease[]>(`/api/v1/${path}/torrents`, { signal });
  },

  queueTorrent(id: string) {
    return request<Job>(`/api/v1/catalog/torrent-selections/${encodeURIComponent(id)}/queue`, { method: 'POST' });
  },

  posterUrl(reference: string) {
    return `/api/v1/catalog/posters/${encodeURIComponent(reference)}`;
  },

  listJobs(
    params: { page?: number; size?: number; status?: string; q?: string; movieDeleted?: boolean; mediaType?: 'MOVIE' | 'TV' } = {},
    signal?: AbortSignal,
  ) {
    const query = new URLSearchParams();
    query.set('page', String(params.page ?? 0));
    query.set('size', String(params.size ?? 20));
    if (params.status) {
      query.set('status', params.status);
    }
    if (params.q) {
      query.set('q', params.q);
    }
    if (params.movieDeleted !== undefined) {
      query.set('movieDeleted', String(params.movieDeleted));
    }
    if (params.mediaType) {
      query.set('mediaType', params.mediaType);
    }
    return request<PageResponse<Job>>(`/api/v1/jobs?${query.toString()}`, { signal });
  },

  createJob(input: CreateJobInput) {
    return request<Job>('/api/v1/jobs', {
      method: 'POST',
      body: JSON.stringify(input),
    });
  },

  getJob(id: string, signal?: AbortSignal) {
    return request<Job>(`/api/v1/jobs/${encodeURIComponent(id)}`, { signal });
  },

  previewMovieDeletion(id: string, signal?: AbortSignal) {
    return request<{ jobIds: string[] }>(`/api/v1/jobs/${encodeURIComponent(id)}/movie`, { signal });
  },

  deleteMovie(id: string, expectedJobs: number) {
    return request<Job>(`/api/v1/jobs/${encodeURIComponent(id)}/movie?expectedJobs=${expectedJobs}`, { method: 'DELETE' });
  },

  redownload(id: string) {
    return request<Job>(`/api/v1/jobs/${encodeURIComponent(id)}/redownload`, { method: 'POST' });
  },

  pauseJob(id: string) {
    return request<Job>(`/api/v1/jobs/${encodeURIComponent(id)}/pause`, { method: 'POST' });
  },

  resumeJob(id: string) {
    return request<Job>(`/api/v1/jobs/${encodeURIComponent(id)}/resume`, { method: 'POST' });
  },

  retryJob(id: string) {
    return request<Job>(`/api/v1/jobs/${encodeURIComponent(id)}/retry`, { method: 'POST' });
  },

  cancelJob(id: string, deleteFiles = false) {
    const query = deleteFiles ? '?deleteFiles=true' : '';
    return request<Job>(`/api/v1/jobs/${encodeURIComponent(id)}/cancel${query}`, { method: 'POST' });
  },

  importJob(id: string) {
    return request<Job>(`/api/v1/jobs/${encodeURIComponent(id)}/import`, { method: 'POST' });
  },

  resolveJob(id: string, input: ResolveJobInput) {
    return request<Job>(`/api/v1/jobs/${encodeURIComponent(id)}/resolve`, {
      method: 'POST',
      body: JSON.stringify(input),
    });
  },

  status() {
    return request<SystemStatus>('/api/v1/status');
  },

  jellyfinStatus() {
    return request<JellyfinStatus>('/api/v1/jellyfin/status');
  },

  jellyfinLibrary(q?: string, limit = 24) {
    const query = new URLSearchParams({ limit: String(limit) });
    if (q) {
      query.set('q', q);
    }
    return request<JellyfinItem[]>(`/api/v1/jellyfin/library?${query.toString()}`);
  },

  jellyfinScan() {
    return request<ScanResponse>('/api/v1/jellyfin/scan', { method: 'POST' });
  },
};
