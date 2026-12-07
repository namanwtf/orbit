/**
 * Header hygiene for the dev / preview server proxies (vite.config.ts).
 *
 * The proxy passes every browser header on by default. Requests go same-origin
 * to the dev server, so the browser attaches every cookie set for that host
 * (cookies are not port-scoped), the page URL as Referer, its languages, client
 * hints, and whatever forwarding headers a port forwarder added. None of that is
 * needed by the tile server, Valhalla or a MOTIS server such as Transitous, so it
 * is removed before the request leaves, and the browser's User-Agent is replaced.
 */

/** Exact header names (lower case) that identify the browser, the page or the user. */
export const IDENTIFYING_HEADERS: readonly string[] = [
  'cookie',
  'authorization',
  'proxy-authorization',
  'referer',
  'origin',
  'accept-language',
  'user-agent',
  'forwarded',
  'via',
  'x-real-ip',
  'x-client-ip',
  'client-ip',
  'true-client-ip',
  'cf-connecting-ip',
  'fastly-client-ip',
  'x-cluster-client-ip',
];

/** Header prefixes: X-Forwarded-For/-Host/-Proto/…, and client hints (Sec-CH-UA, platform, model, …). */
const IDENTIFYING_PREFIXES = ['x-forwarded-', 'sec-ch-'];

export function isIdentifyingHeader(name: string): boolean {
  const n = name.toLowerCase();
  return IDENTIFYING_HEADERS.includes(n) || IDENTIFYING_PREFIXES.some((p) => n.startsWith(p));
}

/** The subset of Node's http.ClientRequest the proxy hands to 'proxyReq'. */
export interface OutgoingHeaders {
  getHeaderNames(): string[];
  removeHeader(name: string): void;
  setHeader(name: string, value: string): unknown;
}

/** Neutral User-Agent for proxied requests: names the project, never the browser or the developer. */
export const RELAY_USER_AGENT = 'Orbit/0.1 (open-source navigation; https://github.com/namanwtf/orbit)';

/** Remove identifying headers from an outgoing proxy request and set the neutral User-Agent. */
export function stripIdentifyingHeaders(req: OutgoingHeaders, userAgent: string = RELAY_USER_AGENT): void {
  for (const name of req.getHeaderNames()) {
    if (isIdentifyingHeader(name)) req.removeHeader(name);
  }
  req.setHeader('user-agent', userAgent);
}
