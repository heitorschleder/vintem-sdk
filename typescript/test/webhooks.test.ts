import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { WebhookVerificationError, signWebhook, verifyWebhook } from '../src/index.js';

interface Vector {
  name: string;
  secret: string;
  id: string;
  timestamp: string;
  body: string;
  signature: string;
  /** Unix seconds. */
  now: number;
  valid: boolean;
  reason?: string;
}

const { vectors } = JSON.parse(
  readFileSync(new URL('../../fixtures/webhook-vectors.json', import.meta.url), 'utf8'),
) as { vectors: Vector[] };

const valid = vectors.find((v) => v.name === 'valid')!;

function headersOf(v: Vector): Record<string, string> {
  return { 'webhook-id': v.id, 'webhook-timestamp': v.timestamp, 'webhook-signature': v.signature };
}

function verify(v: Vector, overrides: Partial<Parameters<typeof verifyWebhook>[0]> = {}) {
  return verifyWebhook({
    secret: v.secret,
    headers: headersOf(v),
    body: v.body,
    now: new Date(v.now * 1000),
    ...overrides,
  });
}

async function reasonOf(promise: Promise<unknown>): Promise<string> {
  const error = await promise.then(
    () => undefined,
    (e: unknown) => e,
  );
  expect(error).toBeInstanceOf(WebhookVerificationError);
  return (error as WebhookVerificationError).reason;
}

describe('verifyWebhook with the shared vectors', () => {
  it.each(vectors.filter((v) => v.valid).map((v) => [v.name, v] as const))('%s verifies', async (_name, v) => {
    const event = await verify(v);

    expect(event.id).toBe(v.id);
    expect(event.type).toBe('payment.captured');
    expect(event.payment.amountMinor).toBe(12000);
  });

  it.each(vectors.filter((v) => !v.valid).map((v) => [v.name, v] as const))('%s is rejected', async (_name, v) => {
    expect(await reasonOf(verify(v))).toBe(v.reason);
  });
});

describe('verifyWebhook', () => {
  it('missing webhook-signature header → missing-header', async () => {
    const { 'webhook-signature': _, ...headers } = headersOf(valid);

    expect(await reasonOf(verify(valid, { headers }))).toBe('missing-header');
  });

  it('secret without whsec_ prefix → invalid-secret', async () => {
    const secret = valid.secret.replace(/^whsec_/, '');

    expect(await reasonOf(verify(valid, { secret }))).toBe('invalid-secret');
  });

  it('secret that is not base64 → invalid-secret', async () => {
    expect(await reasonOf(verify(valid, { secret: 'whsec_not base64!' }))).toBe('invalid-secret');
  });

  it('Uint8Array body verifies like the string', async () => {
    const event = await verify(valid, { body: new TextEncoder().encode(valid.body) });

    expect(event.id).toBe(valid.id);
  });

  it('JSON.stringify(JSON.parse(body)) with spaces removed fails', async () => {
    const reserialized = JSON.stringify(JSON.parse(valid.body), null, 1).replace(/\n */g, '');
    expect(reserialized).not.toBe(valid.body);

    expect(await reasonOf(verify(valid, { body: reserialized }))).toBe('invalid-signature');
  });

  it('header names are case-insensitive, in a record or a Headers object', async () => {
    const record = { 'Webhook-Id': valid.id, 'Webhook-Timestamp': valid.timestamp, 'WEBHOOK-SIGNATURE': valid.signature };

    await expect(verify(valid, { headers: record })).resolves.toMatchObject({ id: valid.id });
    await expect(verify(valid, { headers: new Headers(record) })).resolves.toMatchObject({ id: valid.id });
  });

  it('honors a custom tolerance', async () => {
    const now = new Date((Number(valid.timestamp) + 61) * 1000);

    expect(await reasonOf(verify(valid, { now, toleranceSeconds: 60 }))).toBe('timestamp-out-of-tolerance');
  });
});

describe('signWebhook', () => {
  it('signWebhook output verifies', async () => {
    const timestamp = Number(valid.timestamp);
    const signature = await signWebhook({ secret: valid.secret, id: valid.id, timestamp, body: valid.body });

    expect(signature).toBe(valid.signature);
    const headers = { ...headersOf(valid), 'webhook-signature': signature };
    await expect(verify(valid, { headers })).resolves.toMatchObject({ id: valid.id });
  });
});
