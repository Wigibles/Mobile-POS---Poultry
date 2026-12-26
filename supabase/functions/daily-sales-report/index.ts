import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "npm:@supabase/supabase-js@2";

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-cron-secret",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;
const EMAIL_RE = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;

interface ReportSettings {
  enabled: boolean;
  recipients: string[];
  send_hour_manila: number;
  send_minute_manila: number;
  send_when_closed: boolean;
  include_expense_breakdown: boolean;
}

interface DailyReportSummary {
  total_sales: number;
  paid_sales: number;
  unpaid_sales: number;
  voided_amount: number;
  sales_count: number;
  paid_count: number;
  unpaid_count: number;
  voided_count: number;
  average_sale: number;
  settled_old_utang_total: number;
  settled_old_utang_count: number;
  cash_collected: number;
  store_expenses: number;
  restock_expenses: number;
  overhead_expenses: number;
  employee_cash_outs: number;
  total_outflows: number;
  net_cash: number;
  borrows_new_total: number;
  borrows_new_count: number;
  total_items_qty: number;
  total_line_items: number;
  first_sale_ms: number | null;
  last_sale_ms: number | null;
  outstanding_utang_all_time: number;
  outstanding_utang_customers: number;
}

interface DailyReportData {
  report_date: string;
  timezone: string;
  shop_name: string;
  is_store_closed: boolean;
  summary: DailyReportSummary;
  supplier_cost_summary?: {
    costed_revenue: number;
    total_cogs: number;
    gross_profit: number;
    costed_items_count: number;
    uncosted_items_count: number;
    coverage_pct: number;
  };
  transactions: Array<{
    id: number;
    order_number: number;
    timestamp: number;
    customer_name: string;
    status: string;
    total_amount: number;
    items_summary: string;
    cashier_name: string | null;
  }>;
  items_breakdown: Array<{
    product_name: string;
    variation_name: string;
    category: string;
    quantity_sold: number;
    revenue: number;
    orders_count: number;
  }>;
  category_breakdown: Array<{
    category: string;
    revenue: number;
    quantity: number;
    orders_count: number;
  }>;
  expenses: Array<{ id: number; title: string; category: string; supplier: string | null; amount: number }>;
  cash_outs: Array<{ id: number; cashier_name: string; amount: number; note: string | null }>;
  borrows: Array<{ id: number; borrower_name: string; amount: number; note: string | null }>;
  settled_utang: Array<{ id: number; customer_name: string; total_amount: number; settled_timestamp: number }>;
}

function json(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { ...CORS_HEADERS, "Content-Type": "application/json" },
  });
}

function constantTimeEquals(a: string, b: string): boolean {
  const enc = new TextEncoder();
  const ab = enc.encode(a);
  const bb = enc.encode(b);
  if (ab.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < ab.length; i++) diff |= ab[i] ^ bb[i];
  return diff === 0;
}

function manilaTodayDate(): string {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone: "Asia/Manila",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).formatToParts(new Date());
  const map: Record<string, string> = {};
  for (const p of parts) map[p.type] = p.value;
  return `${map.year}-${map.month}-${map.day}`;
}

function fmtPhp(val: number | null | undefined): string {
  const n = Number(val ?? 0);
  return `₱${n.toLocaleString("en-PH", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
}

function fmtLongDate(isoDate: string): string {
  const d = new Date(`${isoDate}T00:00:00+08:00`);
  return new Intl.DateTimeFormat("en-US", {
    timeZone: "Asia/Manila",
    weekday: "long",
    month: "long",
    day: "numeric",
    year: "numeric",
  }).format(d);
}

function fmtTime(ms: number | null | undefined): string {
  if (!ms) return "—";
  return new Intl.DateTimeFormat("en-US", {
    timeZone: "Asia/Manila",
    hour: "numeric",
    minute: "2-digit",
  }).format(new Date(Number(ms)));
}

function escHtml(raw: string): string {
  return raw
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function fmtShortDate(isoDate: string): string {
  const d = new Date(`${isoDate}T00:00:00+08:00`);
  return new Intl.DateTimeFormat("en-US", {
    timeZone: "Asia/Manila",
    month: "short",
    day: "numeric",
    year: "numeric",
  }).format(d);
}

function buildEmail(report: DailyReportData, includeExpenses: boolean) {
  const s = report.summary;
  const shop = report.shop_name || "Alyn's Poultry Supply";
  const niceDate = fmtLongDate(report.report_date);
  const shortDate = fmtShortDate(report.report_date);

  const subject = report.is_store_closed
    ? `${shop} Daily Report - ${shortDate} (Store Closed)`
    : `${shop} Daily Report - ${shortDate} (${fmtPhp(s.total_sales)})`;

  const topItems = report.items_breakdown.slice(0, 10);
  const topItemsRowsHtml = topItems.length > 0
    ? topItems.map((it) => `
      <tr>
        <td style="padding:7px 8px;border-bottom:1px solid #e5ebe7;font-size:13px;color:#1f2e26;">
          ${escHtml(it.product_name)} <span style="color:#5f7067;font-size:12px;">(${escHtml(it.variation_name)})</span>
        </td>
        <td style="padding:7px 8px;border-bottom:1px solid #e5ebe7;text-align:right;font-size:13px;color:#1f2e26;">${it.quantity_sold}</td>
        <td style="padding:7px 8px;border-bottom:1px solid #e5ebe7;text-align:right;font-size:13px;color:#1f2e26;">${fmtPhp(it.revenue)}</td>
      </tr>`).join("")
    : "";

  const expensesBlockHtml = includeExpenses && (s.total_outflows > 0 || s.borrows_new_total > 0)
    ? `
      <p style="margin:18px 0 6px;font-size:13px;font-weight:600;color:#1f2e26;">Expenses &amp; Cash-Outs</p>
      <table style="width:100%;max-width:460px;border-collapse:collapse;font-size:13px;color:#1f2e26;">
        <tr><td style="padding:3px 0;color:#52606d;">Restock Expenses</td><td style="text-align:right;">${fmtPhp(s.restock_expenses)}</td></tr>
        <tr><td style="padding:3px 0;color:#52606d;">Overhead Expenses</td><td style="text-align:right;">${fmtPhp(s.overhead_expenses)}</td></tr>
        <tr><td style="padding:3px 0;color:#52606d;">Employee Cash-Outs</td><td style="text-align:right;">${fmtPhp(s.employee_cash_outs)}</td></tr>
        ${s.borrows_new_total > 0 ? `<tr><td style="padding:3px 0;color:#52606d;">Family Borrows</td><td style="text-align:right;">${fmtPhp(s.borrows_new_total)}</td></tr>` : ""}
        <tr><td style="padding:6px 0 0;border-top:1px solid #dce5df;font-weight:600;">Net Cash (Collected - Outflows)</td><td style="padding:6px 0 0;border-top:1px solid #dce5df;text-align:right;font-weight:600;">${fmtPhp(s.net_cash)}</td></tr>
      </table>`
    : "";

  const summaryRowsHtml = report.is_store_closed
    ? `
      <p style="margin:14px 0;font-size:14px;line-height:1.5;color:#1f2e26;">
        No sales were recorded on ${escHtml(niceDate)}, so the store appears to have been closed today.
      </p>
      <table style="width:100%;max-width:460px;border-collapse:collapse;font-size:13px;color:#1f2e26;">
        <tr><td style="padding:4px 0;color:#52606d;">Orders Recorded</td><td style="text-align:right;font-weight:600;">0</td></tr>
        <tr><td style="padding:4px 0;color:#52606d;">Old Utang Collected Today</td><td style="text-align:right;font-weight:600;">${fmtPhp(s.settled_old_utang_total)}</td></tr>
        <tr><td style="padding:4px 0;color:#52606d;">All-Time Outstanding Utang</td><td style="text-align:right;">${fmtPhp(s.outstanding_utang_all_time)} (${s.outstanding_utang_customers} customers)</td></tr>
      </table>`
    : `
      <table style="width:100%;max-width:460px;border-collapse:collapse;font-size:13px;color:#1f2e26;margin-top:12px;">
        <tr><td style="padding:4px 0;color:#52606d;">Total Sales</td><td style="text-align:right;font-weight:700;font-size:15px;">${fmtPhp(s.total_sales)}</td></tr>
        <tr><td style="padding:4px 0;color:#52606d;">Orders</td><td style="text-align:right;">${s.sales_count} (Avg ${fmtPhp(s.average_sale)})</td></tr>
        <tr><td style="padding:4px 0;color:#52606d;">Paid Sales</td><td style="text-align:right;">${fmtPhp(s.paid_sales)} (${s.paid_count})</td></tr>
        <tr><td style="padding:4px 0;color:#52606d;">New Utang Today</td><td style="text-align:right;">${fmtPhp(s.unpaid_sales)} (${s.unpaid_count})</td></tr>
        <tr><td style="padding:4px 0;color:#52606d;">Old Utang Collected</td><td style="text-align:right;">${fmtPhp(s.settled_old_utang_total)} (${s.settled_old_utang_count})</td></tr>
        <tr><td style="padding:4px 0;border-top:1px solid #dce5df;font-weight:600;">Total Cash Collected</td><td style="padding:4px 0;border-top:1px solid #dce5df;text-align:right;font-weight:600;">${fmtPhp(s.cash_collected)}</td></tr>
        <tr><td style="padding:4px 0;color:#52606d;">Sales Time Range</td><td style="text-align:right;">${fmtTime(s.first_sale_ms)} - ${fmtTime(s.last_sale_ms)}</td></tr>
        ${s.voided_count > 0 ? `<tr><td style="padding:4px 0;color:#52606d;">Voided Orders</td><td style="text-align:right;">${s.voided_count} (${fmtPhp(s.voided_amount)})</td></tr>` : ""}
        <tr><td style="padding:4px 0;color:#52606d;">All-Time Outstanding Utang</td><td style="text-align:right;">${fmtPhp(s.outstanding_utang_all_time)} (${s.outstanding_utang_customers} customers)</td></tr>
      </table>`;

  const htmlBody = `<!doctype html>
<html>
  <body style="margin:0;padding:16px;font-family:Arial,Helvetica,sans-serif;font-size:14px;color:#1f2e26;line-height:1.5;">
    <p style="margin:0 0 12px;">Hi,</p>
    <p style="margin:0 0 12px;">
      Here is the daily sales summary for <strong>${escHtml(shop)}</strong> for <strong>${escHtml(niceDate)}</strong> (Asia/Manila).
    </p>
    ${summaryRowsHtml}
    ${expensesBlockHtml}
    ${topItemsRowsHtml ? `
      <p style="margin:18px 0 6px;font-size:13px;font-weight:600;color:#1f2e26;">Top Items Sold</p>
      <table style="width:100%;max-width:520px;border-collapse:collapse;">
        <thead>
          <tr>
            <th style="text-align:left;padding:6px 8px;border-bottom:1px solid #1b4332;font-size:12px;color:#52606d;">Item</th>
            <th style="text-align:right;padding:6px 8px;border-bottom:1px solid #1b4332;font-size:12px;color:#52606d;">Qty</th>
            <th style="text-align:right;padding:6px 8px;border-bottom:1px solid #1b4332;font-size:12px;color:#52606d;">Sales</th>
          </tr>
        </thead>
        <tbody>${topItemsRowsHtml}</tbody>
      </table>` : ""}
    <p style="margin:18px 0 8px;">
      The spreadsheet breakdown (.xlsx) is attached to this email, or you can view it directly in Google Sheets here:
      <br />
      <a href="{{SHEET_URL}}" style="color:#1b4332;">${escHtml(shop)} - ${escHtml(report.report_date)} (Google Sheet)</a>
    </p>
    <p style="margin:16px 0 0;font-size:12px;color:#5f7067;">
      --<br />
      ${escHtml(shop)} Daily Closing Report
    </p>
  </body>
</html>`;

  const textLines = [
    "Hi,",
    "",
    `Here is the daily sales summary for ${shop} for ${niceDate} (Asia/Manila).`,
    "",
    report.is_store_closed
      ? "Store Status: Closed (no sales recorded today)."
      : `Store Status: Open (${s.sales_count} orders)`,
    "",
    `Total Sales: ${fmtPhp(s.total_sales)}`,
    `Paid Sales: ${fmtPhp(s.paid_sales)} (${s.paid_count} orders)`,
    `New Utang Today: ${fmtPhp(s.unpaid_sales)} (${s.unpaid_count} orders)`,
    `Old Utang Collected Today: ${fmtPhp(s.settled_old_utang_total)} (${s.settled_old_utang_count})`,
    `Total Cash Collected: ${fmtPhp(s.cash_collected)}`,
  ];

  if (includeExpenses) {
    textLines.push(
      "",
      `Store Expenses (Restock): ${fmtPhp(s.restock_expenses)}`,
      `Store Expenses (Overhead): ${fmtPhp(s.overhead_expenses)}`,
      `Employee Cash-Outs: ${fmtPhp(s.employee_cash_outs)}`,
      `Net Cash: ${fmtPhp(s.net_cash)}`,
    );
  }

  textLines.push(
    "",
    `All-time Outstanding Utang: ${fmtPhp(s.outstanding_utang_all_time)} (${s.outstanding_utang_customers} customers)`,
    "",
    "The full spreadsheet breakdown (.xlsx) is attached to this email.",
  );

  return { subject, htmlBody, textBody: textLines.join("\n") };
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: CORS_HEADERS });
  }
  if (req.method !== "POST") {
    return json(405, { error: "Method not allowed.", code: "method_not_allowed" });
  }

  const supabaseUrl = Deno.env.get("SUPABASE_URL");
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (!supabaseUrl || !serviceRoleKey) {
    return json(500, { error: "Server configuration is missing.", code: "config_missing" });
  }

  const cronSecretExpected = (Deno.env.get("DAILY_REPORT_CRON_SECRET") ?? "").trim();
  const webhookUrl = (Deno.env.get("DAILY_REPORT_APPS_SCRIPT_URL") ?? "").trim();
  const webhookSecret = (Deno.env.get("DAILY_REPORT_WEBHOOK_SECRET") ?? "").trim();

  const supabaseAdmin = createClient(supabaseUrl, serviceRoleKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });

  // ── Authenticate caller: either valid x-cron-secret OR admin JWT ───────────
  const providedCronSecret = (req.headers.get("x-cron-secret") ?? "").trim();
  let isCron = false;
  let callerId: string | null = null;

  if (providedCronSecret) {
    if (!cronSecretExpected || !constantTimeEquals(providedCronSecret, cronSecretExpected)) {
      return json(401, { error: "Invalid cron secret.", code: "unauthorized" });
    }
    isCron = true;
  } else {
    const authHeader = req.headers.get("Authorization") ?? "";
    const match = authHeader.match(/^Bearer\s+(.+)$/i);
    const token = match?.[1]?.trim();
    if (!token) {
      return json(401, { error: "Authentication required.", code: "unauthorized" });
    }
    const { data: callerData, error: callerErr } = await supabaseAdmin.auth.getUser(token);
    if (callerErr || !callerData?.user) {
      return json(401, { error: "Invalid or expired session.", code: "unauthorized" });
    }
    callerId = callerData.user.id;
    const { data: profile } = await supabaseAdmin
      .from("profiles")
      .select("role")
      .eq("id", callerId)
      .maybeSingle();
    if (!profile || profile.role !== "admin") {
      return json(403, { error: "Owner/admin access is required.", code: "not_authorized" });
    }
  }

  let body: Record<string, unknown> = {};
  try {
    const parsed = await req.json();
    if (parsed && typeof parsed === "object") body = parsed as Record<string, unknown>;
  } catch {
    body = {};
  }

  const action = typeof body.action === "string" ? body.action : "send";

  // ── Action: status (admin only, never exposes secrets) ─────────────────────
  if (action === "status") {
    if (isCron) return json(403, { error: "Not allowed for cron.", code: "forbidden" });
    let webhookHost: string | null = null;
    try {
      if (webhookUrl) webhookHost = new URL(webhookUrl).host;
    } catch {
      webhookHost = null;
    }
    return json(200, {
      webhook_configured: Boolean(webhookUrl && webhookSecret && webhookHost),
      webhook_url_set: Boolean(webhookUrl),
      webhook_secret_set: Boolean(webhookSecret),
      cron_secret_set: Boolean(cronSecretExpected),
      webhook_host: webhookHost,
    });
  }

  if (action !== "send") {
    return json(400, { error: `Unknown action: ${action}`, code: "unknown_action" });
  }

  // ── Action: send ───────────────────────────────────────────────────────────
  const trigger: "scheduled" | "manual" | "test" = isCron
    ? "scheduled"
    : body.trigger === "test"
      ? "test"
      : "manual";

  const requestedDate = typeof body.reportDate === "string" ? body.reportDate.trim() : "";
  const reportDate = DATE_RE.test(requestedDate) ? requestedDate : manilaTodayDate();

  const { data: settingsRow, error: settingsErr } = await supabaseAdmin
    .from("daily_report_settings")
    .select("*")
    .eq("id", 1)
    .single();

  if (settingsErr || !settingsRow) {
    return json(500, { error: "Could not load daily report settings.", code: "settings_missing" });
  }
  const settings = settingsRow as ReportSettings;

  // Validate recipient list (allow override only for non-cron manual/test runs).
  let recipients = Array.isArray(settings.recipients) ? settings.recipients : [];
  if (!isCron && Array.isArray(body.recipients) && body.recipients.length > 0) {
    const clean = body.recipients
      .filter((r): r is string => typeof r === "string")
      .map((r) => r.trim().toLowerCase())
      .filter((r) => EMAIL_RE.test(r));
    if (clean.length === 0) {
      return json(400, { error: "Provide at least one valid recipient email.", code: "invalid_recipients" });
    }
    recipients = Array.from(new Set(clean)).slice(0, 10);
  }

  if (trigger === "scheduled" && !settings.enabled) {
    await supabaseAdmin.from("daily_report_logs").insert({
      report_date: reportDate,
      trigger_source: trigger,
      status: "skipped_disabled",
      recipients,
    });
    return json(200, { ok: true, status: "skipped_disabled", report_date: reportDate });
  }

  // Prevent duplicate scheduled emails for the same day.
  if (trigger === "scheduled") {
    const { data: existing } = await supabaseAdmin
      .from("daily_report_logs")
      .select("id")
      .eq("report_date", reportDate)
      .eq("trigger_source", "scheduled")
      .in("status", ["sent", "store_closed_sent"])
      .limit(1);
    if (existing && existing.length > 0) {
      await supabaseAdmin.from("daily_report_logs").insert({
        report_date: reportDate,
        trigger_source: trigger,
        status: "skipped_duplicate",
        recipients,
      });
      return json(200, { ok: true, status: "skipped_duplicate", report_date: reportDate });
    }
  }

  // Fetch authoritative daily report snapshot from Postgres.
  const { data: reportRaw, error: reportErr } = await supabaseAdmin.rpc(
    "owner_daily_sales_report",
    { p_report_date: reportDate },
  );
  if (reportErr || !reportRaw) {
    const msg = reportErr?.message ?? "Failed to build daily sales report.";
    await supabaseAdmin.from("daily_report_logs").insert({
      report_date: reportDate,
      trigger_source: trigger,
      status: "failed",
      recipients,
      error_message: msg,
      created_by: callerId,
    });
    return json(500, { error: msg, code: "report_failed" });
  }

  const report = reportRaw as DailyReportData;
  const totalSales = Number(report.summary?.total_sales ?? 0);
  const salesCount = Number(report.summary?.sales_count ?? 0);
  const isClosed = Boolean(report.is_store_closed);

  // Respect "notify when store is closed" for scheduled runs.
  if (trigger === "scheduled" && isClosed && !settings.send_when_closed) {
    await supabaseAdmin.from("daily_report_logs").insert({
      report_date: reportDate,
      trigger_source: trigger,
      status: "skipped_closed",
      is_store_closed: true,
      total_sales: totalSales,
      sales_count: salesCount,
      recipients,
    });
    return json(200, { ok: true, status: "skipped_closed", is_store_closed: true, report_date: reportDate });
  }

  if (!webhookUrl || !webhookSecret) {
    const msg = "Gmail & Google Sheets bridge is not configured yet. Deploy daily-sales-report.gs and set DAILY_REPORT_APPS_SCRIPT_URL and DAILY_REPORT_WEBHOOK_SECRET in Supabase Edge Function secrets.";
    await supabaseAdmin.from("daily_report_logs").insert({
      report_date: reportDate,
      trigger_source: trigger,
      status: "not_configured",
      is_store_closed: isClosed,
      total_sales: totalSales,
      sales_count: salesCount,
      recipients,
      error_message: msg,
      created_by: callerId,
    });
    return json(200, { ok: false, status: "not_configured", error: msg, report_date: reportDate, is_store_closed: isClosed });
  }

  const email = buildEmail(report, settings.include_expense_breakdown);

  try {
    const res = await fetch(webhookUrl, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      redirect: "follow",
      body: JSON.stringify({
        secret: webhookSecret,
        report,
        includeExpenses: settings.include_expense_breakdown,
        email: {
          ...email,
          recipients,
        },
      }),
    });

    const rawText = await res.text();
    let parsed: { success?: boolean; sheetUrl?: string; error?: string; fileName?: string; attachedXlsx?: boolean } = {};
    try {
      parsed = JSON.parse(rawText);
    } catch {
      parsed = { success: false, error: `Unexpected response (HTTP ${res.status}): ${rawText.slice(0, 200)}` };
    }

    if (!res.ok || !parsed.success) {
      const errMsg = parsed.error || `Apps Script error (HTTP ${res.status}).`;
      await supabaseAdmin.from("daily_report_logs").insert({
        report_date: reportDate,
        trigger_source: trigger,
        status: "failed",
        is_store_closed: isClosed,
        total_sales: totalSales,
        sales_count: salesCount,
        recipients,
        error_message: errMsg.slice(0, 500),
        created_by: callerId,
      });
      return json(502, { ok: false, status: "failed", error: errMsg });
    }

    const finalStatus = isClosed ? "store_closed_sent" : "sent";
    await supabaseAdmin.from("daily_report_logs").insert({
      report_date: reportDate,
      trigger_source: trigger,
      status: finalStatus,
      is_store_closed: isClosed,
      total_sales: totalSales,
      sales_count: salesCount,
      recipients,
      sheet_url: parsed.sheetUrl ?? null,
      created_by: callerId,
    });

    return json(200, {
      ok: true,
      status: finalStatus,
      report_date: reportDate,
      is_store_closed: isClosed,
      total_sales: totalSales,
      sales_count: salesCount,
      sheet_url: parsed.sheetUrl ?? null,
      file_name: parsed.fileName ?? null,
      attached_xlsx: Boolean(parsed.attachedXlsx),
      recipients,
    });
  } catch (err) {
    const errMsg = err instanceof Error ? err.message : String(err);
    await supabaseAdmin.from("daily_report_logs").insert({
      report_date: reportDate,
      trigger_source: trigger,
      status: "failed",
      is_store_closed: isClosed,
      total_sales: totalSales,
      sales_count: salesCount,
      recipients,
      error_message: errMsg.slice(0, 500),
      created_by: callerId,
    });
    return json(502, { ok: false, status: "failed", error: errMsg });
  }
});
