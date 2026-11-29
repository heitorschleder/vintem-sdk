import { WebhookVerificationError } from './errors.js';
import type { PaymentEvent } from './types.js';

/** A Fetch `Headers` object or a Node-style record such as `IncomingMessage.headers`. */
export type WebhookHeaders = Headers | Record<string, string | string[] | undefined>;

const SECRET_PREFIX = 'whsec_';
const DEFAULT_TOLERANCE_SECONDS = 300;

/**
 * Verifies a vintem webhook (Standard Webhooks scheme) and returns the parsed event.
 *
 * Pass the body exactly as received, before any JSON parsing: the signature covers the raw bytes,
 * so a body that was parsed and serialized again (other key order or spacing) fails verification.
 * The timestamp must be within `toleranceSeconds` (default 300) of `now`, in either direction.
 *
 * @throws {WebhookVerificationError} with the reason the request was rejected.
 */
export async function verifyWebhook(i: {
  secret: string;
  headers: WebhookHeaders;
  body: string | Uint8Array;
  toleranceSeconds?: number;
  now?: Date;
}): Promise<PaymentEvent> {
  const key = await importKey(i.secret, ['verify']);
  const id = header(i.headers, 'webhook-id');
  const timestamp = header(i.headers, 'webhook-timestamp');
  const signatures = header(i.headers, 'webhook-signature');

  if (!/^\d+$/.test(timestamp)) {
    throw new WebhookVerificationError('invalid-timestamp', `webhook-timestamp is not Unix seconds: ${timestamp}`);
  }
  const nowSeconds = Math.floor((i.now ?? new Date()).getTime() / 1000);
  if (Math.abs(nowSeconds - Number(timestamp)) > (i.toleranceSeconds ?? DEFAULT_TOLERANCE_SECONDS)) {
    throw new WebhookVerificationError('timestamp-out-of-tolerance', 'webhook-timestamp is too far from now');
  }

  const body = typeof i.body === 'string' ? encode(i.body) : i.body;
  const signed = concat(encode(`${id}.${timestamp}.`), body);
  for (const candidate of v1Signatures(signatures)) {
    // crypto.subtle.verify compares in constant time.
    if (await crypto.subtle.verify('HMAC', key, candidate, signed)) {
      return JSON.parse(new TextDecoder().decode(body)) as PaymentEvent;
    }
  }
  throw new WebhookVerificationError('invalid-signature', 'no v1 signature matches the body');
}

/** Signs like vintem does and returns the `webhook-signature` value (`v1,<base64>`). Meant for receiver tests. */
export async function signWebhook(i: { secret: string; id: string; timestamp: number; body: string }): Promise<string> {
  const key = await importKey(i.secret, ['sign']);
  const mac = await crypto.subtle.sign('HMAC', key, encode(`${i.id}.${i.timestamp}.${i.body}`));
  return `v1,${toBase64(new Uint8Array(mac))}`;
}

async function importKey(secret: string, usages: ('sign' | 'verify')[]) {
  const raw = secret.startsWith(SECRET_PREFIX) ? fromBase64(secret.slice(SECRET_PREFIX.length)) : undefined;
  if (raw === undefined || raw.length === 0) {
    throw new WebhookVerificationError('invalid-secret', 'the secret must be whsec_ followed by a base64 key');
  }
  return crypto.subtle.importKey('raw', raw, { name: 'HMAC', hash: 'SHA-256' }, false, usages);
}

/** Reads a header case-insensitively; repeated values are joined with spaces, like a signature list. */
function header(headers: WebhookHeaders, name: string): string {
  let value: string | string[] | null | undefined;
  if (headers instanceof Headers) {
    value = headers.get(name);
  } else {
    const key = Object.keys(headers).find((k) => k.toLowerCase() === name);
    value = key === undefined ? undefined : headers[key];
  }
  const text = Array.isArray(value) ? value.join(' ') : value;
  if (!text) throw new WebhookVerificationError('missing-header', `missing ${name} header`);
  return text;
}

/** Decoded `v1` entries of a space-separated `webhook-signature`; other versions and bad base64 are skipped. */
function v1Signatures(header: string): Uint8Array[] {
  return header
    .split(' ')
    .filter((entry) => entry.startsWith('v1,'))
    .map((entry) => fromBase64(entry.slice(3)))
    .filter((bytes): bytes is Uint8Array => bytes !== undefined);
}

function encode(text: string): Uint8Array {
  return new TextEncoder().encode(text);
}

function concat(a: Uint8Array, b: Uint8Array): Uint8Array {
  const out = new Uint8Array(a.length + b.length);
  out.set(a);
  out.set(b, a.length);
  return out;
}

function fromBase64(text: string): Uint8Array | undefined {
  try {
    return Uint8Array.from(atob(text), (c) => c.charCodeAt(0));
  } catch {
    return undefined;
  }
}

function toBase64(bytes: Uint8Array): string {
  return btoa(String.fromCharCode(...bytes));
}
