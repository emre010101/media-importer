# Dashboard development

- Keep static Astro output and route all API requests through
  `src/lib/api.ts`. Preserve the same-origin `/api/v1` paths.
- Use importer job data for Imported movies, Shows, and Saved torrents.
  Filter completed TV jobs in the API so search and pagination stay accurate.
  Jellyfin is an optional browsing view. File deletion in the Library is scoped
  to imported movies.
- Keep the destructive confirmation keyboard accessible. Its default focus
  belongs on Keep movie. Show API conflicts in the dialog and leave its
  confirmation available for retry.
- Use dashboard theme tokens from `src/styles/global.css` for new surfaces,
  text, and controls. Check the narrow viewport and both themes when changing
  shared layout.
- Use verified metadata from the backend for Discover and the personal
  Catalog. Preserve the active search when opening and closing details. Keep
  poster URLs same-origin and send only a backend-issued selection ID when
  queueing a Prowlarr release.
- Use a Node version supported by `package.json`. The production build uses
  the current Node 22 Alpine image.
- Run `npm run test`, `npm run build`, and `npm run test:e2e` for changes to
  the main user flows. Browser tests stub the API so they can run without
  Transmission, Jellyfin, or a real media library.
