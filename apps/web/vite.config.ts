import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

// The dev server (and `vite preview`) proxy the data services so the browser
// talks to a single origin. In docker compose the upstreams are service names;
// on a bare cloud VM they default to the ports compose publishes.
const tiles = process.env.ORBIT_TILES_UPSTREAM ?? 'http://127.0.0.1:8080';
const valhalla = process.env.ORBIT_VALHALLA_UPSTREAM ?? 'http://127.0.0.1:8002';

const proxy = {
  '/data': { target: tiles, changeOrigin: true, rewrite: (p: string) => p.replace(/^\/data/, '') },
  '/valhalla': {
    target: valhalla,
    changeOrigin: true,
    rewrite: (p: string) => p.replace(/^\/valhalla/, ''),
  },
};

// Vite rejects unknown Host headers. Allow the usual cloud dev-environment
// domains; ORBIT_ALLOWED_HOSTS=example.com,.other.dev adds more ("all" disables the check).
const extraHosts = process.env.ORBIT_ALLOWED_HOSTS;
const allowedHosts: true | string[] =
  extraHosts === 'all'
    ? true
    : ['localhost', '.app.github.dev', '.gitpod.io', '.githubpreview.dev', ...(extraHosts?.split(',').filter(Boolean) ?? [])];

export default defineConfig({
  plugins: [react()],
  worker: { format: 'es' },
  server: { port: 5173, strictPort: true, proxy, allowedHosts },
  preview: { port: 4173, proxy, allowedHosts },
  build: {
    target: 'es2022',
    sourcemap: true,
    chunkSizeWarningLimit: 1500,
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts'],
  },
});
