import { defineConfig } from 'astro/config';
import react from '@astrojs/react';

// Static output: the production image only serves generated files through
// Nginx. There is no Node.js runtime in production.
export default defineConfig({
  output: 'static',
  integrations: [react()],
  server: {
    host: '127.0.0.1',
    port: 4321,
  },
  vite: {
    server: {
      proxy: {
        // Development only. In production Nginx proxies the same paths.
        '/api': {
          target: process.env.API_DEV_URL ?? 'http://127.0.0.1:8080',
          changeOrigin: true,
        },
      },
    },
  },
});
