import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

const api = process.env.SANAHETKI_API_ORIGIN ?? 'http://127.0.0.1:8080';

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    proxy: { '/api': api, '/daily-session.js': api },
  },
});
