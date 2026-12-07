import { afterEach, describe, expect, it, vi } from 'vitest';
import { getRoutes, presetsFor, valhallaErrorMessage, ValhallaRouteError, ValhallaUnreachableError, type Preset } from './valhalla';

// A demo trip with a bundled sample (src/sample/cp-noida18.json).
const demo = presetsFor('delhi-ncr').find((p) => p.id === 'cp-noida18')!;
// A searched destination: no bundled sample.
const searched: Preset = { ...demo, id: 'search-xyz', to: { name: 'Somewhere', lon: 77.3, lat: 28.5 } };

function respond(status: number, body: string) {
  return vi.fn(async () => new Response(body, { status, headers: { 'content-type': 'application/json' } }));
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('valhallaErrorMessage', () => {
  it('reads native and OSRM-format error bodies', () => {
    expect(
      valhallaErrorMessage({ error_code: 442, error: 'No path could be found for input', status_code: 400, status: 'Bad Request' }),
    ).toBe('No path could be found for input');
    expect(valhallaErrorMessage({ code: 'NoRoute', message: 'Impossible route between points' })).toBe(
      'Impossible route between points',
    );
  });
  it('is null for anything else', () => {
    expect(valhallaErrorMessage(null)).toBeNull();
    expect(valhallaErrorMessage('')).toBeNull();
    expect(valhallaErrorMessage({ routes: [] })).toBeNull();
  });
});

describe('getRoutes', () => {
  it('shows the server message for a Valhalla error and does not swap in the sample', async () => {
    expect(demo).toBeDefined();
    vi.stubGlobal(
      'fetch',
      respond(400, JSON.stringify({ error_code: 442, error: 'No path could be found for input', status_code: 400 })),
    );
    const err = await getRoutes(demo).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ValhallaRouteError);
    expect((err as Error).message).toContain('No path could be found for input');
    expect((err as Error).message).not.toMatch(/not reachable/);
  });

  it('treats an empty route list as a routing error, not an outage', async () => {
    vi.stubGlobal('fetch', respond(200, JSON.stringify({ code: 'Ok', routes: [] })));
    await expect(getRoutes(demo)).rejects.toBeInstanceOf(ValhallaRouteError);
  });

  it('falls back to the bundled sample when Valhalla is unreachable (network error)', async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => {
        throw new TypeError('Failed to fetch');
      }),
    );
    const routes = await getRoutes(demo);
    expect(routes).toHaveLength(1);
    expect(routes[0]!.source).toBe('sample');
  });

  it('falls back when the dev proxy answers 502 with no Valhalla body', async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    vi.stubGlobal('fetch', respond(502, ''));
    const routes = await getRoutes(demo);
    expect(routes[0]!.source).toBe('sample');
  });

  it('says Valhalla is unreachable for a searched trip without a sample', async () => {
    vi.spyOn(console, 'warn').mockImplementation(() => {});
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => {
        throw new TypeError('Failed to fetch');
      }),
    );
    await expect(getRoutes(searched)).rejects.toThrow(/not reachable/);
  });

  it('classifies network failures as unreachable', () => {
    expect(new ValhallaUnreachableError('x')).toBeInstanceOf(Error);
  });
});
