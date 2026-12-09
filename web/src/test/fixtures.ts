import type { Job, JellyfinStatus, SystemStatus } from '../lib/api';

export function makeJob(overrides: Partial<Job> = {}): Job {
  return {
    id: 'job-1',
    status: 'DOWNLOADING',
    sourceType: 'MAGNET',
    source: 'magnet:?xt=urn:btih:abc',
    title: 'The Matrix',
    year: 1999,
    torrentHash: 'abc',
    torrentName: 'The.Matrix.1999.1080p',
    progress: 0.45,
    downloadedBytes: 450,
    totalBytes: 1000,
    downloadRate: 1024,
    etaSeconds: 125,
    failureCode: null,
    failureMessage: null,
    reviewReason: null,
    selectedFileIndex: null,
    libraryPath: null,
    retryCount: 0,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:01:00Z',
    completedAt: null,
    movieDeletedAt: null,
    nextAttemptAt: null,
    allowedTransitions: ['PAUSED', 'CANCELLED'],
    ...overrides,
  };
}

export function makeJellyfinStatus(overrides: Partial<JellyfinStatus> = {}): JellyfinStatus {
  return {
    integrationEnabled: false,
    configured: false,
    reachable: false,
    serverName: null,
    version: null,
    publicUrl: 'http://localhost:8096',
    scanState: 'DISABLED',
    lastScanRequestedAt: null,
    lastScanCompletedAt: null,
    message: null,
    indexingVerification: 'unknown',
    ...overrides,
  };
}

export function makeSystemStatus(overrides: Partial<SystemStatus> = {}): SystemStatus {
  return {
    timestamp: '2026-01-01T00:00:00Z',
    application: 'media-importer',
    version: '1.0.0',
    apiVersion: 'v1',
    status: 'UP',
    transmission: {
      connected: true,
      message: null,
      version: '4.1.4',
      rpcVersion: '6.0.0',
      downloadDir: '/media/downloads/completed',
      incompleteDir: '/media/downloads/incomplete',
    },
    storage: {
      completedDir: '/media/downloads/completed',
      incompleteDir: '/media/downloads/incomplete',
      moviesDir: '/media/movies',
      moviesUsableBytes: 1024 * 1024 * 1024,
      sameFileStore: true,
    },
    jobs: { total: 2, byStatus: { DOWNLOADING: 1, COMPLETED: 1 } },
    autoImportEnabled: true,
    pollIntervalSeconds: 15,
    ...overrides,
  };
}
