import { describe, expect, it } from 'vitest';
import { RELAY_USER_AGENT, isIdentifyingHeader, stripIdentifyingHeaders, type OutgoingHeaders } from './devProxy';

function fakeRequest(headers: Record<string, string>): OutgoingHeaders & { headers: Record<string, string> } {
  const h: Record<string, string> = {};
  for (const [k, v] of Object.entries(headers)) h[k.toLowerCase()] = v;
  return {
    headers: h,
    getHeaderNames: () => Object.keys(h),
    removeHeader: (name) => {
      delete h[name.toLowerCase()];
    },
    setHeader: (name, value) => {
      h[name.toLowerCase()] = value;
    },
  };
}

describe('dev proxy header hygiene', () => {
  it('strips cookies, page and network identifiers, keeps what the upstream needs', () => {
    const req = fakeRequest({
      Host: 'api.transitous.org',
      Accept: 'application/json',
      'Accept-Encoding': 'gzip',
      'Content-Type': 'application/json',
      'Content-Length': '12',
      Range: 'bytes=0-99',
      Cookie: '__Host-tunnel_auth=SECRET123; other=1',
      Referer: 'http://localhost:5173/?debug=1',
      Origin: 'http://localhost:5173',
      'Accept-Language': 'hi-IN',
      'X-Forwarded-For': '1.2.3.4',
      'X-Forwarded-Host': 'dev.example',
      'X-Forwarded-Proto': 'https',
      Forwarded: 'for=1.2.3.4',
      'X-Real-IP': '1.2.3.4',
      'Sec-CH-UA': '"Chromium";v="140"',
      'Sec-CH-UA-Platform': '"Linux"',
      Authorization: 'Bearer x',
      'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64)',
    });
    stripIdentifyingHeaders(req);
    expect(req.headers).toEqual({
      host: 'api.transitous.org',
      accept: 'application/json',
      'accept-encoding': 'gzip',
      'content-type': 'application/json',
      'content-length': '12',
      range: 'bytes=0-99',
      'user-agent': RELAY_USER_AGENT,
    });
  });

  it('matches header names case-insensitively', () => {
    expect(isIdentifyingHeader('COOKIE')).toBe(true);
    expect(isIdentifyingHeader('x-forwarded-port')).toBe(true);
    expect(isIdentifyingHeader('If-None-Match')).toBe(false);
  });
});
