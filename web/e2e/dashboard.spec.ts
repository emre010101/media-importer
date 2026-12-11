import { expect, test } from '@playwright/test';

const job = {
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
};

const system = {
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
    moviesUsableBytes: 1073741824,
    sameFileStore: true,
  },
  jobs: { total: 1, byStatus: { DOWNLOADING: 1 } },
  autoImportEnabled: true,
  pollIntervalSeconds: 15,
};

const jellyfinDisabled = {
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
};

test('logs a cinema title, one-click watch and rewatch on a narrow screen with providers off', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  let created = false;
  const title = { id: 'cinema', title: 'Cinema visit', mediaType: 'MOVIE', year: null, tmdbId: null, imdbId: null,
    metadata: null, watched: false, favourite: false, watchlist: false, personalRating: null, notes: null };
  const viewings: unknown[] = [];
  let journal: Record<string, unknown> = {};
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    if (path === '/api/v1/status') return route.fulfill({ json: system });
    if (path === '/api/v1/jellyfin/status') return route.fulfill({ json: jellyfinDisabled });
    if (path === '/api/v1/catalog/capabilities') return route.fulfill({ json: { tmdb: false, imdb: false, prowlarr: false } });
    if (path === '/api/v1/catalog' && request.method() === 'POST') {
      expect(request.postDataJSON()).toEqual({ title: 'Cinema visit', mediaType: 'MOVIE', year: null });
      created = true;
      return route.fulfill({ status: 201, json: title });
    }
    if (path === '/api/v1/catalog') return route.fulfill({ json: {
      content: created ? [{ item: { ...title, ...journal }, available: false }] : [], page: 0, size: 24,
      totalElements: Number(created), totalPages: Number(created),
    } });
    if (path === '/api/v1/catalog/cinema') return route.fulfill({ json: {
      title: { item: { ...title, ...journal }, available: false }, viewings, downloads: [], matches: [],
    } });
    if (path === '/api/v1/catalog/cinema/watched' || path === '/api/v1/catalog/cinema/viewings') {
      journal.watched = true;
      viewings.unshift({
        id: String(viewings.length), viewedOn: null, platform: null, recordedAt: '2026-12-10T18:00:00Z',
        ...(request.postData() ? request.postDataJSON() : {}),
      });
      return route.fulfill({ status: 204 });
    }
    if (path === '/api/v1/catalog/cinema/journal') {
      journal = request.postDataJSON();
      return route.fulfill({ status: 204 });
    }
    if (path === '/api/v1/catalog/cinema/torrents') return route.fulfill({
      status: 503, json: { code: 'PROVIDER_DISABLED', message: 'Prowlarr is disabled' },
    });
    return route.fulfill({ json: { content: [], totalPages: 0 } });
  });
  await page.goto('/');
  await page.getByRole('button', { name: 'Open navigation' }).click();
  await page.getByRole('button', { name: 'Catalog', exact: true }).click();
  await page.getByRole('button', { name: 'Add manually' }).click();
  await page.getByLabel('New title').fill('Cinema visit');
  await page.getByRole('button', { name: 'Add title' }).click();
  await expect(page.getByRole('heading', { name: 'Cinema visit' })).toBeVisible();
  await page.getByRole('button', { name: 'Mark watched' }).click();
  await expect(page.getByText('Date unspecified')).toBeVisible();
  await page.getByLabel('Viewing date (optional)').fill('2026-12-09');
  await page.getByLabel('Where you watched').fill('Cinema');
  await page.getByRole('button', { name: 'Add viewing' }).click();
  await expect(page.getByText('2026-12-09 · Cinema')).toBeVisible();
  await page.getByLabel('Favourite').check();
  await page.getByLabel('Personal rating (/10)').fill('8.5');
  await page.getByLabel('Private notes').fill('A private note');
  await page.getByRole('button', { name: 'Save journal' }).click();
  await expect(page.getByText('Journal saved.')).toBeVisible();
  expect(journal).toEqual({ watched: true, favourite: true, watchlist: false, personalRating: 8.5, notes: 'A private note' });
  await expect(page.getByText('No reusable torrent source is available.')).toBeVisible();
  await page.getByRole('button', { name: 'Find torrents' }).click();
  await expect(page.getByRole('dialog')).toContainText('Prowlarr is disabled');
  await page.getByRole('button', { name: 'Close torrent search' }).click();
  await page.getByRole('button', { name: 'Open navigation' }).click();
  await page.getByRole('button', { name: 'Use system theme' }).click();
  await expect(page.locator('html')).not.toHaveClass(/\bdark\b/);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390);
});

test('preserves Discover filters and queues only the explicitly selected release', async ({ page }) => {
  let queued = false;
  const candidate = { title: 'Discovery series', mediaType: 'TV', year: 2022, tmdbId: 55, imdbId: 'tt1234567',
    overview: 'A discovery description.', genres: ['Drama'], runtimeMinutes: 45, posterRef: 'poster.jpg',
    trailerKey: 'abcdefghijk', tmdbRating: { value: 7.2, source: 'TMDB', votes: 400 },
    imdbRating: { value: 8.5, source: 'IMDb (via OMDb)', votes: 300 } };
  const release = { selectionId: 'opaque-selection', name: 'Discovery.Series.S01E02.1080p', indexer: 'Indexer',
    resolution: '1080p', codec: null, size: null, seeders: 4, leechers: null, unavailableReason: null };
  await page.route('**/api/v1/**', async (route) => {
    const url = new URL(route.request().url());
    if (url.pathname === '/api/v1/status') return route.fulfill({ json: system });
    if (url.pathname === '/api/v1/jellyfin/status') return route.fulfill({ json: jellyfinDisabled });
    if (url.pathname === '/api/v1/catalog/capabilities') return route.fulfill({ json: { tmdb: true, imdb: true, prowlarr: true } });
    if (url.pathname === '/api/v1/discover/genres') return route.fulfill({ json: [{ id: 18, name: 'Drama' }] });
    if (url.pathname === '/api/v1/discover/TV/55') return route.fulfill({ json: candidate });
    if (url.pathname === '/api/v1/discover/TV/55/torrents') return route.fulfill({ json: [release] });
    if (url.pathname === '/api/v1/catalog/torrent-selections/opaque-selection/queue') {
      expect(route.request().method()).toBe('POST');
      expect(route.request().postData()).toBeNull();
      queued = true;
      return route.fulfill({ status: 202, json: { ...job, title: 'Discovery series', mediaType: 'TV' } });
    }
    if (url.pathname === '/api/v1/discover') {
      expect(url.searchParams.get('mediaType')).toBe('TV');
      expect(url.searchParams.get('fromYear')).toBe('2020');
      expect(url.searchParams.get('minimumRating')).toBe('8');
      expect(url.searchParams.get('ratingSource')).toBe('IMDB');
      expect(url.searchParams.get('hideWatched')).toBe('true');
      return route.fulfill({ json: { results: [candidate], page: 1, hasMore: true, candidates: 5, imdbRated: 1, imdbUnavailable: 0 } });
    }
    if (url.pathname === '/api/v1/jobs/job-1') return route.fulfill({ json: { ...job, title: 'Discovery series', mediaType: 'TV' } });
    return route.fulfill({ json: { content: [], totalPages: 0 } });
  });
  await page.goto('/');
  await page.getByRole('button', { name: 'Discover', exact: true }).click();
  await page.getByLabel('Media type').selectOption('TV');
  await page.getByLabel('Rating source').selectOption('IMDB');
  await page.getByLabel('Minimum rating').fill('8');
  await page.getByLabel('Hide watched').check();
  await page.getByRole('button', { name: 'Search', exact: true }).click();
  await expect(page.getByText('8.5/10')).toBeVisible();
  await expect(page.getByText('IMDb filtering covers')).toBeVisible();
  await page.getByRole('button', { name: 'Details & trailer' }).click();
  await expect(page.getByRole('link', { name: 'Watch trailer' })).toBeVisible();
  await page.getByRole('button', { name: 'Back to results' }).click();
  await expect(page.getByLabel('Minimum rating')).toHaveValue('8');
  await expect(page.getByLabel('Hide watched')).toBeChecked();
  await page.getByRole('button', { name: 'Find torrents' }).click();
  await expect(page.getByRole('dialog')).toContainText('Unknown codec');
  expect(queued).toBe(false);
  await page.getByRole('button', { name: 'Queue release' }).click();
  await expect.poll(() => queued).toBe(true);
  await expect(page.getByRole('heading', { name: 'Downloads', exact: true })).toBeVisible();
});

test('queues a download and navigates the dashboard without backend access', async ({ page }) => {
  let posted: { source?: string } | null = null;
  const pageErrors: Error[] = [];
  page.on('pageerror', (error) => pageErrors.push(error));

  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;

    if (path === '/api/v1/jobs' && request.method() === 'POST') {
      posted = request.postDataJSON() as { source?: string };
      await route.fulfill({ status: 202, json: job });
      return;
    }
    if (path === '/api/v1/jobs' && url.searchParams.has('movieDeleted')) {
      await route.fulfill({ json: { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 } });
      return;
    }
    if (path === '/api/v1/jobs/job-1') {
      await route.fulfill({ json: job });
      return;
    }
    if (path === '/api/v1/jobs') {
      await route.fulfill({
        json: { content: [job], page: 0, size: 20, totalElements: 1, totalPages: 1 },
      });
      return;
    }
    if (path === '/api/v1/status') {
      await route.fulfill({ json: system });
      return;
    }
    if (path === '/api/v1/jellyfin/status') {
      await route.fulfill({ json: jellyfinDisabled });
      return;
    }
    await route.fulfill({ status: 404, json: { message: 'not mocked' } });
  });

  await page.goto('/');

  await expect(page.getByRole('heading', { name: 'Overview' })).toBeVisible();
  await page.getByRole('button', { name: 'View downloads' }).click();
  await expect(page.getByTestId('job-job-1')).toContainText('The Matrix');

  await page.getByLabel('Source').fill('magnet:?xt=urn:btih:newhash');
  await page.getByRole('button', { name: 'Queue download' }).click();

  await expect.poll(() => posted?.source).toBe('magnet:?xt=urn:btih:newhash');
  await expect(page.getByRole('status')).toContainText('Queued');

  await page.getByRole('button', { name: 'Library' }).click();
  await expect(page.getByText('No imported movies yet')).toBeVisible();
  await page.getByRole('button', { name: 'Jellyfin', exact: true }).click();
  await expect(page.getByText(/Jellyfin is optional and currently disabled/)).toBeVisible();

  await page.getByRole('button', { name: 'System', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Transmission' })).toBeVisible();
  await expect(page.getByText('connected', { exact: true })).toBeVisible();
  expect(pageErrors).toEqual([]);
});

test('confirms movie deletion and re-downloads from saved torrents on mobile', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  let deleted = false;
  let queued = false;
  const movie = {
    ...job,
    status: 'COMPLETED',
    libraryPath: '/media/movies/The Matrix (1999)/The Matrix (1999).mkv',
    completedAt: '2026-01-01T00:02:00Z',
    allowedTransitions: [],
  };
  const saved = { ...movie, movieDeletedAt: '2026-01-02T00:00:00Z' };
  const newJob = { ...job, id: 'job-2', status: 'QUEUED' };
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    switch (url.pathname) {
      case '/api/v1/jobs/job-1/movie':
        if (request.method() === 'GET') {
          await route.fulfill({ json: { jobIds: [movie.id] } });
          return;
        }
        expect(request.method()).toBe('DELETE');
        expect(url.searchParams.get('expectedJobs')).toBe('1');
        deleted = true;
        await route.fulfill({ json: saved });
        return;
      case '/api/v1/jobs/job-1/redownload':
        expect(request.method()).toBe('POST');
        queued = true;
        await route.fulfill({ status: 202, json: newJob });
        return;
      case '/api/v1/jobs/job-2':
        await route.fulfill({ json: newJob });
        return;
      case '/api/v1/jobs': {
        const filter = url.searchParams.get('movieDeleted');
        const content = filter === 'false' ? (deleted ? [] : [movie])
          : filter === 'true' ? (deleted ? [saved] : []) : (queued ? [newJob] : [movie]);
        await route.fulfill({ json: { content, page: 0, size: 20, totalElements: content.length, totalPages: +!!content.length } });
        return;
      }
      case '/api/v1/status':
        await route.fulfill({ json: system });
        return;
      case '/api/v1/jellyfin/status':
        await route.fulfill({ json: jellyfinDisabled });
        return;
      default:
        await route.fulfill({ status: 404, json: { message: 'not mocked' } });
    }
  });

  await page.goto('/');
  await page.getByRole('button', { name: 'Open navigation' }).click();
  await page.getByRole('button', { name: 'Library', exact: true }).click();
  await page.getByRole('button', { name: 'Delete movie' }).click();
  const dialog = page.getByRole('dialog', { name: 'Delete The Matrix?' });
  await expect(dialog.getByRole('button', { name: 'Keep movie' })).toBeFocused();
  await dialog.getByRole('button', { name: 'Keep movie' }).click();
  await expect(dialog).toBeHidden();
  expect(deleted).toBe(false);

  await page.getByRole('button', { name: 'Delete movie' }).click();
  await dialog.getByRole('button', { name: 'Permanently delete' }).click();
  await expect(page.getByText('The Matrix was deleted. Its source is in Saved torrents.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Delete movie' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Saved torrents', exact: true }).click();
  await page.getByRole('button', { name: 'Download again' }).click();
  await expect(page.getByRole('heading', { name: 'Downloads', exact: true })).toBeVisible();
  await expect(page.getByTestId('job-job-2')).toContainText('The Matrix');
});

test('confirms both imports before deleting one shared movie file', async ({ page }) => {
  const first = {
    ...job,
    status: 'COMPLETED',
    libraryPath: '/media/movies/The Matrix (1999)/The Matrix (1999).mkv',
  };
  const second = { ...first, id: 'job-2' };
  let deleted = false;
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    switch (url.pathname) {
      case '/api/v1/jobs/job-1/movie':
        if (request.method() === 'GET') {
          await route.fulfill({ json: { jobIds: [first.id, second.id] } });
          return;
        }
        expect(request.method()).toBe('DELETE');
        expect(url.searchParams.get('expectedJobs')).toBe('2');
        deleted = true;
        await route.fulfill({ json: first });
        return;
      case '/api/v1/jobs': {
        const saved = url.searchParams.get('movieDeleted') === 'true';
        const content = saved === deleted ? [first, second] : [];
        await route.fulfill({ json: { content, totalElements: content.length, totalPages: +!!content.length } });
        return;
      }
      case '/api/v1/status':
        await route.fulfill({ json: system });
        return;
      case '/api/v1/jellyfin/status':
        await route.fulfill({ json: jellyfinDisabled });
        return;
      default:
        await route.fulfill({ status: 404 });
    }
  });

  await page.goto('/');
  await page.getByRole('button', { name: 'Library', exact: true }).click();
  await page.getByRole('button', { name: 'Delete movie' }).first().click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('2 imports share this movie file.');
  expect(deleted).toBe(false);
  await dialog.getByRole('button', { name: 'Delete both' }).click();
  await expect(page.getByText('No imported movies yet')).toBeVisible();
  await page.getByRole('button', { name: 'Saved torrents', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Download again' })).toHaveCount(2);
});

test('recovers from an outage and queues and lists TV imports in Shows', async ({ page }) => {
  let online = false;
  let submitted: { mediaType?: string } | undefined;
  const tvJob = {
    ...job,
    id: 'tv-1',
    title: 'Example Show',
    mediaType: 'TV',
    status: 'COMPLETED',
    libraryPath: '/media/shows/Example Show/Season 01/Example Show S01E01.mkv',
  };
  await page.route('**/api/v1/**', async (route) => {
    if (!online) {
      await route.fulfill({ status: 502, body: 'Bad Gateway' });
      return;
    }
    const request = route.request();
    const url = new URL(request.url());
    if (url.pathname === '/api/v1/status') await route.fulfill({ json: system });
    else if (url.pathname === '/api/v1/jellyfin/status') await route.fulfill({ json: jellyfinDisabled });
    else if (url.pathname === '/api/v1/jobs/tv-1') await route.fulfill({ json: tvJob });
    else if (url.pathname === '/api/v1/jobs' && request.method() === 'POST') {
      submitted = request.postDataJSON();
      await route.fulfill({ status: 202, json: { ...tvJob, status: 'QUEUED' } });
    } else if (url.pathname === '/api/v1/jobs' && url.searchParams.get('mediaType') === 'TV') {
      expect(url.searchParams.get('status')).toBe('COMPLETED');
      const content = submitted ? [tvJob] : [];
      await route.fulfill({ json: { content, totalPages: content.length, totalElements: content.length } });
    } else await route.fulfill({ json: { content: [], totalPages: 0, totalElements: 0 } });
  });
  await page.goto('/');
  await expect(page.getByRole('alert')).toHaveText(/Media Importer is offline/);
  online = true;
  await page.getByRole('button', { name: 'Try again' }).click();
  await expect(page.getByText('System online')).toBeVisible();
  await page.getByRole('button', { name: 'Library', exact: true }).click();
  await page.getByRole('button', { name: 'Shows', exact: true }).click();
  await expect(page.getByText('No imported shows yet')).toBeVisible();
  await page.getByRole('button', { name: 'Add TV download' }).click();
  await expect(page.getByLabel('Media type')).toHaveValue('tv');
  await page.getByLabel('Source').fill('magnet:?xt=urn:btih:example');
  await page.getByRole('button', { name: 'Queue download' }).click();
  await expect.poll(() => submitted?.mediaType).toBe('TV');
  await page.getByRole('button', { name: 'Library', exact: true }).click();
  const shows = page.getByRole('region', { name: 'Imported shows' });
  await expect(shows.getByRole('heading', { name: 'Example Show' })).toBeVisible();
  await expect(shows.getByRole('button', { name: 'Delete movie' })).toHaveCount(0);
  await shows.getByRole('button', { name: 'View import' }).click();
  await expect(page.getByTestId('job-tv-1')).toContainText('Example Show');
});
