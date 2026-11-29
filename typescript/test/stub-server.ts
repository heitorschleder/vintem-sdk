import { createServer, type IncomingHttpHeaders } from 'node:http';
import type { AddressInfo } from 'node:net';

export interface StubReply {
  status: number;
  headers?: Record<string, string>;
  /** A string is sent as is; anything else is sent as JSON. */
  body?: unknown;
}

export interface RecordedRequest {
  method: string;
  /** Path with the query string, e.g. `/payments?limit=2`. */
  url: string;
  headers: IncomingHttpHeaders;
  body: string;
}

export interface RecordedInput {
  method: string;
  url: string;
  headers: IncomingHttpHeaders;
}

/**
 * `'drop'` destroys the socket after the request body was read, like a network failure after the
 * server committed the work. A promise that never settles leaves the request hanging.
 */
export type StubHandler = (
  req: RecordedInput,
  body: string,
  attempt: number,
) => StubReply | 'drop' | Promise<StubReply | 'drop'>;

export interface Stub {
  url: string;
  requests: RecordedRequest[];
  close(): Promise<void>;
}

export async function startStub(handler: StubHandler): Promise<Stub> {
  const requests: RecordedRequest[] = [];
  const server = createServer((req, res) => {
    const chunks: Buffer[] = [];
    req.on('data', (chunk: Buffer) => chunks.push(chunk));
    req.on('end', () => {
      const body = Buffer.concat(chunks).toString('utf8');
      const input = { method: req.method ?? '', url: req.url ?? '', headers: req.headers };
      requests.push({ ...input, body });
      void Promise.resolve(handler(input, body, requests.length)).then((reply) => {
        if (reply === 'drop') {
          req.socket.destroy();
          return;
        }
        const headers = { ...reply.headers };
        let payload = '';
        if (typeof reply.body === 'string') {
          payload = reply.body;
        } else if (reply.body !== undefined) {
          payload = JSON.stringify(reply.body);
          headers['content-type'] ??= 'application/json';
        }
        res.writeHead(reply.status, headers).end(payload);
      });
    });
  });
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address() as AddressInfo;
  return {
    url: `http://127.0.0.1:${port}`,
    requests,
    close: () =>
      new Promise((resolve, reject) => {
        server.closeAllConnections();
        server.close((err) => (err ? reject(err) : resolve()));
      }),
  };
}

/** A problem+json reply with the given code as the last path segment of `type`. */
export function problem(status: number, code: string, headers: Record<string, string> = {}): StubReply {
  return {
    status,
    headers: { 'content-type': 'application/problem+json', ...headers },
    body: { type: `https://vintem.dev/problems/${code}`, title: code, status, detail: `stub ${code}` },
  };
}
