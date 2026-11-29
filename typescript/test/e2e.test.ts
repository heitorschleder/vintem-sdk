import { randomUUID } from 'node:crypto';
import { describe, expect, it } from 'vitest';
import { VintemApiError, VintemClient } from '../src/index.js';

// Runs against a real vintem started with its compose file (see scripts/e2e.sh). Skipped otherwise.
const baseUrl = process.env.VINTEM_E2E_BASE_URL;
const apiKey = process.env.VINTEM_E2E_API_KEY ?? 'vk_test_SamplePadariaCentralSandbox00001';

const card = (number: string) => ({ number, expMonth: 12, expYear: 2030, cvc: '123', holderName: 'Ana Lima' });

async function apiError(promise: Promise<unknown>): Promise<VintemApiError> {
  const error = await promise.then(
    () => undefined,
    (e: unknown) => e,
  );
  expect(error).toBeInstanceOf(VintemApiError);
  return error as VintemApiError;
}

describe.skipIf(!baseUrl)('end to end against a running vintem', () => {
  const client = new VintemClient({ apiKey, baseUrl });
  const created: string[] = [];

  it('creates a Pix charge and pays it in the sandbox', async () => {
    const { data: charge } = await client.payments.createPix({ amountMinor: 4590, currency: 'BRL', description: 'E2E Pix' });
    expect(charge.status).toBe('PENDING');
    expect(charge.pix?.txid).toHaveLength(25);
    const paid = await client.sandbox.payPix(charge.pix!.txid);
    expect(paid.status).toBe('PAID');
    created.push(charge.id);
  });

  it('authorizes, replays, captures and refunds a card payment', async () => {
    const key = `e2e-${randomUUID()}`;
    const input = { amountMinor: 12000, currency: 'BRL', description: 'E2E card', card: card('4111111111111111') };
    const first = await client.payments.createCard(input, { idempotencyKey: key });
    expect(first.data.status).toBe('AUTHORIZED');
    expect(first.replayed).toBe(false);

    const again = await client.payments.createCard(input, { idempotencyKey: key });
    expect(again.replayed).toBe(true);
    expect(again.data.id).toBe(first.data.id);

    const conflict = await apiError(client.payments.createCard({ ...input, amountMinor: 12001 }, { idempotencyKey: key }));
    expect(conflict.status).toBe(409);
    expect(conflict.code).toBe('idempotency-conflict');

    const captured = await client.payments.capture(first.data.id);
    expect(captured.data.status).toBe('CAPTURED');
    const refunded = await client.payments.refund(first.data.id, { amountMinor: 2000 });
    expect(refunded.data.status).toBe('PARTIALLY_REFUNDED');
    expect(refunded.data.refundedMinor).toBe(2000);

    const tooMuch = await apiError(client.payments.refund(first.data.id, { amountMinor: 999999 }));
    expect(tooMuch.code).toBe('amount-exceeds-available');
    created.push(first.data.id);
  });

  it('reports a processor decline as a declined payment', async () => {
    const { data } = await client.payments.createCard({
      amountMinor: 1500,
      currency: 'BRL',
      description: 'E2E decline',
      card: card('4000000000000051'),
    });
    expect(data.status).toBe('DECLINED');
    expect(data.declineReason).toBe('insufficient_funds');
    created.push(data.id);
  });

  it('pages through every payment', async () => {
    const seen = new Set<string>();
    for await (const payment of client.payments.listAll({ pageSize: 2 })) {
      seen.add(payment.id);
      if (created.every((id) => seen.has(id))) break;
    }
    expect(created.every((id) => seen.has(id))).toBe(true);
  });

  it('manages a webhook endpoint and maps not-found errors', async () => {
    const endpoint = await client.webhookEndpoints.create('http://host.docker.internal:9/none');
    expect(endpoint.secret.startsWith('whsec_')).toBe(true);
    expect((await client.webhookEndpoints.list()).map((e) => e.id)).toContain(endpoint.id);
    await client.webhookEndpoints.delete(endpoint.id);

    const missing = await apiError(client.payments.get(randomUUID()));
    expect(missing.status).toBe(404);
    expect(missing.code).toBe('payment-not-found');
  });
});
