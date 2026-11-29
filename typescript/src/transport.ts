import { type VintemApiError, VintemConnectionError, apiErrorFromResponse } from './errors.js';

export const SDK_VERSION = '0.1.0';
const USER_AGENT = `vintem-sdk-ts/${SDK_VERSION}`;
const DEFAULT_BASE_URL = 'http://localhost:8411';

export interface ClientOptions {
  /** A merchant API key, `vk_test_...`. */
  apiKey: string;
  /** Defaults to `http://localhost:8411`, the vintem compose sandbox. */
  baseUrl?: string;
  /** Retries after the first attempt, for retry-safe requests only. Defaults to 2. */
  maxRetries?: number;
  /** Per attempt, not for the whole call. Defaults to 30000. */
  timeoutMs?: number;
  fetch?: typeof fetch;
  /** Waits between attempts; replace it in tests. */
  sleep?: (ms: number) => Promise<void>;
}

export interface RequestOptions {
  /**
   * Sent as `Idempotency-Key`. Pass a key derived from your own record (for example the order id)
   * to make the call safe to repeat across process restarts. When omitted, the SDK generates one
   * per call and reuses it on its own retries.
   */
  idempotencyKey?: string;
  /** Aborts the call. A caller abort is rethrown as is and never retried. */
  signal?: AbortSignal;
}

export interface IdempotentResult<T> {
  data: T;
  /** True when the server answered with the stored response of an earlier request with the same key. */
  replayed: boolean;
  idempotencyKey: string;
}

export type HttpMethod = 'GET' | 'POST' | 'DELETE';

export interface CallInit {
  query?: Record<string, string | number | undefined>;
  body?: unknown;
  /** Sends an `Idempotency-Key`, which also makes a POST retry-safe. */
  idempotent?: boolean;
  /** Sends the API key. Defaults to true; only the sandbox endpoints go without. */
  auth?: boolean;
  options?: RequestOptions;
}

export interface TransportResponse<T> {
  data: T;
  replayed: boolean;
  idempotencyKey?: string;
  status: number;
}

const MAX_RETRY_AFTER_MS = 10_000;
const MAX_BACKOFF_MS = 5_000;
const BASE_BACKOFF_MS = 500;

export class Transport {
  readonly #apiKey: string;
  readonly #baseUrl: string;
  readonly #maxRetries: number;
  readonly #timeoutMs: number;
  readonly #fetch: typeof fetch;
  readonly #sleep: (ms: number) => Promise<void>;

  constructor(opts: ClientOptions) {
    if (typeof opts.apiKey !== 'string' || opts.apiKey.trim() === '') {
      throw new TypeError('apiKey is required, for example vk_test_...');
    }
    this.#apiKey = opts.apiKey;
    this.#baseUrl = (opts.baseUrl ?? DEFAULT_BASE_URL).replace(/\/+$/, '');
    this.#maxRetries = opts.maxRetries ?? 2;
    this.#timeoutMs = opts.timeoutMs ?? 30_000;
    this.#fetch = opts.fetch ?? globalThis.fetch;
    this.#sleep = opts.sleep ?? ((ms) => new Promise((resolve) => setTimeout(resolve, ms)));
  }

  /**
   * Sends one logical call, retrying it when that cannot cause a duplicate: GETs, and POSTs that
   * carry an `Idempotency-Key` (the server dedupes those). Other POSTs and DELETEs are sent once.
   *
   * Retried on: no response (connection error or timeout), 503, and 409 `idempotency-in-progress`.
   * The idempotency key is chosen once, before the first attempt, so every retry repeats it and a
   * request the server already committed comes back as a replay instead of a second payment.
   */
  async request<T>(method: HttpMethod, path: string, init: CallInit = {}): Promise<TransportResponse<T>> {
    const { options = {} } = init;
    const idempotencyKey = init.idempotent ? (options.idempotencyKey ?? crypto.randomUUID()) : undefined;
    if (idempotencyKey !== undefined) checkIdempotencyKey(idempotencyKey);
    const retrySafe = method === 'GET' || idempotencyKey !== undefined;
    const url = this.#url(path, init.query);
    const headers = this.#headers(init, idempotencyKey);
    const body = init.body === undefined ? undefined : JSON.stringify(init.body);

    for (let attempt = 1; ; attempt++) {
      options.signal?.throwIfAborted();
      const canRetry = retrySafe && attempt <= this.#maxRetries;

      let response: Response;
      let text: string;
      try {
        const signal = options.signal
          ? AbortSignal.any([AbortSignal.timeout(this.#timeoutMs), options.signal])
          : AbortSignal.timeout(this.#timeoutMs);
        response = await this.#fetch(url, { method, headers, body, signal });
        text = await response.text();
      } catch (cause) {
        if (options.signal?.aborted) throw options.signal.reason;
        if (!canRetry) throw new VintemConnectionError(cause, idempotencyKey);
        await this.#sleep(backoffMs(attempt, null));
        continue;
      }

      if (response.ok) {
        return {
          data: (text === '' ? undefined : JSON.parse(text)) as T,
          replayed: response.headers.get('idempotent-replayed') === 'true',
          idempotencyKey,
          status: response.status,
        };
      }

      const retryAfter = parseRetryAfter(response.headers.get('retry-after'));
      const error = apiErrorFromResponse(response.status, text, retryAfter, idempotencyKey);
      if (!canRetry || !isRetryable(error)) throw error;
      await this.#sleep(backoffMs(attempt, error.retryAfterSeconds));
    }
  }

  #url(path: string, query: CallInit['query']): string {
    const params = new URLSearchParams();
    for (const [name, value] of Object.entries(query ?? {})) {
      if (value !== undefined) params.set(name, String(value));
    }
    const search = params.toString();
    return `${this.#baseUrl}${path}${search ? `?${search}` : ''}`;
  }

  #headers(init: CallInit, idempotencyKey: string | undefined): Record<string, string> {
    const headers: Record<string, string> = { accept: 'application/json', 'user-agent': USER_AGENT };
    if (init.auth !== false) headers.authorization = `Bearer ${this.#apiKey}`;
    if (init.body !== undefined) headers['content-type'] = 'application/json';
    if (idempotencyKey !== undefined) headers['idempotency-key'] = idempotencyKey;
    return headers;
  }
}

const MAX_IDEMPOTENCY_KEY_LENGTH = 255;

/** The server accepts 1 to 255 characters; control characters would break the header. */
function checkIdempotencyKey(key: string): void {
  if (key.trim() === '' || key.length > MAX_IDEMPOTENCY_KEY_LENGTH || /[\x00-\x1f\x7f]/.test(key)) {
    throw new TypeError(`idempotencyKey must be 1 to ${MAX_IDEMPOTENCY_KEY_LENGTH} printable characters`);
  }
}

function isRetryable(error: VintemApiError): boolean {
  return error.status === 503 || (error.status === 409 && error.code === 'idempotency-in-progress');
}

/** `Retry-After` in seconds; the HTTP-date form is not used by vintem and is ignored. */
function parseRetryAfter(value: string | null): number | null {
  if (value === null || !/^\d+$/.test(value.trim())) return null;
  return Number(value.trim());
}

/** The server's `Retry-After` (capped at 10 s) when given, else exponential backoff with ±20% jitter. */
function backoffMs(attempt: number, retryAfterSeconds: number | null): number {
  if (retryAfterSeconds !== null) return Math.min(retryAfterSeconds * 1000, MAX_RETRY_AFTER_MS);
  const base = Math.min(MAX_BACKOFF_MS, BASE_BACKOFF_MS * 2 ** (attempt - 1));
  return Math.round(base * (0.8 + Math.random() * 0.4));
}
