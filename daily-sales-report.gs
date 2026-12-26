/**
 * Google Apps Script — Alyn's Poultry Supply Daily Sales Report (Gmail + Sheet)
 * ===============================================================================
 * One-time setup (takes ~2 minutes):
 *   1. Open https://script.google.com and click "New project".
 *   2. Paste this entire file into Code.gs and save.
 *   3. Go to Project Settings (gear icon) -> Script Properties -> Add:
 *        Property: REPORT_SECRET
 *        Value:    <a strong random secret matching DAILY_REPORT_WEBHOOK_SECRET in Supabase>
 *   4. Run the function "authorizeServices" once in the editor and approve Gmail,
 *      Google Sheets, and Drive permissions.
 *   5. Click Deploy -> New deployment -> Web app:
 *        Execute as: "Me"
 *        Who has access: "Anyone"
 *   6. Copy the Web app URL and store it in Supabase Edge Function secrets as:
 *        DAILY_REPORT_APPS_SCRIPT_URL
 */

var CURRENCY_FMT = '"₱"#,##0.00';
var COLOR_DARK   = '#1B4332';
var COLOR_MID    = '#2D6A4F';
var COLOR_SOFT   = '#E9F5EE';
var COLOR_ZEBRA  = '#F8FAF8';
var COLOR_CLOSED = '#FEF3C7';
var COLOR_CLOSED_TEXT = '#92400E';
var COLOR_MUTED  = '#52606D';
var COLOR_BORDER = '#D9E2DC';

function authorizeServices() {
  // Run once inside the editor to trigger Google's OAuth permission prompt.
  var me = Session.getActiveUser().getEmail();
  Logger.log('Authorized as: ' + (me || 'current user'));
  Logger.log('Remaining daily Gmail quota: ' + MailApp.getRemainingDailyQuota());
  Logger.log('REPORT_SECRET set: ' + Boolean(PropertiesService.getScriptProperties().getProperty('REPORT_SECRET')));
}

function doGet() {
  return jsonOut({
    status: 'ok',
    service: "Alyn's Poultry Supply — Daily Sales Report Bridge"
  });
}

function doPost(e) {
  try {
    if (!e || !e.postData || !e.postData.contents) {
      return jsonOut({ success: false, error: 'Missing JSON payload.' });
    }
    var payload = JSON.parse(e.postData.contents);
    var expected = PropertiesService.getScriptProperties().getProperty('REPORT_SECRET') || '';
    if (!expected || !constantTimeEquals(String(payload.secret || ''), expected)) {
      return jsonOut({ success: false, error: 'Unauthorized request.' });
    }

    var report = payload.report;
    var emailCfg = payload.email || {};
    var recipients = (emailCfg.recipients || []).filter(function (r) { return Boolean(r); });
    if (!report || !report.report_date) {
      return jsonOut({ success: false, error: 'Missing report data.' });
    }
    if (recipients.length === 0) {
      return jsonOut({ success: false, error: 'No recipients provided.' });
    }

    var includeExpenses = payload.includeExpenses !== false;
    var ss = buildReportSpreadsheet(report, includeExpenses);
    var sheetId = ss.getId();
    var sheetUrl = ss.getUrl();

    // Share live Google Sheet with recipients (non-blocking if any email isn't a Google account).
    recipients.forEach(function (addr) {
      try {
        ss.addViewer(addr);
      } catch (shareErr) {
        Logger.log('Could not share sheet with ' + addr + ': ' + shareErr);
      }
    });

    // Export as .xlsx attachment so Gmail includes the full multi-tab breakdown file.
    SpreadsheetApp.flush();
    var fileName = 'Alyns-Poultry-Daily-Sales-' + report.report_date + '.xlsx';
    var exportUrl = 'https://docs.google.com/spreadsheets/d/' + sheetId + '/export?format=xlsx';
    var exportRes = UrlFetchApp.fetch(exportUrl, {
      headers: { Authorization: 'Bearer ' + ScriptApp.getOAuthToken() },
      muteHttpExceptions: true
    });

    var attachments = [];
    if (exportRes.getResponseCode() === 200) {
      attachments.push(
        exportRes.getBlob()
          .setName(fileName)
          .setContentType('application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
      );
    } else {
      Logger.log('XLSX export failed HTTP ' + exportRes.getResponseCode() + ': ' + exportRes.getContentText());
    }

    var subject = String(emailCfg.subject || ('Daily Sales Report - ' + report.report_date));
    var textBody = String(emailCfg.textBody || '')
      + '\n\nGoogle Sheet (live breakdown): ' + sheetUrl + '\n';
    var htmlBody = String(emailCfg.htmlBody || '')
      .replace(/\{\{SHEET_URL\}\}/g, sheetUrl);

    if (htmlBody.indexOf(sheetUrl) === -1) {
      htmlBody += '<p><a href="' + sheetUrl + '">Open Google Sheet Breakdown</a></p>';
    }

    var senderEmail = '';
    try { senderEmail = Session.getActiveUser().getEmail() || ''; } catch (e) {}

    var mailOptions = {
      name: report.shop_name || "Alyn's Poultry Supply",
      htmlBody: htmlBody,
      attachments: attachments
    };
    if (senderEmail) {
      mailOptions.replyTo = senderEmail;
    }

    GmailApp.sendEmail(recipients.join(','), subject, textBody, mailOptions);

    return jsonOut({
      success: true,
      sheetId: sheetId,
      sheetUrl: sheetUrl,
      fileName: fileName,
      attachedXlsx: attachments.length > 0,
      sentTo: recipients
    });
  } catch (err) {
    return jsonOut({ success: false, error: err && err.message ? err.message : String(err) });
  }
}

function buildReportSpreadsheet(report, includeExpenses) {
  var isClosed = Boolean(report.is_store_closed);
  var shopName = report.shop_name || "Alyn's Poultry Supply";
  var title = shopName + (isClosed ? ' — Store Closed (' : ' — Daily Sales Report (') + report.report_date + ')';
  var ss = SpreadsheetApp.create(title);

  // ── Tab 1: Summary ────────────────────────────────────────────────────────
  var summarySheet = ss.getSheets()[0];
  summarySheet.setName('Summary');
  var s = report.summary || {};
  var rows = [
    [shopName + ' — Daily Sales Report', ''],
    ['Report Date (Asia/Manila)', report.report_date],
    ['Store Status', isClosed ? 'STORE CLOSED — No sales recorded' : 'OPEN (' + (s.sales_count || 0) + ' orders)'],
    ['Generated At', new Date().toLocaleString('en-PH', { timeZone: 'Asia/Manila' })],
    ['', ''],
    ['SALES SUMMARY', 'Amount / Count'],
    ['Total Sales (Non-voided)', num(s.total_sales)],
    ['Paid Sales (Same day)', num(s.paid_sales)],
    ['Unpaid Sales (Utang today)', num(s.unpaid_sales)],
    ['Old Utang Settled Today', num(s.settled_old_utang_total)],
    ['Total Cash Collected Today', num(s.cash_collected)],
    ['Voided / Returned Orders', num(s.voided_amount)],
    ['Orders Count (Non-voided)', num(s.sales_count)],
    ['Paid Orders', num(s.paid_count)],
    ['Unpaid Orders', num(s.unpaid_count)],
    ['Voided Orders', num(s.voided_count)],
    ['Average Sale', num(s.average_sale)],
    ['Total Quantity Sold', num(s.total_items_qty)],
    ['First Sale Time', s.first_sale_ms ? fmtTime(s.first_sale_ms) : '—'],
    ['Last Sale Time', s.last_sale_ms ? fmtTime(s.last_sale_ms) : '—']
  ];

  if (includeExpenses) {
    rows.push(['', '']);
    rows.push(['OUTFLOWS & CASH POSITION', 'Amount']);
    rows.push(['Store Expenses (Restock)', num(s.restock_expenses)]);
    rows.push(['Store Expenses (Overhead)', num(s.overhead_expenses)]);
    rows.push(['Employee Cash-Outs', num(s.employee_cash_outs)]);
    rows.push(['Total Outflows', num(s.total_outflows)]);
    rows.push(['Net Cash (Collected − Outflows)', num(s.net_cash)]);
    rows.push(['Family Borrows Today', num(s.borrows_new_total)]);
  }

  rows.push(['', '']);
  rows.push(['ALL-TIME CREDIT SNAPSHOT', 'Amount / Count']);
  rows.push(['Total Outstanding Utang', num(s.outstanding_utang_all_time)]);
  rows.push(['Customers with Unpaid Utang', num(s.outstanding_utang_customers)]);

  var cost = report.supplier_cost_summary || {};
  if (num(cost.costed_items_count) > 0) {
    rows.push(['', '']);
    rows.push(['SUPPLIER COST & MARGIN (OWNER ONLY)', 'Amount']);
    rows.push(['Costed Revenue', num(cost.costed_revenue)]);
    rows.push(['Cost of Goods Sold (COGS)', num(cost.total_cogs)]);
    rows.push(['Gross Profit', num(cost.gross_profit)]);
    rows.push(['Cost Coverage (%)', num(cost.coverage_pct)]);
  }

  summarySheet.getRange(1, 1, rows.length, 2).setValues(rows);
  summarySheet.getRange(1, 1, 1, 2).merge()
    .setBackground(COLOR_DARK).setFontColor('#FFFFFF').setFontWeight('bold').setFontSize(14);
  summarySheet.setRowHeight(1, 34);

  if (isClosed) {
    summarySheet.getRange(3, 2).setBackground(COLOR_CLOSED).setFontColor(COLOR_CLOSED_TEXT).setFontWeight('bold');
  } else {
    summarySheet.getRange(3, 2).setBackground(COLOR_SOFT).setFontColor(COLOR_DARK).setFontWeight('bold');
  }

  // Style section header rows and currency rows
  var currencyLabels = {
    'Total Sales (Non-voided)': true,
    'Paid Sales (Same day)': true,
    'Unpaid Sales (Utang today)': true,
    'Old Utang Settled Today': true,
    'Total Cash Collected Today': true,
    'Voided / Returned Orders': true,
    'Average Sale': true,
    'Store Expenses (Restock)': true,
    'Store Expenses (Overhead)': true,
    'Employee Cash-Outs': true,
    'Total Outflows': true,
    'Net Cash (Collected − Outflows)': true,
    'Family Borrows Today': true,
    'Total Outstanding Utang': true,
    'Costed Revenue': true,
    'Cost of Goods Sold (COGS)': true,
    'Gross Profit': true
  };
  var sectionLabels = {
    'SALES SUMMARY': true,
    'OUTFLOWS & CASH POSITION': true,
    'ALL-TIME CREDIT SNAPSHOT': true,
    'SUPPLIER COST & MARGIN (OWNER ONLY)': true
  };
  for (var r = 0; r < rows.length; r++) {
    var lbl = String(rows[r][0] || '');
    if (sectionLabels[lbl]) {
      summarySheet.getRange(r + 1, 1, 1, 2)
        .setBackground(COLOR_MID).setFontColor('#FFFFFF').setFontWeight('bold');
    } else if (currencyLabels[lbl]) {
      summarySheet.getRange(r + 1, 2).setNumberFormat(CURRENCY_FMT);
    }
    if (lbl === 'Total Sales (Non-voided)' || lbl === 'Net Cash (Collected − Outflows)') {
      summarySheet.getRange(r + 1, 1, 1, 2).setBackground(COLOR_SOFT).setFontWeight('bold');
    }
  }

  // Category Breakdown block below Summary
  var cats = report.category_breakdown || [];
  var catStart = rows.length + 2;
  summarySheet.getRange(catStart, 1, 1, 4).setValues([['CATEGORY BREAKDOWN', 'Orders', 'Qty Sold', 'Revenue']])
    .setBackground(COLOR_MID).setFontColor('#FFFFFF').setFontWeight('bold');
  if (cats.length > 0) {
    var catValues = cats.map(function (c) {
      return [c.category || 'Uncategorized', num(c.orders_count), num(c.quantity), num(c.revenue)];
    });
    summarySheet.getRange(catStart + 1, 1, catValues.length, 4).setValues(catValues);
    summarySheet.getRange(catStart + 1, 4, catValues.length, 1).setNumberFormat(CURRENCY_FMT);
  } else {
    summarySheet.getRange(catStart + 1, 1, 1, 4).merge()
      .setValue(isClosed ? 'Store closed — no category sales recorded.' : 'No category sales.')
      .setFontColor(COLOR_MUTED).setFontStyle('italic');
  }

  summarySheet.setColumnWidth(1, 290);
  summarySheet.setColumnWidth(2, 210);
  summarySheet.setColumnWidth(3, 120);
  summarySheet.setColumnWidth(4, 150);

  // ── Tab 2: Transactions ───────────────────────────────────────────────────
  var txSheet = ss.insertSheet('Transactions');
  var txHeaders = ['Order #', 'Tx ID', 'Time', 'Customer', 'Status', 'Items', 'Qty', 'Subtotal', 'Discount', 'Tax', 'Total', 'Cashier'];
  var txs = report.transactions || [];
  txSheet.getRange(1, 1, 1, txHeaders.length).setValues([txHeaders])
    .setBackground(COLOR_DARK).setFontColor('#FFFFFF').setFontWeight('bold');
  txSheet.setFrozenRows(1);
  if (txs.length > 0) {
    var txRows = txs.map(function (t) {
      return [
        t.order_number || '',
        t.id || '',
        t.timestamp ? fmtTime(t.timestamp) : '',
        t.customer_name || 'Walk-in',
        t.status || '',
        t.items_summary || '',
        num(t.total_qty),
        num(t.subtotal),
        num(t.discount),
        num(t.tax),
        num(t.total_amount),
        t.cashier_name || ''
      ];
    });
    txSheet.getRange(2, 1, txRows.length, txHeaders.length).setValues(txRows);
    txSheet.getRange(2, 8, txRows.length, 4).setNumberFormat(CURRENCY_FMT);
    stripeRows(txSheet, 2, txRows.length, txHeaders.length);
  } else {
    txSheet.getRange(2, 1, 1, txHeaders.length).merge()
      .setValue('No transactions recorded on ' + report.report_date + ' (Store Closed).')
      .setBackground(COLOR_CLOSED).setFontColor(COLOR_CLOSED_TEXT).setFontStyle('italic');
  }
  txSheet.setColumnWidth(6, 360);
  txSheet.autoResizeColumns(1, 5);
  txSheet.autoResizeColumns(7, 6);

  // ── Tab 3: Items Sold ─────────────────────────────────────────────────────
  var itemSheet = ss.insertSheet('Items Sold');
  var itemHeaders = ['Product', 'Variation', 'Category', 'Qty Sold', 'Base Units', 'Avg Unit Price', 'Revenue', 'Orders'];
  var items = report.items_breakdown || [];
  itemSheet.getRange(1, 1, 1, itemHeaders.length).setValues([itemHeaders])
    .setBackground(COLOR_DARK).setFontColor('#FFFFFF').setFontWeight('bold');
  itemSheet.setFrozenRows(1);
  if (items.length > 0) {
    var itemRows = items.map(function (it) {
      return [
        it.product_name || '',
        it.variation_name || '',
        it.category || 'Uncategorized',
        num(it.quantity_sold),
        num(it.base_units),
        num(it.avg_unit_price),
        num(it.revenue),
        num(it.orders_count)
      ];
    });
    itemSheet.getRange(2, 1, itemRows.length, itemHeaders.length).setValues(itemRows);
    itemSheet.getRange(2, 6, itemRows.length, 2).setNumberFormat(CURRENCY_FMT);
    stripeRows(itemSheet, 2, itemRows.length, itemHeaders.length);
  } else {
    itemSheet.getRange(2, 1, 1, itemHeaders.length).merge()
      .setValue('No items sold on ' + report.report_date + ' (Store Closed).')
      .setBackground(COLOR_CLOSED).setFontColor(COLOR_CLOSED_TEXT).setFontStyle('italic');
  }
  itemSheet.autoResizeColumns(1, itemHeaders.length);

  // ── Tab 4: Expenses & Cash-Outs (optional) ────────────────────────────────
  var expenses = report.expenses || [];
  var cashOuts = report.cash_outs || [];
  var borrows = report.borrows || [];
  if (includeExpenses || expenses.length > 0 || cashOuts.length > 0 || borrows.length > 0) {
    var expSheet = ss.insertSheet('Expenses & Cash-Outs');
    var expHeaders = ['Type', 'Time', 'Title / Person', 'Category / Supplier', 'Amount', 'Note'];
    var expRows = [];
    expenses.forEach(function (e) {
      expRows.push([
        'Store Expense',
        e.timestamp ? fmtTime(e.timestamp) : '',
        e.title || '',
        (e.category || '') + (e.supplier ? ' — ' + e.supplier : ''),
        num(e.amount),
        e.note || ''
      ]);
    });
    cashOuts.forEach(function (c) {
      expRows.push([
        'Employee Cash-Out',
        c.timestamp ? fmtTime(c.timestamp) : '',
        c.cashier_name || '',
        'Cash-Out',
        num(c.amount),
        c.note || ''
      ]);
    });
    borrows.forEach(function (b) {
      expRows.push([
        'Family Borrow',
        b.timestamp ? fmtTime(b.timestamp) : '',
        b.borrower_name || '',
        b.returned_timestamp ? 'Returned' : 'Outstanding',
        num(b.amount),
        b.note || ''
      ]);
    });

    expSheet.getRange(1, 1, 1, expHeaders.length).setValues([expHeaders])
      .setBackground(COLOR_DARK).setFontColor('#FFFFFF').setFontWeight('bold');
    expSheet.setFrozenRows(1);
    if (expRows.length > 0) {
      expSheet.getRange(2, 1, expRows.length, expHeaders.length).setValues(expRows);
      expSheet.getRange(2, 5, expRows.length, 1).setNumberFormat(CURRENCY_FMT);
      stripeRows(expSheet, 2, expRows.length, expHeaders.length);
    } else {
      expSheet.getRange(2, 1, 1, expHeaders.length).merge()
        .setValue('No store expenses, cash-outs, or borrows recorded on ' + report.report_date + '.')
        .setFontColor(COLOR_MUTED).setFontStyle('italic');
    }
    expSheet.autoResizeColumns(1, expHeaders.length);
  }

  // ── Tab 5: Settled Old Utang (when applicable) ────────────────────────────
  var settled = report.settled_utang || [];
  if (settled.length > 0) {
    var stSheet = ss.insertSheet('Settled Old Utang');
    var stHeaders = ['Tx ID', 'Customer', 'Original Sale Date', 'Paid Time', 'Amount Paid'];
    stSheet.getRange(1, 1, 1, stHeaders.length).setValues([stHeaders])
      .setBackground(COLOR_DARK).setFontColor('#FFFFFF').setFontWeight('bold');
    stSheet.setFrozenRows(1);
    var stRows = settled.map(function (u) {
      return [
        u.id || '',
        u.customer_name || 'Walk-in',
        u.sale_timestamp ? fmtDate(u.sale_timestamp) : '',
        u.settled_timestamp ? fmtTime(u.settled_timestamp) : '',
        num(u.total_amount)
      ];
    });
    stSheet.getRange(2, 1, stRows.length, stHeaders.length).setValues(stRows);
    stSheet.getRange(2, 5, stRows.length, 1).setNumberFormat(CURRENCY_FMT);
    stripeRows(stSheet, 2, stRows.length, stHeaders.length);
    stSheet.autoResizeColumns(1, stHeaders.length);
  }

  return ss;
}

function stripeRows(sheet, startRow, numRows, numCols) {
  for (var i = 0; i < numRows; i++) {
    var range = sheet.getRange(startRow + i, 1, 1, numCols);
    if (i % 2 === 1) range.setBackground(COLOR_ZEBRA);
    range.setBorder(null, null, true, null, null, null, COLOR_BORDER, SpreadsheetApp.BorderStyle.SOLID);
  }
}

function num(v) {
  var n = Number(v);
  return isFinite(n) ? n : 0;
}

function fmtTime(ms) {
  return new Date(Number(ms)).toLocaleTimeString('en-PH', {
    timeZone: 'Asia/Manila',
    hour: 'numeric',
    minute: '2-digit'
  });
}

function fmtDate(ms) {
  return new Date(Number(ms)).toLocaleDateString('en-PH', {
    timeZone: 'Asia/Manila',
    year: 'numeric',
    month: 'short',
    day: 'numeric'
  });
}

function constantTimeEquals(a, b) {
  if (a.length !== b.length) return false;
  var diff = 0;
  for (var i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

function jsonOut(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}
