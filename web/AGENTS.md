# Dashboard development

- Keep static Astro output and route all API requests through
  `src/lib/api.ts`. Preserve the same-origin `/api/v1` paths.
- Use importer job data for Imported movies and Saved torrents. Jellyfin is an
  optional browsing view. Only imported jobs can initiate a file deletion.
- Keep the destructive confirmation keyboard accessible. Its default focus
  belongs on Keep movie. Show API conflicts in the dialog and leave its
  confirmation available for retry.
- Use dashboard theme tokens from `src/styles/global.css` for new surfaces,
  text, and controls. Check the narrow viewport and both themes when changing
  shared layout.
- Use a Node version supported by `package.json`. The production build uses
  the current Node 22 Alpine image.
- Run `npm run test`, `npm run build`, and `npm run test:e2e` for changes to
  the main user flows. Browser tests stub the API so they can run without
  Transmission, Jellyfin, or a real media library.
