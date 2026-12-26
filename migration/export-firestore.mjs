#!/usr/bin/env node
/**
 * Read-only export of the old Firestore database for the Supabase migration.
 *
 * Usage:
 *   node migration/export-firestore.mjs [--out migration/firestore-export.json]
 *
 * Reads the project id + client API key from app/google-services.json unless
 * FIREBASE_PROJECT_ID / FIREBASE_API_KEY are set. This only READS. It never writes
 * to Firestore. The output contains customer names and debts — it is gitignored
 * and must not be committed or shared.
 */
import { createHash } from 'node:crypto';
import { readFile, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const COLLECTIONS = [
  'products',
  'product_variations',
  'categories',
  'transactions',
  'transaction_items',
  'cash_outs',
  'borrows',
  'operational_expenses',
];

function argValue(flag, fallback) {
  const i = process.argv.indexOf(flag);
  return i >= 0 && process.argv[i + 1] ? process.argv[i + 1] : fallback;
}

async function readFirebaseConfig() {
  let projectId = process.env.FIREBASE_PROJECT_ID;
  let apiKey = process.env.FIREBASE_API_KEY;
  if (!projectId || !apiKey) {
    const raw = await readFile(path.join(root, 'app', 'google-services.json'), 'utf8').catch(() => null);
    if (raw) {
      const cfg = JSON.parse(raw);
      projectId ||= cfg.project_info?.project_id;
      apiKey ||= cfg.client?.[0]?.api_key?.[0]?.current_key;
    }
  }
  if (!projectId || !apiKey) {
    throw new Error('Set FIREBASE_PROJECT_ID and FIREBASE_API_KEY (or keep app/google-services.json in place).');
  }
  return { projectId, apiKey };
}

/** Firestore REST "Value" -> plain JS value. */
function decodeValue(v) {
  if (v === null || v === undefined) return null;
  if ('stringValue' in v) return v.stringValue;
  if ('integerValue' in v) return Number(v.integerValue);
  if ('doubleValue' in v) return Number(v.doubleValue);
  if ('booleanValue' in v) return v.booleanValue;
  if ('nullValue' in v) return null;
  if ('timestampValue' in v) return v.timestampValue;
  if ('mapValue' in v) {
    const out = {};
    for (const [k, val] of Object.entries(v.mapValue.fields ?? {})) out[k] = decodeValue(val);
    return out;
  }
  if ('arrayValue' in v) return (v.arrayValue.values ?? []).map(decodeValue);
  if ('referenceValue' in v) return v.referenceValue;
  return null;
}

function decodeDocument(doc) {
  const out = { id: Number(doc.name.substring(doc.name.lastIndexOf('/') + 1)) };
  for (const [k, v] of Object.entries(doc.fields ?? {})) out[k] = decodeValue(v);
  return out;
}

async function listCollection({ projectId, apiKey }, collection) {
  const base = `https://firestore.googleapis.com/v1/projects/${projectId}/databases/(default)/documents/${collection}`;
  const docs = [];
  let pageToken;
  for (let page = 0; page < 1000; page++) {
    const u = new URL(base);
    u.searchParams.set('pageSize', '300');
    u.searchParams.set('key', apiKey);
    if (pageToken) u.searchParams.set('pageToken', pageToken);
    const res = await fetchWithRetry(u);
    if (!res.ok) {
      throw new Error(`${collection}: Firestore HTTP ${res.status}: ${(await res.text()).slice(0, 500)}`);
    }
    const json = await res.json();
    for (const d of json.documents ?? []) docs.push(decodeDocument(d));
    pageToken = json.nextPageToken;
    if (!pageToken) break;
  }
  return docs.sort((a, b) => a.id - b.id);
}

async function fetchWithRetry(url, attempts = 4) {
  let last;
  for (let i = 0; i < attempts; i++) {
    try {
      last = await fetch(url);
      if (last.status === 429 || last.status >= 500) {
        await new Promise((r) => setTimeout(r, 500 * 2 ** i));
        continue;
      }
      return last;
    } catch (e) {
      last = e;
      await new Promise((r) => setTimeout(r, 500 * 2 ** i));
    }
  }
  throw last;
}

function legacyUuid(collection, id) {
  // Deterministic UUID for old rows that had no client_uuid. Not a security value.
  const h = createHash('sha1').update(`alynpos:legacy:${collection}:${id}`).digest();
  h[6] = (h[6] & 0x0f) | 0x50;
  h[8] = (h[8] & 0x3f) | 0x80;
  const hex = h.toString('hex');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20, 32)}`;
}

async function main() {
  const outPath = path.resolve(root, argValue('--out', 'migration/firestore-export.json'));
  const cfg = await readFirebaseConfig();
  const collections = {};
  for (const c of COLLECTIONS) {
    const docs = await listCollection(cfg, c);
    collections[c] = docs;
    console.log(`${c}: ${docs.length}`);
  }
  const exportDoc = {
    schemaVersion: 1,
    exportedAt: new Date().toISOString(),
    projectId: cfg.projectId,
    collections,
  };
  await writeFile(outPath, JSON.stringify(exportDoc, null, 2), 'utf8');
  const total = COLLECTIONS.reduce((n, c) => n + collections[c].length, 0);
  console.log(`\nWrote ${total} documents to ${outPath}`);
  console.log('Contains customer data — gitignored; do not share or commit.');
}

main().catch((e) => {
  console.error(e?.message ?? e);
  process.exitCode = 1;
});
