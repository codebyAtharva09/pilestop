import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

export default defineConfig({
  plugins: [react()],
  // the corridor files live in ../data and are imported as text, so there is one copy of the road
  server: { fs: { allow: ['..'] } },
  build: { chunkSizeWarningLimit: 1500 },
});
