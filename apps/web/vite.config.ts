import type { ProxyOptions } from 'vite';
import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';
import { HttpsProxyAgent } from 'https-proxy-agent';
import { stripIdentifyingHeaders } from './src/devProxy.ts';

// The dev server (and `vite preview`) proxy the data services so the browser
// talks to a single origin. In docker compose the upstreams are service names;
// on a bare cloud VM they default to the ports compose publishes.
const tiles = process.env.ORBIT_TILES_UPSTREAM ?? 'http://127.0.0.1:8080';
const valhalla = process.env.ORBIT_VALHALLA_UPSTREAM ?? 'http://127.0.0.1:8002';
// Public-transport routing: a MOTIS server. Development defaults to Transitous
// (community-run, for open-source non-commercial use, light on resources —
// https://transitous.org/api/); production should self-host MOTIS.
const transit = process.env.ORBIT_TRANSIT_UPSTREAM ?? 'https://api.transitous.org';
// Corporate / sandbox networks: honour HTTPS_PROXY for the outbound transit call.
const outboundProxy = process.env.HTTPS_PROXY ?? process.env.https_proxy;

// Every proxied request drops the browser's cookies, Referer, Origin, languages,
// client hints and forwarding headers (X-Forwarded-For, …) and gets a neutral
// User-Agent: the upstreams need none of them, and /transit goes to a third party.
const privateHeaders: Pick<ProxyOptions, 'configure'> = {
  configure: (p) => {
    p.on('proxyReq', (req) => stripIdentifyingHeaders(req));
  },
};

const proxy = {
  '/data': {
    target: tiles,
    changeOrigin: true,
    rewrite: (p: string) => p.replace(/^\/data/, ''),
    ...privateHeaders,
  },
  '/transit': {
    target: transit,
    changeOrigin: true,
    secure: true,
    rewrite: (p: string) => p.replace(/^\/transit/, ''),
    ...privateHeaders,
    ...(outboundProxy && transit.startsWith('https:') ? { agent: new HttpsProxyAgent(outboundProxy) } : {}),
  },
  '/valhalla': {
    target: valhalla,
    changeOrigin: true,
    rewrite: (p: string) => p.replace(/^\/valhalla/, ''),
    ...privateHeaders,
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
