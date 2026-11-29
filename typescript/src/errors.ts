/**
 * The API answered with a non-2xx status. `code` is the last path segment of the problem `type`
 * (`https://vintem.dev/problems/invalid-state` → `invalid-state`), or `unknown` when the body is
 * not a problem document, for example an HTML page from a proxy.
 */
export class VintemApiError extends Error {
  override readonly name = 'VintemApiError';

  constructor(
    readonly status: number,
    readonly code: string,
    readonly detail: string,
    readonly retryAfterSeconds: number | null,
  ) {
    super(`${status} ${code}${detail ? `: ${detail}` : ''}`);
  }
}

/** No HTTP response arrived (connection refused or dropped, or the attempt timed out), after all retries. */
export class VintemConnectionError extends Error {
  override readonly name = 'VintemConnectionError';
  override readonly cause: unknown;

  constructor(cause: unknown) {
    super(`Could not reach the vintem API: ${cause instanceof Error ? cause.message : String(cause)}`);
    this.cause = cause;
  }
}

const MAX_DETAIL_LENGTH = 200;

/** Builds the error for a non-2xx response from its raw body. Never throws on malformed bodies. */
export function apiErrorFromResponse(status: number, body: string, retryAfterSeconds: number | null): VintemApiError {
  const problem = parseObject(body);
  if (problem === undefined) {
    return new VintemApiError(status, 'unknown', body.slice(0, MAX_DETAIL_LENGTH), retryAfterSeconds);
  }
  const type = typeof problem.type === 'string' ? problem.type : '';
  const code = type.split('/').filter(Boolean).pop() ?? 'unknown';
  const detail =
    typeof problem.detail === 'string' ? problem.detail : typeof problem.title === 'string' ? problem.title : '';
  return new VintemApiError(status, code, detail, retryAfterSeconds);
}

function parseObject(text: string): Record<string, unknown> | undefined {
  try {
    const value: unknown = JSON.parse(text);
    return typeof value === 'object' && value !== null && !Array.isArray(value)
      ? (value as Record<string, unknown>)
      : undefined;
  } catch {
    return undefined;
  }
}

export type WebhookVerificationFailure =
  | 'missing-header'
  | 'invalid-timestamp'
  | 'timestamp-out-of-tolerance'
  | 'invalid-signature'
  | 'invalid-secret';

/** A webhook request did not pass signature verification; answer it with a 4xx and drop it. */
export class WebhookVerificationError extends Error {
  override readonly name = 'WebhookVerificationError';

  constructor(
    readonly reason: WebhookVerificationFailure,
    message: string,
  ) {
    super(message);
  }
}
