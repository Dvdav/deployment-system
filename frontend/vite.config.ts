import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';
import { ServerResponse } from 'node:http';

export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      '/api': {
        target: process.env.BACKEND_URL || 'http://127.0.0.1:8080',
        configure(proxy) {
          proxy.on('error', (_error, _request, response) => {
            if (response instanceof ServerResponse && !response.headersSent) {
              response.writeHead(502, { 'X-Backend-Unreachable': '1' });
              response.end();
            }
          });
        },
      },
    },
  },
});
