import assert from 'node:assert/strict';
import { test } from 'node:test';
import { applyExceptions, diffSpecs } from './openapi-diff.mjs';

const payment = (extra = {}) => ({
  type: 'object',
  required: ['id'],
  properties: {
    id: { type: 'string', format: 'uuid' },
    amountMinor: { type: 'integer', format: 'int64' },
    status: { type: 'string', enum: ['PENDING', 'PAID'] },
    ...extra,
  },
});

/** A one-operation document: GET /payments/{id} returning `schema`, optional POST body. */
function doc({ schema = payment(), path = '/payments/{id}', body, required, codes = ['200'], params } = {}) {
  const responses = Object.fromEntries(
    codes.map((c) => [c, { description: 'ok', content: { 'application/json': { schema } } }]),
  );
  const op = {
    parameters: params ?? [{ in: 'path', name: 'id', required: true, schema: { type: 'string' } }],
    responses,
  };
  if (body) op.requestBody = { content: { 'application/json': { schema: { type: 'object', required, properties: body } } } };
  return { openapi: '3.1.0', paths: { [path]: { [body ? 'post' : 'get']: op } }, components: { schemas: {} } };
}

test('identical documents have no differences', () => {
  assert.deepEqual(diffSpecs(doc(), doc()), []);
});

test('path parameter names do not matter', () => {
  const upstream = doc({
    path: '/payments/{paymentId}',
    params: [{ in: 'path', name: 'id', required: true, schema: { type: 'string' } }],
  });
  assert.deepEqual(diffSpecs(doc(), upstream), []);
});

test('an operation only upstream or only in the spec is reported', () => {
  assert.deepEqual(diffSpecs(doc(), doc({ path: '/refunds/{id}' })), [
    'GET /payments/{}: not served by payments',
    'GET /refunds/{}: not in the SDK spec',
  ]);
});

test('enum drift is reported', () => {
  const upstream = doc({ schema: payment({ status: { type: 'string', enum: ['PENDING', 'PAID', 'EXPIRED'] } }) });
  assert.deepEqual(diffSpecs(doc(), upstream), [
    'GET /payments/{} 200 .status: enum differs; only upstream: EXPIRED',
  ]);
});

test('a property only upstream or only in the spec is reported', () => {
  const upstream = doc({ schema: payment({ note: { type: 'string' } }) });
  assert.deepEqual(diffSpecs(doc(), upstream), ['GET /payments/{} 200 .note: only upstream']);
  assert.deepEqual(diffSpecs(upstream, doc()), ['GET /payments/{} 200 .note: only in the SDK spec']);
});

test('int64 must match, int32 may be left out, a spec-only format is fine', () => {
  const noFormat = doc({ schema: payment({ amountMinor: { type: 'integer' } }) });
  assert.deepEqual(diffSpecs(noFormat, doc()), [
    'GET /payments/{} 200 .amountMinor: format differs; spec (none), upstream int64',
  ]);
  const int32 = doc({ schema: payment({ count: { type: 'integer', format: 'int32' } }) });
  assert.deepEqual(diffSpecs(doc({ schema: payment({ count: { type: 'integer' } }) }), int32), []);
  const uri = doc({ schema: payment({ url: { type: 'string', format: 'uri' } }) });
  assert.deepEqual(diffSpecs(uri, doc({ schema: payment({ url: { type: 'string' } }) })), []);
});

test('type differences are reported', () => {
  const upstream = doc({ schema: payment({ amountMinor: { type: 'string' } }) });
  assert.deepEqual(diffSpecs(doc(), upstream), [
    'GET /payments/{} 200 .amountMinor: type differs; spec integer, upstream string',
  ]);
});

test('nullable wrappers and $refs are unwrapped', () => {
  const spec = doc({
    schema: payment({
      declineReason: { type: ['string', 'null'] },
      card: { oneOf: [{ $ref: '#/components/schemas/Card' }, { type: 'null' }] },
    }),
  });
  spec.components.schemas.Card = { type: 'object', properties: { last4: { type: 'string' } } };
  const upstream = doc({
    schema: payment({ declineReason: { type: 'string' }, card: { $ref: '#/components/schemas/CardView' } }),
  });
  upstream.components.schemas.CardView = { type: 'object', properties: { last4: { type: 'string' } } };
  assert.deepEqual(diffSpecs(spec, upstream), []);
});

test('arrays are compared through their items', () => {
  const list = (s) => doc({ schema: { type: 'object', properties: { data: { type: 'array', items: s } } } });
  const upstream = list(payment({ note: { type: 'string' } }));
  assert.deepEqual(diffSpecs(list(payment()), upstream), ['GET /payments/{} 200 .data[].note: only upstream']);
});

test('request: the spec may require more than upstream, never less', () => {
  const body = { amountMinor: { type: 'integer', format: 'int64' }, currency: { type: 'string' } };
  const stricter = doc({ body, required: ['amountMinor', 'currency'] });
  const looser = doc({ body, required: ['currency'] });
  assert.deepEqual(diffSpecs(stricter, looser), []);
  assert.deepEqual(diffSpecs(looser, stricter), [
    'POST /payments/{} request: upstream requires amountMinor, the SDK spec does not',
  ]);
});

test('a request body on one side only is reported', () => {
  const spec = doc({ body: { amountMinor: { type: 'integer' } } });
  const upstream = structuredClone(spec);
  delete upstream.paths['/payments/{id}'].post.requestBody;
  assert.deepEqual(diffSpecs(spec, upstream), ['POST /payments/{} request: body only in the SDK spec']);
});

test('parameters must match by location, name and required', () => {
  const header = { in: 'header', name: 'Idempotency-Key', required: true, schema: { type: 'string' } };
  const path = { in: 'path', name: 'id', required: true, schema: { type: 'string' } };
  const optional = doc({ params: [path, { ...header, required: false }] });
  assert.deepEqual(diffSpecs(optional, doc({ params: [path, header] })), [
    'GET /payments/{} parameters: only in the SDK spec header Idempotency-Key (optional); only upstream header Idempotency-Key (required)',
  ]);
});

test('success codes must match; error codes only in the spec are fine', () => {
  assert.deepEqual(diffSpecs(doc({ codes: ['200', '404'] }), doc()), []);
  assert.deepEqual(diffSpecs(doc(), doc({ codes: ['200', '201'] })), [
    'GET /payments/{}: success codes differ; spec 200, upstream 200 201',
  ]);
});

test('upstream success headers must be in the spec', () => {
  const upstream = doc();
  upstream.paths['/payments/{id}'].get.responses['200'].headers = { 'Idempotent-Replayed': { schema: { type: 'string' } } };
  assert.deepEqual(diffSpecs(doc(), upstream), ['GET /payments/{} 200: header Idempotent-Replayed only upstream']);
});

test('exceptions silence listed differences and stale ones are errors', () => {
  const diffs = ['GET /merchant: not in the SDK spec', 'GET /x 200 .payload: type differs; spec object, upstream string'];
  const exceptions = {
    notInSdk: { 'GET /merchant': 'dashboard only', 'GET /gone': 'removed upstream' },
    accepted: {
      'GET /x 200 .payload: type differs; spec object, upstream string': 'raw JSON',
      'GET /y: stale': 'fixed upstream',
    },
  };
  assert.deepEqual(applyExceptions(diffs, exceptions), [
    'NOT_IN_SDK entry "GET /gone" is stale: the operation is in the SDK spec or no longer upstream',
    'ACCEPTED entry "GET /y: stale" is stale: the difference no longer occurs',
  ]);
});

test('parameter schemas are compared like body schemas', () => {
  const path = (format) => ({ in: 'path', name: 'id', required: true, schema: { type: 'string', format } });
  const status = (values) => ({ in: 'query', name: 'status', schema: { type: 'string', enum: values } });
  const spec = doc({ params: [path('uuid'), status(['PENDING'])] });
  const upstream = doc({ params: [path('uuid'), status(['PENDING', 'DEAD'])] });
  assert.deepEqual(diffSpecs(spec, upstream), [
    'GET /payments/{} parameter query status: enum differs; only upstream: DEAD',
  ]);
  assert.deepEqual(diffSpecs(doc({ params: [path(undefined)] }), doc({ params: [path('uuid')] })), [
    'GET /payments/{} parameter path {}: format differs; spec (none), upstream uuid',
  ]);
});

test('path-level parameters count, header names ignore case', () => {
  const header = { in: 'header', name: 'Idempotency-Key', required: true, schema: { type: 'string' } };
  const path = { in: 'path', name: 'id', required: true, schema: { type: 'string' } };
  const spec = doc({ params: [path, header] });
  const upstream = doc({ params: [] });
  upstream.paths['/payments/{id}'].parameters = [path, { ...header, name: 'idempotency-key' }];
  assert.deepEqual(diffSpecs(spec, upstream), []);
});

test('additionalProperties are compared; schema composition fails loudly', () => {
  const map = (type) => doc({ schema: { type: 'object', additionalProperties: { type } } });
  assert.deepEqual(diffSpecs(map('integer'), map('string')), [
    'GET /payments/{} 200 .{*}: type differs; spec integer, upstream string',
  ]);
  const composed = doc({ schema: { allOf: [payment(), payment()] } });
  assert.deepEqual(diffSpecs(composed, composed), [
    'GET /payments/{} 200: allOf is not compared; describe the schema without it',
  ]);
});
