// Checks openapi/vintem-payments.yaml against the OpenAPI document vintem payments serves.
//
//   node scripts/check-upstream.mjs                                    # the vendored copy (CI)
//   node scripts/check-upstream.mjs http://localhost:8411/v3/api-docs  # a running vintem (scripts/e2e.sh)
//   node scripts/check-upstream.mjs path/to/payments.json
//
// Refresh the vendored copy with scripts/sync-upstream.sh. Rules: docs/adr/0004.
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parse } from 'yaml';
import { applyExceptions, diffSpecs } from './openapi-diff.mjs';

const root = new URL('..', import.meta.url);

/** Operations payments serves that the SDK leaves out on purpose. */
const NOT_IN_SDK = {
  'POST /admin/merchants': 'operator API behind X-Admin-Token, not a merchant call',
  'GET /merchant': 'read by the merchant dashboard; not in the SDK yet',
  'GET /payments/summary': 'dashboard figures; not in the SDK yet',
  'GET /payments/{}/operations': 'dashboard timeline; not in the SDK yet',
};

/** Differences where the served document is wrong and the SDK spec describes the wire. */
const PAYLOAD_IS_RAW_JSON =
  'DeliveryView.payload is a @JsonRawValue String: the server sends the event as a JSON object, '
  + 'but springdoc documents it as a string. Fix in vintem, then drop this entry.';
const ACCEPTED = Object.fromEntries(
  [
    'GET /webhook-deliveries 200 .data[].payload',
    'GET /webhook-deliveries/{} 200 .payload',
    'POST /webhook-deliveries/{}/retry 202 .payload',
  ].map((where) => [`${where}: type differs; spec object, upstream string`, PAYLOAD_IS_RAW_JSON]),
);

async function load(source) {
  if (/^https?:\/\//.test(source)) {
    const response = await fetch(source, { signal: AbortSignal.timeout(10_000) });
    if (!response.ok) throw new Error(`${source} answered ${response.status}`);
    return response.json();
  }
  // npm runs scripts from the package root; INIT_CWD is where `npm run` was typed.
  return JSON.parse(await readFile(resolve(process.env.INIT_CWD ?? process.cwd(), source), 'utf8'));
}

const source = process.argv[2] ?? fileURLToPath(new URL('openapi/upstream/payments.json', root));
const spec = parse(await readFile(new URL('openapi/vintem-payments.yaml', root), 'utf8'));
const upstream = await load(source);
const problems = applyExceptions(diffSpecs(spec, upstream), { notInSdk: NOT_IN_SDK, accepted: ACCEPTED });

if (problems.length) {
  console.error(`openapi/vintem-payments.yaml differs from ${source}:\n`);
  for (const p of problems) console.error(`  ${p}`);
  console.error('\nFix the spec (then `npm run generate` in typescript/ and the Java records), or, when the');
  console.error('served document is the one that is wrong, add an entry with a reason in scripts/check-upstream.mjs.');
  process.exit(1);
}
console.log(`openapi/vintem-payments.yaml matches ${source}`);
