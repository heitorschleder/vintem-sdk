import { afterEach, describe, expect, it } from 'vitest';
import { VintemClient } from '../src/index.js';
import { startStub, type RecordedRequest, type Stub, type StubHandler } from './stub-server.js';

const PAYMENT_ID = '7b1e4f0a-2c3d-4e5f-8a9b-0c1d2e3f4a5b';

function samplePayment(overrides: Record<string, unknown> = {}) {
  return {
    id: PAYMENT_ID,
    method: 'CARD',
    status: 'AUTHORIZED',
    merchantId: '00000000-0000-4000-8000-000000000101',
    amountMinor: 12000,
    currency: 'BRL',
    capturedMinor: 0,
    refundedMinor: 0,
    description: 'Order 1002',
    declineReason: null,
    risk: { score: 0, signals: [] },
    card: { last4: '1111' },
    pix: null,
    createdAt: '2026-11-29T10:00:00Z',
    updatedAt: '2026-11-29T10:00:00Z',
    ...overrides,
  };
}

const card = { number: '4111111111111111', expMonth: 12, expYear: 2030, cvc: '123', holderName: 'Ana Souza' };

let stub: Stub | undefined;
afterEach(async () => {
  await stub?.close();
  stub = undefined;
});

async function setup(handler: StubHandler) {
  stub = await startStub(handler);
  const client = new VintemClient({ apiKey: 'vk_test_x', baseUrl: stub.url, sleep: async () => {} });
  const requests = stub.requests;
  const only = (): RecordedRequest => {
    expect(requests).toHaveLength(1);
    return requests[0]!;
  };
  return { client, only };
}

const json = (body: unknown, status = 200) => () => ({ status, body });

describe('payments', () => {
  it('createCard posts the input with an idempotency key', async () => {
    const { client, only } = await setup(() => ({
      status: 201,
      headers: { 'Idempotent-Replayed': 'true' },
      body: samplePayment(),
    }));
    const input = { amountMinor: 12000, currency: 'BRL', description: 'Order 1002', card };

    const result = await client.payments.createCard(input, { idempotencyKey: 'order-1002-pay' });

    const req = only();
    expect([req.method, req.url]).toEqual(['POST', '/payments/card']);
    expect(JSON.parse(req.body)).toEqual(input);
    expect(req.headers['idempotency-key']).toBe('order-1002-pay');
    expect(result).toEqual({ data: samplePayment(), replayed: true, idempotencyKey: 'order-1002-pay' });
  });

  it('createPix posts the input and returns the generated key', async () => {
    const pix = samplePayment({ method: 'PIX', status: 'PENDING', card: null });
    const { client, only } = await setup(json(pix, 201));
    const input = { amountMinor: 4590, currency: 'BRL', description: 'Order 1001' };

    const result = await client.payments.createPix(input);

    const req = only();
    expect([req.method, req.url]).toEqual(['POST', '/payments/pix']);
    expect(JSON.parse(req.body)).toEqual(input);
    expect(result.idempotencyKey).toBe(req.headers['idempotency-key']);
    expect(result.replayed).toBe(false);
    expect(result.data).toEqual(pix);
  });

  it('get fetches one payment', async () => {
    const { client, only } = await setup(json(samplePayment()));

    const payment = await client.payments.get(PAYMENT_ID);

    expect([only().method, only().url]).toEqual(['GET', `/payments/${PAYMENT_ID}`]);
    expect(payment).toEqual(samplePayment());
  });

  it('get encodes the path parameter', async () => {
    const { client, only } = await setup(json(samplePayment()));

    await client.payments.get('a/b?c');

    expect(only().url).toBe('/payments/a%2Fb%3Fc');
  });

  it('list sends limit and startingAfter', async () => {
    const page = { data: [samplePayment()], hasMore: true };
    const { client, only } = await setup(json(page));

    const result = await client.payments.list({ limit: 1, startingAfter: PAYMENT_ID });

    expect([only().method, only().url]).toEqual(['GET', `/payments?limit=1&startingAfter=${PAYMENT_ID}`]);
    expect(result).toEqual(page);
  });

  it('listAll follows startingAfter until hasMore is false', async () => {
    const [a, b, c] = ['a', 'b', 'c'].map((id) => samplePayment({ id }));
    stub = await startStub((_req, _body, attempt) =>
      attempt === 1 ? { status: 200, body: { data: [a, b], hasMore: true } } : { status: 200, body: { data: [c], hasMore: false } },
    );
    const client = new VintemClient({ apiKey: 'vk_test_x', baseUrl: stub.url });

    const ids: string[] = [];
    for await (const payment of client.payments.listAll({ pageSize: 2 })) ids.push(payment.id);

    expect(ids).toEqual(['a', 'b', 'c']);
    expect(stub.requests.map((r) => r.url)).toEqual(['/payments?limit=2', '/payments?limit=2&startingAfter=b']);
  });

  it('capture posts the amount', async () => {
    const { client, only } = await setup(json(samplePayment({ status: 'CAPTURED', capturedMinor: 5000 })));

    const result = await client.payments.capture(PAYMENT_ID, { amountMinor: 5000 }, { idempotencyKey: 'cap-1' });

    const req = only();
    expect([req.method, req.url]).toEqual(['POST', `/payments/${PAYMENT_ID}/capture`]);
    expect(JSON.parse(req.body)).toEqual({ amountMinor: 5000 });
    expect(req.headers['idempotency-key']).toBe('cap-1');
    expect(result.data.status).toBe('CAPTURED');
  });

  it('capture without body sends no body', async () => {
    const { client, only } = await setup(json(samplePayment({ status: 'CAPTURED' })));

    await client.payments.capture(PAYMENT_ID);

    const req = only();
    expect(req.body).toBe('');
    expect(req.headers['content-type']).toBeUndefined();
    expect(req.headers['idempotency-key']).toBeDefined();
  });

  it('void posts without a body', async () => {
    const { client, only } = await setup(json(samplePayment({ status: 'VOIDED' })));

    const result = await client.payments.void(PAYMENT_ID);

    const req = only();
    expect([req.method, req.url, req.body]).toEqual(['POST', `/payments/${PAYMENT_ID}/void`, '']);
    expect(req.headers['idempotency-key']).toBe(result.idempotencyKey);
    expect(result.data.status).toBe('VOIDED');
  });

  it('refund posts the amount', async () => {
    const { client, only } = await setup(json(samplePayment({ status: 'PARTIALLY_REFUNDED', refundedMinor: 2000 })));

    const result = await client.payments.refund(PAYMENT_ID, { amountMinor: 2000 });

    const req = only();
    expect([req.method, req.url]).toEqual(['POST', `/payments/${PAYMENT_ID}/refunds`]);
    expect(JSON.parse(req.body)).toEqual({ amountMinor: 2000 });
    expect(result.data.refundedMinor).toBe(2000);
  });

  it('unknown status and extra fields pass through', async () => {
    const { client } = await setup(json(samplePayment({ status: 'CHARGEBACK', extra: 1 })));

    const payment = await client.payments.get(PAYMENT_ID);

    expect(payment.status).toBe('CHARGEBACK');
    expect(payment).toMatchObject({ extra: 1 });
  });
});

describe('webhookEndpoints', () => {
  const endpoint = { id: 'e1', url: 'https://shop.test/hooks', createdAt: '2026-11-29T10:00:00Z' };

  it('create posts the url and returns the secret', async () => {
    const created = { ...endpoint, secret: 'whsec_abc' };
    const { client, only } = await setup(json(created, 201));

    const result = await client.webhookEndpoints.create(endpoint.url);

    const req = only();
    expect([req.method, req.url]).toEqual(['POST', '/webhook-endpoints']);
    expect(JSON.parse(req.body)).toEqual({ url: endpoint.url });
    expect(req.headers['idempotency-key']).toBeUndefined();
    expect(result).toEqual(created);
  });

  it('list returns the data array', async () => {
    const { client, only } = await setup(json({ data: [endpoint] }));

    expect(await client.webhookEndpoints.list()).toEqual([endpoint]);
    expect([only().method, only().url]).toEqual(['GET', '/webhook-endpoints']);
  });

  it('delete sends DELETE and resolves to undefined', async () => {
    const { client, only } = await setup(() => ({ status: 204 }));

    expect(await client.webhookEndpoints.delete('e1')).toBeUndefined();
    expect([only().method, only().url]).toEqual(['DELETE', '/webhook-endpoints/e1']);
  });
});

describe('webhookDeliveries', () => {
  const delivery = {
    id: 'd1',
    endpointId: 'e1',
    eventId: 'ev1',
    eventType: 'payment.captured',
    payload: { id: 'ev1', type: 'payment.captured', occurredAt: '2026-11-29T10:00:00Z', payment: samplePayment() },
    status: 'FAILED',
    attemptCount: 8,
    createdAt: '2026-11-29T10:00:00Z',
  };

  it('list sends the filters and returns the data array', async () => {
    const { client, only } = await setup(json({ data: [delivery] }));

    const result = await client.webhookDeliveries.list({ endpointId: 'e1', status: 'FAILED', limit: 5 });

    expect([only().method, only().url]).toEqual(['GET', '/webhook-deliveries?endpointId=e1&status=FAILED&limit=5']);
    expect(result).toEqual([delivery]);
  });

  it('get fetches one delivery', async () => {
    const { client, only } = await setup(json({ ...delivery, attempts: [] }));

    expect(await client.webhookDeliveries.get('d1')).toEqual({ ...delivery, attempts: [] });
    expect([only().method, only().url]).toEqual(['GET', '/webhook-deliveries/d1']);
  });

  it('retry posts and returns the rescheduled delivery', async () => {
    const { client, only } = await setup(json({ ...delivery, status: 'PENDING' }, 202));

    const result = await client.webhookDeliveries.retry('d1');

    expect([only().method, only().url, only().body]).toEqual(['POST', '/webhook-deliveries/d1/retry', '']);
    expect(result.status).toBe('PENDING');
  });
});

describe('apiKeys', () => {
  const key = { id: 'k1', label: 'checkout', hint: 'x9z1', createdAt: '2026-11-29T10:00:00Z' };

  it('create posts the label and returns the key', async () => {
    const issued = { ...key, key: 'vk_test_secret' };
    const { client, only } = await setup(json(issued, 201));

    expect(await client.apiKeys.create('checkout')).toEqual(issued);
    expect([only().method, only().url]).toEqual(['POST', '/api-keys']);
    expect(JSON.parse(only().body)).toEqual({ label: 'checkout' });
  });

  it('list returns the data array', async () => {
    const { client, only } = await setup(json({ data: [key] }));

    expect(await client.apiKeys.list()).toEqual([key]);
    expect([only().method, only().url]).toEqual(['GET', '/api-keys']);
  });

  it('revoke sends DELETE', async () => {
    const { client, only } = await setup(() => ({ status: 204 }));

    expect(await client.apiKeys.revoke('k1')).toBeUndefined();
    expect([only().method, only().url]).toEqual(['DELETE', '/api-keys/k1']);
  });
});

describe('blockedCards', () => {
  const blocked = { id: 'b1', cardLast4: '1111', reason: 'chargeback', createdAt: '2026-11-29T10:00:00Z' };

  it('block posts the payment id and reason', async () => {
    const { client, only } = await setup(json(blocked, 201));

    expect(await client.blockedCards.block(PAYMENT_ID, 'chargeback')).toEqual(blocked);
    expect([only().method, only().url]).toEqual(['POST', '/risk/blocked-cards']);
    expect(JSON.parse(only().body)).toEqual({ paymentId: PAYMENT_ID, reason: 'chargeback' });
  });

  it('list returns the data array', async () => {
    const { client, only } = await setup(json({ data: [blocked] }));

    expect(await client.blockedCards.list()).toEqual([blocked]);
    expect([only().method, only().url]).toEqual(['GET', '/risk/blocked-cards']);
  });

  it('unblock sends DELETE', async () => {
    const { client, only } = await setup(() => ({ status: 204 }));

    expect(await client.blockedCards.unblock('b1')).toBeUndefined();
    expect([only().method, only().url]).toEqual(['DELETE', '/risk/blocked-cards/b1']);
  });
});

describe('sandbox', () => {
  it('sandbox.payPix sends no Authorization header', async () => {
    const paid = samplePayment({ method: 'PIX', status: 'PAID' });
    const { client, only } = await setup(json(paid));

    expect(await client.sandbox.payPix('txid123')).toEqual(paid);
    const req = only();
    expect([req.method, req.url]).toEqual(['POST', '/sandbox/pix/txid123/pay']);
    expect(req.headers.authorization).toBeUndefined();
  });
});
