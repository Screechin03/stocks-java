import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// The browser only ever talks to this origin; Vite forwards API calls to the gateway. Same origin = no CORS needed.
const gateway = 'http://127.0.0.1:8080';

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    // Vite refuses requests for other host names (DNS rebinding). Allow Cloudflare quick tunnels, for sharing a link.
    allowedHosts: ['.trycloudflare.com'],
    proxy: {
      '/api': gateway,
      '/auth': gateway,
      '/ws': { target: gateway, ws: true },
    },
  },
  build: { chunkSizeWarningLimit: 1200 },
});
