// Structural comparison of the SDK's handwritten spec with the document vintem payments serves.
// Rules and their reasons: docs/adr/0004-spec-checked-against-the-served-document.md.

const METHODS = ['get', 'put', 'post', 'delete', 'patch'];

/** Every difference between `spec` (the SDK's) and `upstream` (served by payments), one line each. */
export function diffSpecs(spec, upstream) {
  const diffs = [];
  const specOps = operations(spec);
  const upstreamOps = operations(upstream);
  const keys = [...new Set([...specOps.keys(), ...upstreamOps.keys()])].sort();
  for (const key of keys) {
    const s = specOps.get(key);
    const u = upstreamOps.get(key);
    if (!u) diffs.push(`${key}: not served by payments`);
    else if (!s) diffs.push(`${key}: not in the SDK spec`);
    else diffOperation(key, { doc: spec, op: s }, { doc: upstream, op: u }, diffs);
  }
  return diffs;
}

/**
 * Drops the differences the SDK accepts on purpose. `notInSdk` maps an operation key to a reason,
 * `accepted` maps an exact difference to a reason. Entries that match nothing are reported, so an
 * exception cannot outlive its cause.
 */
export function applyExceptions(diffs, { notInSdk = {}, accepted = {} }) {
  const remaining = [];
  const usedOps = new Set();
  const usedAccepted = new Set();
  for (const diff of diffs) {
    const missing = diff.match(/^(.*): not in the SDK spec$/);
    if (missing && missing[1] in notInSdk) usedOps.add(missing[1]);
    else if (diff in accepted) usedAccepted.add(diff);
    else remaining.push(diff);
  }
  for (const key of Object.keys(notInSdk)) {
    if (!usedOps.has(key)) {
      remaining.push(`NOT_IN_SDK entry "${key}" is stale: the operation is in the SDK spec or no longer upstream`);
    }
  }
  for (const key of Object.keys(accepted)) {
    if (!usedAccepted.has(key)) remaining.push(`ACCEPTED entry "${key}" is stale: the difference no longer occurs`);
  }
  return remaining;
}

/**
 * `METHOD path` (path parameter names replaced by `{}`) -> the operation, with path-level parameters
 * merged in (the operation's own win on the same location and name).
 */
function operations(doc) {
  const ops = new Map();
  for (const [path, item] of Object.entries(doc.paths ?? {})) {
    for (const method of METHODS) {
      const op = item[method];
      if (!op) continue;
      const own = (op.parameters ?? []).map((p) => resolve(doc, p));
      const inherited = (item.parameters ?? []).map((p) => resolve(doc, p))
        .filter((p) => !own.some((o) => parameterKey(path, o) === parameterKey(path, p)));
      const parameters = [...inherited, ...own].map((p) => ({ ...p, key: parameterKey(path, p) }));
      ops.set(`${method.toUpperCase()} ${path.replace(/\{[^}]+\}/g, '{}')}`, { ...op, parameters });
    }
  }
  return ops;
}

/** Path parameters by position (`{}`, `{}#2`), header names without case, the rest by name. */
function parameterKey(path, p) {
  if (p.in === 'path') {
    const position = (path.match(/\{[^}]+\}/g) ?? []).indexOf(`{${p.name}}`) + 1;
    return `path {}${position > 1 ? `#${position}` : ''}`;
  }
  return `${p.in} ${p.in === 'header' ? p.name.toLowerCase() : p.name}`;
}

function resolve(doc, node) {
  for (let hops = 0; node?.$ref; hops++) {
    if (hops > 20 || !node.$ref.startsWith('#/')) throw new Error(`Cannot resolve ${node.$ref}`);
    node = node.$ref.slice(2).split('/').reduce((n, k) => n?.[k.replace(/~1/g, '/').replace(/~0/g, '~')], doc);
  }
  return node;
}

/** Resolves $refs and strips a nullable wrapper: `type: [T, 'null']` or `oneOf/anyOf: [X, {type: 'null'}]`. */
function unwrap(doc, node) {
  node = resolve(doc, node);
  for (const key of ['oneOf', 'anyOf']) {
    const variants = node?.[key];
    if (Array.isArray(variants)) {
      const rest = variants.filter((v) => resolve(doc, v)?.type !== 'null');
      if (rest.length === 1 && rest.length < variants.length) return unwrap(doc, rest[0]);
    }
  }
  if (Array.isArray(node?.type)) {
    const types = node.type.filter((t) => t !== 'null');
    if (types.length === 1) return { ...node, type: types[0] };
  }
  return node;
}

function diffOperation(key, spec, upstream, diffs) {
  diffParameters(key, spec, upstream, diffs);

  const specBody = jsonSchema(spec.doc, spec.op.requestBody);
  const upstreamBody = jsonSchema(upstream.doc, upstream.op.requestBody);
  if (specBody && upstreamBody) {
    diffSchema(`${key} request`, '', { doc: spec.doc, node: specBody }, { doc: upstream.doc, node: upstreamBody }, true, diffs);
  } else if (specBody || upstreamBody) {
    diffs.push(`${key} request: body only ${specBody ? 'in the SDK spec' : 'upstream'}`);
  }

  const success = (op) => Object.keys(op.responses ?? {}).filter((c) => /^2\d\d$/.test(c)).sort();
  const specCodes = success(spec.op);
  const upstreamCodes = success(upstream.op);
  if (specCodes.join() !== upstreamCodes.join()) {
    diffs.push(`${key}: success codes differ; spec ${specCodes.join(' ')}, upstream ${upstreamCodes.join(' ')}`);
    return;
  }
  for (const code of specCodes) {
    const specResponse = resolve(spec.doc, spec.op.responses[code]);
    const upstreamResponse = resolve(upstream.doc, upstream.op.responses[code]);
    const specHeaders = new Set(Object.keys(specResponse.headers ?? {}).map((h) => h.toLowerCase()));
    for (const header of Object.keys(upstreamResponse.headers ?? {})) {
      if (!specHeaders.has(header.toLowerCase())) diffs.push(`${key} ${code}: header ${header} only upstream`);
    }
    const s = jsonSchema(spec.doc, specResponse);
    const u = jsonSchema(upstream.doc, upstreamResponse);
    if (s && u) diffSchema(`${key} ${code}`, '', { doc: spec.doc, node: s }, { doc: upstream.doc, node: u }, false, diffs);
    else if (s || u) diffs.push(`${key} ${code}: body only ${s ? 'in the SDK spec' : 'upstream'}`);
  }
}

function jsonSchema(doc, holder) {
  return resolve(doc, holder)?.content?.['application/json']?.schema;
}

function diffParameters(key, spec, upstream, diffs) {
  const byKey = (op) => new Map(op.parameters.map((p) => [p.key, p]));
  const s = byKey(spec.op);
  const u = byKey(upstream.op);
  const describe = (p) => `${p.in} ${p.in === 'path' ? p.key.slice(5) : p.name} (${p.required ? 'required' : 'optional'})`;
  const onlySpec = [];
  const onlyUpstream = [];
  for (const [k, p] of s) {
    const other = u.get(k);
    if (!other || Boolean(other.required) !== Boolean(p.required)) onlySpec.push(describe(p));
  }
  for (const [k, p] of u) {
    const other = s.get(k);
    if (!other || Boolean(other.required) !== Boolean(p.required)) onlyUpstream.push(describe(p));
  }
  if (onlySpec.length || onlyUpstream.length) {
    const parts = [];
    if (onlySpec.length) parts.push(`only in the SDK spec ${onlySpec.sort().join(', ')}`);
    if (onlyUpstream.length) parts.push(`only upstream ${onlyUpstream.sort().join(', ')}`);
    diffs.push(`${key} parameters: ${parts.join('; ')}`);
  }
  for (const [k, p] of [...s].sort(([a], [b]) => a.localeCompare(b))) {
    const other = u.get(k);
    if (!other) continue;
    const label = `${key} parameter ${p.in === 'path' ? p.key : `${p.in} ${p.name}`}`;
    diffSchema(label, '', { doc: spec.doc, node: p.schema ?? {} }, { doc: upstream.doc, node: other.schema ?? {} }, true, diffs);
  }
}

function diffSchema(prefix, where, spec, upstream, request, diffs) {
  const s = unwrap(spec.doc, spec.node);
  const u = unwrap(upstream.doc, upstream.node);
  const label = where ? `${prefix} ${where}` : prefix;

  const composed = ['allOf', 'oneOf', 'anyOf'].find((k) => s[k] || u[k]);
  if (composed) {
    diffs.push(`${label}: ${composed} is not compared; describe the schema without it`);
    return;
  }
  if ((s.type ?? '') !== (u.type ?? '')) {
    diffs.push(`${label}: type differs; spec ${s.type ?? '(none)'}, upstream ${u.type ?? '(none)'}`);
    return;
  }
  if (u.format && u.format !== 'int32' && s.format !== u.format) {
    diffs.push(`${label}: format differs; spec ${s.format ?? '(none)'}, upstream ${u.format}`);
  }
  if (s.enum || u.enum) {
    const values = (e) => new Set((e ?? []).filter((v) => v !== null).map(String));
    const se = values(s.enum);
    const ue = values(u.enum);
    const onlySpec = [...se].filter((v) => !ue.has(v)).sort();
    const onlyUpstream = [...ue].filter((v) => !se.has(v)).sort();
    if (onlySpec.length || onlyUpstream.length) {
      const parts = [];
      if (onlySpec.length) parts.push(`only in the SDK spec: ${onlySpec.join(' ')}`);
      if (onlyUpstream.length) parts.push(`only upstream: ${onlyUpstream.join(' ')}`);
      diffs.push(`${label}: enum differs; ${parts.join('; ')}`);
    }
  }
  if (s.properties || u.properties) {
    const sp = s.properties ?? {};
    const up = u.properties ?? {};
    for (const name of [...new Set([...Object.keys(sp), ...Object.keys(up)])].sort()) {
      const path = `${where}.${name}`;
      if (!(name in up)) diffs.push(`${prefix} ${path}: only in the SDK spec`);
      else if (!(name in sp)) diffs.push(`${prefix} ${path}: only upstream`);
      else diffSchema(prefix, path, { doc: spec.doc, node: sp[name] }, { doc: upstream.doc, node: up[name] }, request, diffs);
    }
    if (request) {
      const specRequired = new Set(s.required ?? []);
      const missing = (u.required ?? []).filter((r) => !specRequired.has(r)).sort();
      if (missing.length) diffs.push(`${label}: upstream requires ${missing.join(', ')}, the SDK spec does not`);
    }
  }
  const extra = (n) => (typeof n.additionalProperties === 'object' ? n.additionalProperties : undefined);
  if (extra(s) || extra(u)) {
    diffSchema(prefix, `${where}.{*}`, { doc: spec.doc, node: extra(s) ?? {} }, { doc: upstream.doc, node: extra(u) ?? {} }, request, diffs);
  }
  if (s.items || u.items) {
    diffSchema(prefix, `${where}[]`, { doc: spec.doc, node: s.items ?? {} }, { doc: upstream.doc, node: u.items ?? {} }, request, diffs);
  }
}
