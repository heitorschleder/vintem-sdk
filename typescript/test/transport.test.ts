import { afterEach, describe, expect, it } from 'vitest';
import { VintemApiError, VintemConnectionError } from '../src/errors.js';
import { Transport, type ClientOptions } from '../src/transport.js';
import { problem, startStub, type Stub, type StubHandler } from './stub-server.js';

const UUID_V4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const payment = { id: 'p1', status: 'AUTHORIZED' };

let stub: Stub | undefined;
afterEach(async () => {
  await stub?.close();
  stub = undefined;
});

async function setup(handler: StubHandler, options: Partial<ClientOptions> = {}) {
  stub = await startStub(handler);
  const delays: number[] = [];
  const transport = new Transport({
    apiKey: 'vk_test_x',
    baseUrl: `${stub.url}/`,
    sleep: async (ms) => {
      delays.push(ms);
    },
    ...options,
  });
  return { transport, delays, requests: stub.requests };
}

const createCard = (transport: Transport, idempotencyKey?: string) =>
  transport.request('POST', '/payments/card', {
    body: { amountMinor: 12000 },
    idempotent: true,
    options: idempotencyKey === undefined ? {} : { idempotencyKey },
  });

describe('Transport', () => {
  it('sends bearer auth and user agent', async () => {
    const { transport, requests } = await setup(() => ({ status: 200, body: payment }));

    const result = await transport.request('GET', '/payments/p1');

    expect(result).toMatchObject({ data: payment, status: 200, replayed: false });
    expect(requests[0]?.url).toBe('/payments/p1');
    expect(requests[0]?.headers.authorization).toBe('Bearer vk_test_x');
    expect(requests[0]?.headers['user-agent']).toMatch(/^vintem-sdk-ts\//);
    expect(requests[0]?.headers['idempotency-key']).toBeUndefined();
  });

  it('generates one idempotency key and reuses it on retry after a dropped connection', async () => {
    const { transport, requests } = await setup((_req, _body, attempt) =>
      attempt === 1
        ? 'drop'
        : { status: 201, headers: { 'Idempotent-Replayed': 'true' }, body: payment },
    );

    const result = await createCard(transport);

    expect(result.replayed).toBe(true);
    expect(result.data).toEqual(payment);
    expect(requests).toHaveLength(2);
    const [first, second] = requests.map((r) => r.headers['idempotency-key']);
    expect(first).toMatch(UUID_V4);
    expect(second).toBe(first);
    expect(result.idempotencyKey).toBe(first);
    expect(requests[0]?.headers['content-type']).toBe('application/json');
    expect(JSON.parse(requests[1]?.body ?? '')).toEqual({ amountMinor: 12000 });
  });

  it("uses the caller's idempotency key", async () => {
    const { transport, requests } = await setup(() => ({ status: 201, body: payment }));

    const result = await createCard(transport, 'order-1001-pay');

    expect(requests[0]?.headers['idempotency-key']).toBe('order-1001-pay');
    expect(result.idempotencyKey).toBe('order-1001-pay');
    expect(result.replayed).toBe(false);
  });

  it('retries 503 honoring Retry-After then throws ledger-unavailable', async () => {
    const { transport, requests, delays } = await setup(() =>
      problem(503, 'ledger-unavailable', { 'Retry-After': '2' }),
    );

    const error = await createCard(transport).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(VintemApiError);
    expect(error).toMatchObject({ status: 503, code: 'ledger-unavailable', retryAfterSeconds: 2 });
    expect(delays).toEqual([2000, 2000]);
    expect(requests).toHaveLength(3);
    expect(new Set(requests.map((r) => r.headers['idempotency-key'])).size).toBe(1);
  });

  it('retries 409 idempotency-in-progress', async () => {
    const { transport, requests } = await setup((_req, _body, attempt) =>
      attempt === 1 ? problem(409, 'idempotency-in-progress') : { status: 201, body: payment },
    );

    const result = await createCard(transport);

    expect(result.data).toEqual(payment);
    expect(requests).toHaveLength(2);
  });

  it('does not retry 409 idempotency-conflict', async () => {
    const { transport, requests } = await setup(() => problem(409, 'idempotency-conflict'));

    const error = await createCard(transport).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(VintemApiError);
    expect(error).toMatchObject({ status: 409, code: 'idempotency-conflict', detail: 'stub idempotency-conflict' });
    expect(requests).toHaveLength(1);
  });

  it('does not retry non-idempotent POST or DELETE on 503', async () => {
    const { transport, requests } = await setup(() => problem(503, 'ledger-unavailable'));

    await expect(
      transport.request('POST', '/webhook-endpoints', { body: { url: 'https://example.test/hook' } }),
    ).rejects.toBeInstanceOf(VintemApiError);
    expect(requests).toHaveLength(1);

    await expect(transport.request('DELETE', '/webhook-endpoints/e1')).rejects.toBeInstanceOf(VintemApiError);
    expect(requests).toHaveLength(2);
    expect(requests.map((r) => r.headers['idempotency-key'])).toEqual([undefined, undefined]);
  });

  it('maps non-JSON 502 to code unknown', async () => {
    const { transport } = await setup(() => ({
      status: 502,
      headers: { 'content-type': 'text/html' },
      body: '<html>Bad gateway</html>',
    }));

    const error = await transport.request('GET', '/payments').catch((e: unknown) => e);

    expect(error).toBeInstanceOf(VintemApiError);
    expect(error).toMatchObject({
      status: 502,
      code: 'unknown',
      detail: '<html>Bad gateway</html>',
      retryAfterSeconds: null,
    });
  });

  it('throws VintemConnectionError after retries are exhausted', async () => {
    const { transport, requests } = await setup(() => 'drop');

    const error = await createCard(transport).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(VintemConnectionError);
    expect((error as VintemConnectionError).cause).toBeInstanceOf(Error);
    expect(requests).toHaveLength(3);
  });

  it('timeout aborts an attempt', async () => {
    const { transport, requests } = await setup(() => new Promise(() => {}), {
      timeoutMs: 50,
      maxRetries: 0,
    });

    await expect(transport.request('GET', '/payments')).rejects.toBeInstanceOf(VintemConnectionError);
    expect(requests).toHaveLength(1);
  });

  it('backoff without Retry-After grows', async () => {
    const { transport, delays, requests } = await setup(() => problem(503, 'ledger-unavailable'));

    await expect(transport.request('GET', '/payments')).rejects.toBeInstanceOf(VintemApiError);

    expect(requests).toHaveLength(3);
    expect(delays).toHaveLength(2);
    expect(delays[0]).toBeGreaterThanOrEqual(400);
    expect(delays[0]).toBeLessThanOrEqual(600);
    expect(delays[1]).toBeGreaterThanOrEqual(800);
    expect(delays[1]).toBeLessThanOrEqual(1200);
  });

  it('rethrows a caller abort without retrying', async () => {
    const { transport, requests } = await setup(() => new Promise(() => {}));
    const controller = new AbortController();
    const reason = new Error('caller gave up');

    const pending = transport.request('GET', '/payments', { options: { signal: controller.signal } });
    setTimeout(() => controller.abort(reason), 20);

    await expect(pending).rejects.toBe(reason);
    expect(requests).toHaveLength(1);
  });

  it('encodes the query and skips undefined values', async () => {
    const { transport, requests } = await setup(() => ({ status: 200, body: { data: [], hasMore: false } }));

    await transport.request('GET', '/payments', { query: { limit: 2, startingAfter: undefined } });

    expect(requests[0]?.url).toBe('/payments?limit=2');
  });

  it('returns undefined data for 204', async () => {
    const { transport } = await setup(() => ({ status: 204 }));

    const result = await transport.request('DELETE', '/api-keys/k1');

    expect(result).toMatchObject({ status: 204, data: undefined });
  });

  it('carries the generated idempotency key on the error when 503 retries run out', async () => {
    const { transport, requests } = await setup(() => problem(503, 'ledger-unavailable'));

    const error = await createCard(transport).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(VintemApiError);
    expect((error as VintemApiError).idempotencyKey).toMatch(UUID_V4);
    expect((error as VintemApiError).idempotencyKey).toBe(requests[0]?.headers['idempotency-key']);
  });

  it('carries the generated idempotency key on the connection error when every attempt drops', async () => {
    const { transport, requests } = await setup(() => 'drop');

    const error = await createCard(transport).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(VintemConnectionError);
    expect((error as VintemConnectionError).idempotencyKey).toBe(requests[0]?.headers['idempotency-key']);
  });

  it('maps an about:blank problem to code unknown', async () => {
    const { transport } = await setup(() => ({
      status: 405,
      body: { type: 'about:blank', title: 'Method Not Allowed', status: 405 },
    }));

    const error = (await transport.request('GET', '/payments').catch((e: unknown) => e)) as VintemApiError;

    expect(error.code).toBe('unknown');
    expect(error.detail).toBe('Method Not Allowed');
  });

  it('keeps the body as detail for JSON errors that are not problems', async () => {
    const body = { timestamp: '2026-11-29T00:00:00Z', status: 500, error: 'Internal Server Error', path: '/payments' };
    const { transport } = await setup(() => ({ status: 500, body }));

    const error = (await transport.request('GET', '/payments').catch((e: unknown) => e)) as VintemApiError;

    expect(error.code).toBe('unknown');
    expect(error.detail).toBe(JSON.stringify(body));
  });

  it('rejects a missing API key when the client is built', () => {
    expect(() => new Transport({ apiKey: '' })).toThrow(TypeError);
    expect(() => new Transport({} as ClientOptions)).toThrow(TypeError);
  });

  it('rejects an invalid idempotency key before sending anything', async () => {
    const { transport, requests } = await setup(() => ({ status: 201, body: payment }));

    for (const key of ['', 'x'.repeat(256), 'order-1\r\nX-Injected: 1']) {
      await expect(createCard(transport, key)).rejects.toThrow(TypeError);
    }
    expect(requests).toHaveLength(0);
  });
});
