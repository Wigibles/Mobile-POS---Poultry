#!/usr/bin/env node
/**
 * Import a Firestore export (from export-firestore.mjs) into a fresh Supabase
 * project. Uses the service_role key, so it can bypass RLS for the bulk load.
 *
 * Usage (PowerShell):
 *   $env:SUPABASE_URL = 'https://<project-ref>.supabase.co'
 *   $env:SUPABASE_SERVICE_ROLE_KEY = '<secret service_role key>'
 *   node migration/import-supabase.mjs --in migration/firestore-export.json
 *
 * Optional: --dry-run (validate file + print counts only; no network)
 *
 * This is idempotent: rows are upserted by legacy id, and deterministic
 * client_uuid values are derived from (collection, id) for old sales/log rows.
 * Never put SUPABASE_SERVICE_ROLE_KEY in the Android app or commit it.
 */
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const BATCH = 400;

function argValue(flag, fallback) {
  const i = process.argv.indexOf(flag);
  return i >= 0 && process.argv[i + 1] ? process.argv[i + 1] : fallback;
}

const num = (v, fallback = 0) => (v === null || v === undefined || v === '' ? fallback : Number(v));
const str = (v, fallback = '') => (typeof v === 'string' ? v : fallback);
const nullableNum = (v) => (v === null || v === undefined || v === '' ? null : Number(v));
const nullableStr = (v) => (v === null || v === undefined ? null : String(v));

function assertFinite(value, what) {
  if (!Number.isFinite(value)) throw new Error(`Non-numeric value for ${what}: ${JSON.stringify(value)}`);
  return value;
}

function legacyUuid(collection, id) {
  // Same derivation as export-firestore.mjs (kept in both files so either can run standalone).
  const h = createHash('sha1').update(`alynpos:legacy:${collection}:${id}`).digest();
  h[6] = (h[6] & 0x0f) | 0x50;
  h[8] = (h[8] & 0x3f) | 0x80;
  const hex = h.toString('hex');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20, 32)}`;
}

function buildRows(exportDoc) {
  const c = exportDoc.collections ?? {};
  const docs = (name) => c[name] ?? [];

  const categories = docs('categories').map((d) => ({
    id: assertFinite(num(d.id), 'categories.id'),
    name: str(d.name),
  }));

  const products = docs('products').map((d) => ({
    id: assertFinite(num(d.id), 'products.id'),
    name: str(d.name),
    category: str(d.category),
    supply_count: nullableNum(d.supplyCount),
    image_uri: nullableStr(d.imageUri),
  }));

  const variations = docs('product_variations').map((d) => ({
    id: assertFinite(num(d.id), 'product_variations.id'),
    product_id: assertFinite(num(d.productId), 'product_variations.productId'),
    name: str(d.name),
    price: assertFinite(num(d.price), 'product_variations.price'),
    multiplier: assertFinite(num(d.multiplier, 1), 'product_variations.multiplier'),
  }));

  const transactions = docs('transactions').map((d) => {
    const id = assertFinite(num(d.id), 'transactions.id');
    return {
      id,
      client_uuid: legacyUuid('transactions', id),
      customer_name: nullableStr(d.customerName),
      timestamp: assertFinite(num(d.timestamp), 'transactions.timestamp'),
      status: str(d.status, 'PAID'),
      subtotal: assertFinite(num(d.subtotal), 'transactions.subtotal'),
      tax: assertFinite(num(d.tax), 'transactions.tax'),
      discount: assertFinite(num(d.discount), 'transactions.discount'),
      total_amount: assertFinite(num(d.totalAmount), 'transactions.totalAmount'),
      settled_timestamp: nullableNum(d.settledTimestamp),
    };
  });

  const items = docs('transaction_items').map((d) => ({
    id: assertFinite(num(d.id), 'transaction_items.id'),
    transaction_id: assertFinite(num(d.transactionId), 'transaction_items.transactionId'),
    product_id: assertFinite(num(d.productId), 'transaction_items.productId'),
    product_name: str(d.productName),
    variation_name: str(d.variationName),
    price: assertFinite(num(d.price), 'transaction_items.price'),
    quantity: assertFinite(num(d.quantity), 'transaction_items.quantity'),
    multiplier: assertFinite(num(d.multiplier, 1), 'transaction_items.multiplier'),
  }));

  const cashOuts = docs('cash_outs').map((d) => {
    const id = assertFinite(num(d.id), 'cash_outs.id');
    return {
      id,
      client_uuid: legacyUuid('cash_outs', id),
      cashier_name: str(d.cashierName),
      amount: assertFinite(num(d.amount), 'cash_outs.amount'),
      note: nullableStr(d.note),
      timestamp: assertFinite(num(d.timestamp), 'cash_outs.timestamp'),
    };
  });

  const borrows = docs('borrows').map((d) => {
    const id = assertFinite(num(d.id), 'borrows.id');
    return {
      id,
      client_uuid: legacyUuid('borrows', id),
      borrower_name: str(d.borrowerName),
      amount: assertFinite(num(d.amount), 'borrows.amount'),
      note: nullableStr(d.note),
      timestamp: assertFinite(num(d.timestamp), 'borrows.timestamp'),
      returned_timestamp: nullableNum(d.returnedTimestamp),
    };
  });

  const expenses = docs('operational_expenses').map((d) => {
    const id = assertFinite(num(d.id), 'operational_expenses.id');
    return {
      id,
      client_uuid: legacyUuid('operational_expenses', id),
      title: str(d.title),
      amount: assertFinite(num(d.amount), 'operational_expenses.amount'),
      note: nullableStr(d.note),
      timestamp: assertFinite(num(d.timestamp), 'operational_expenses.timestamp'),
    };
  });

  return { categories, products, variations, transactions, items, cashOuts, borrows, expenses };
}

function checkDuplicates(rows, name) {
  const seen = new Set();
  for (const r of rows) {
    if (seen.has(r.id)) throw new Error(`${name}: duplicate id ${r.id} in export`);
    seen.add(r.id);
  }
}

function validate(rows) {
  for (const [name, list] of [
    ['categories', rows.categories],
    ['products', rows.products],
    ['product_variations', rows.variations],
    ['transactions', rows.transactions],
    ['transaction_items', rows.items],
    ['cash_outs', rows.cashOuts],
    ['borrows', rows.borrows],
    ['operational_expenses', rows.expenses],
  ]) checkDuplicates(list, name);

  const productIds = new Set(rows.products.map((p) => p.id));
  const badVariations = rows.variations.filter((v) => !productIds.has(v.product_id));
  if (badVariations.length) {
    throw new Error(`${badVariations.length} product_variations reference a missing product ` +
      `(e.g. variation ${badVariations[0].id} -> product ${badVariations[0].product_id}). Fix the export before importing.`);
  }
  const transactionIds = new Set(rows.transactions.map((t) => t.id));
  const orphanItems = rows.items.filter((i) => !transactionIds.has(i.transaction_id));
  if (orphanItems.length) {
    throw new Error(`${orphanItems.length} transaction_items reference a missing transaction ` +
      `(e.g. item ${orphanItems[0].id} -> transaction ${orphanItems[0].transaction_id}).`);
  }
  const badStatuses = rows.transactions.filter((t) => !['PAID', 'UNPAID', 'VOIDED'].includes(t.status));
  if (badStatuses.length) {
    console.warn(`WARNING: ${badStatuses.length} transactions have an unexpected status; the DB constraint may reject them: ` +
      [...new Set(badStatuses.map((t) => t.status))].join(', '));
  }
}

function assertServiceRole(key) {
  const parts = key.split('.');
  if (parts.length === 3) {
    try {
      const payload = JSON.parse(Buffer.from(parts[1], 'base64url').toString('utf8'));
      if (payload.role && payload.role !== 'service_role') {
        throw new Error(`SUPABASE_SERVICE_ROLE_KEY is not a service_role key (JWT role: ${payload.role}). Refusing to continue.`);
      }
    } catch (e) {
      if (e.message.includes('Refusing')) throw e;
    }
  }
}

async function supabaseRequest(url, serviceKey, method, pathname, { body, headers = {}, prefer } = {}) {
  const res = await fetch(`${url}/rest/v1/${pathname}`, {
    method,
    headers: {
      apikey: serviceKey,
      Authorization: `Bearer ${serviceKey}`,
      'Content-Type': 'application/json',
      ...(prefer ? { Prefer: prefer } : {}),
      ...headers,
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    throw new Error(`${method} ${pathname} failed: HTTP ${res.status} ${text.slice(0, 800)}`);
  }
  return res;
}

async function upsertBatches(url, key, table, rows) {
  for (let i = 0; i < rows.length; i += BATCH) {
    const chunk = rows.slice(i, i + BATCH);
    await supabaseRequest(url, key, 'POST', `${table}?on_conflict=id`, {
      body: chunk,
      prefer: 'resolution=merge-duplicates,return=minimal',
    });
    console.log(`  ${table}: ${Math.min(i + BATCH, rows.length)}/${rows.length}`);
  }
}

async function countRows(url, key, table) {
  const res = await fetch(`${url}/rest/v1/${table}?select=id&limit=1`, {
    method: 'HEAD',
    headers: { apikey: key, Authorization: `Bearer ${key}`, Prefer: 'count=exact', Range: '0-0' },
  });
  if (!res.ok) throw new Error(`HEAD ${table} failed: HTTP ${res.status}`);
  const range = res.headers.get('content-range') ?? '';
  const n = Number(range.split('/').pop());
  return Number.isFinite(n) ? n : null;
}

async function main() {
  const inPath = path.resolve(root, argValue('--in', 'migration/firestore-export.json'));
  const dryRun = process.argv.includes('--dry-run');
  const exportDoc = JSON.parse(await readFile(inPath, 'utf8'));
  const rows = buildRows(exportDoc);
  validate(rows);

  console.log(`Export from project "${exportDoc.projectId ?? '?'}" at ${exportDoc.exportedAt ?? '?'}`);
  console.log(`  categories ${rows.categories.length}, products ${rows.products.length}, variations ${rows.variations.length}`);
  console.log(`  transactions ${rows.transactions.length}, items ${rows.items.length}, cash_outs ${rows.cashOuts.length}, borrows ${rows.borrows.length}, expenses ${rows.expenses.length}`);
  if (dryRun) {
    console.log('Dry run only — nothing was sent to Supabase.');
    return;
  }

  const url = (process.env.SUPABASE_URL ?? '').replace(/\/+$/, '');
  const key = process.env.SUPABASE_SERVICE_ROLE_KEY ?? '';
  if (!url || !key) {
    throw new Error('Set SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY in the environment (never commit them).');
  }
  if (!/^https?:\/\//.test(url)) throw new Error('SUPABASE_URL must start with https://');
  assertServiceRole(key);

  console.log('\nImporting (parents before children):');
  await upsertBatches(url, key, 'categories', rows.categories);
  await upsertBatches(url, key, 'products', rows.products);
  await upsertBatches(url, key, 'product_variations', rows.variations);
  await upsertBatches(url, key, 'transactions', rows.transactions);
  await upsertBatches(url, key, 'transaction_items', rows.items);
  await upsertBatches(url, key, 'cash_outs', rows.cashOuts);
  await upsertBatches(url, key, 'borrows', rows.borrows);
  await upsertBatches(url, key, 'operational_expenses', rows.expenses);

  console.log('\nAdvancing identity sequences past legacy ids…');
  await supabaseRequest(url, key, 'POST', 'rpc/reset_identity_sequences', { body: {} });

  console.log('\nVerifying row counts:');
  const checks = [
    ['categories', rows.categories.length], ['products', rows.products.length],
    ['product_variations', rows.variations.length], ['transactions', rows.transactions.length],
    ['transaction_items', rows.items.length], ['cash_outs', rows.cashOuts.length],
    ['borrows', rows.borrows.length], ['operational_expenses', rows.expenses.length],
  ];
  let mismatch = 0;
  for (const [table, expected] of checks) {
    const actual = await countRows(url, key, table);
    const ok = actual === expected;
    if (!ok) mismatch++;
    console.log(`  ${ok ? 'OK ' : 'MISMATCH '} ${table}: ${actual ?? '?'} (export had ${expected})`);
  }
  if (mismatch) throw new Error(`${mismatch} table count(s) did not match — do not treat the import as complete.`);

  console.log('\nImport complete. Next: create staff Auth users, promote the owner, and open the app.');
  console.log('Old PINs are NOT migrated — Supabase Auth email/password replaces them.');
}

main().catch((e) => {
  console.error('\n' + (e?.message ?? e));
  process.exitCode = 1;
});
