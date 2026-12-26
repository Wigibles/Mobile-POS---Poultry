-- AlynPOS owner web portal — Private receipt photos, batch window metrics & per-batch curves
-- =============================================================================
-- Additive, zero-downtime migration (100% backward-compatible with Android v1.13):
--   * Adds nullable `receipt_path text` to public.operational_expenses.
--   * Creates PRIVATE storage bucket `expense-receipts` (admin-only SELECT/INSERT/UPDATE/DELETE).
--   * Updates public.owner_expense_recovery(p_include_operating_costs) to add:
--       - receipt_path, window_end_ms, days_covered, is_stale per batch
--       - supplier_summary rollup array
--   * Adds public.owner_batch_curve(p_batch_id, p_include_operating_costs) so the owner
--     can inspect the exact FIFO breakeven curve of ANY batch (active, past, or queued).
--   * Updates public.owner_daily_pnl to include `receipt_path` in itemized expenses.
-- =============================================================================

-- ── 1. Optional receipt photo path on public.operational_expenses ───────────
alter table public.operational_expenses
    add column if not exists receipt_path text;

-- ── 2. Private storage bucket for supplier receipts / delivery slips ────────
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'expense-receipts',
    'expense-receipts',
    false,
    5242880, -- 5 MB max per receipt image
    array['image/jpeg', 'image/png', 'image/webp']
)
on conflict (id) do update
set public = false,
    file_size_limit = 5242880,
    allowed_mime_types = array['image/jpeg', 'image/png', 'image/webp'];

-- Admin-only policies (cashiers and anon cannot read or write supplier receipts).
drop policy if exists expense_receipts_admin_select on storage.objects;
create policy expense_receipts_admin_select
    on storage.objects for select
    to authenticated
    using (bucket_id = 'expense-receipts' and public.is_admin());

drop policy if exists expense_receipts_admin_insert on storage.objects;
create policy expense_receipts_admin_insert
    on storage.objects for insert
    to authenticated
    with check (bucket_id = 'expense-receipts' and public.is_admin());

drop policy if exists expense_receipts_admin_update on storage.objects;
create policy expense_receipts_admin_update
    on storage.objects for update
    to authenticated
    using (bucket_id = 'expense-receipts' and public.is_admin())
    with check (bucket_id = 'expense-receipts' and public.is_admin());

drop policy if exists expense_receipts_admin_delete on storage.objects;
create policy expense_receipts_admin_delete
    on storage.objects for delete
    to authenticated
    using (bucket_id = 'expense-receipts' and public.is_admin());

-- ── 3. Updated FIFO Restock Breakeven & Supplier Summary RPC ────────────────
create or replace function public.owner_expense_recovery(
    p_include_operating_costs boolean default true
)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_include_ops boolean := coalesce(p_include_operating_costs, true);
    v_today_day date := (now() at time zone 'Asia/Manila')::date;
    v_now_ms bigint := (extract(epoch from now()) * 1000)::bigint;
    v_14d_start_ms bigint := (extract(epoch from (((v_today_day - 13)::timestamp) at time zone 'Asia/Manila')) * 1000)::bigint;

    v_earliest_ms bigint;
    v_pace_days integer := 14;
    v_pace_paid_14d numeric := 0;
    v_pace_emp_14d numeric := 0;
    v_pace_overhead_14d numeric := 0;
    v_avg_daily_paid_sales numeric := 0;
    v_avg_daily_operating_cost numeric := 0;
    v_avg_daily_net_cash_in numeric := 0;
    v_all_utang_total numeric := 0;
    v_all_utang_count integer := 0;
    v_total_restock_spent numeric := 0;
    v_total_overhead_spent numeric := 0;

    v_ids integer[] := array[]::integer[];
    v_titles text[] := array[]::text[];
    v_suppliers text[] := array[]::text[];
    v_notes text[] := array[]::text[];
    v_receipts text[] := array[]::text[];
    v_ts bigint[] := array[]::bigint[];
    v_purchase numeric[] := array[]::numeric[];
    v_emp_cost numeric[] := array[]::numeric[];
    v_overhead_cost numeric[] := array[]::numeric[];
    v_paid_sales numeric[] := array[]::numeric[];
    v_paid_orders integer[] := array[]::integer[];
    v_recovered boolean[] := array[]::boolean[];
    v_recovered_ts bigint[] := array[]::bigint[];
    v_completed_seq bigint[] := array[]::bigint[];
    v_first_seq bigint[] := array[]::bigint[];
    v_first_amt numeric[] := array[]::numeric[];
    v_utang_amt numeric[] := array[]::numeric[];
    v_utang_cnt integer[] := array[]::integer[];

    v_n integer := 0;
    v_rec record;
    v_ev record;
    v_seq bigint := 0;
    v_avail integer := 0;
    v_target integer;
    v_rem numeric;
    v_needed numeric;
    v_alloc numeric;
    v_total_cost_k numeric;
    v_i integer;
    v_k integer;
    v_active_idx integer;

    v_active_start_ms bigint;
    v_active_start_day date;
    v_active_prev_done_seq bigint;
    v_active_first_seq bigint;
    v_active_first_amt numeric;
    v_curve_granularity text := 'day';
    v_active_curve jsonb := '[]'::jsonb;

    v_total_net_profit numeric := 0;
    v_total_remaining_all numeric := 0;
    v_recovered_count integer := 0;
    v_recovering_count integer := 0;
    v_queued_count integer := 0;
    v_sum_days_to_be numeric := 0;
    v_count_days_to_be integer := 0;
    v_fastest_days integer := null;
    v_avg_days_to_be numeric := null;
    v_est_days_all integer := null;

    v_batches jsonb := '[]'::jsonb;
    v_supplier_summary jsonb := '[]'::jsonb;
    v_active_batch jsonb := null;
    v_batch_json jsonb;
    v_batch_total_cost numeric;
    v_batch_net numeric;
    v_batch_rem numeric;
    v_batch_rate numeric;
    v_batch_proj_bal numeric;
    v_batch_proj_rate numeric;
    v_batch_status text;
    v_batch_is_active boolean;
    v_batch_is_queued boolean;
    v_batch_is_stale boolean;
    v_batch_start_day date;
    v_batch_end_day date;
    v_batch_rec_day date;
    v_batch_days_elapsed integer;
    v_batch_days_covered integer;
    v_batch_days_to_be integer;
    v_batch_est_days integer;
    v_batch_est_ms bigint;
    v_window_end_ms bigint;
    v_tmp_utang_amt numeric;
    v_tmp_utang_cnt integer;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    select
        coalesce(sum(t.total_amount), 0)::numeric,
        count(*)::integer
    into v_all_utang_total, v_all_utang_count
    from public.transactions t
    where t.status = 'UNPAID';

    select
        coalesce(sum(o.amount) filter (where o.category = 'RESTOCK'), 0)::numeric,
        coalesce(sum(o.amount) filter (where o.category <> 'RESTOCK'), 0)::numeric
    into v_total_restock_spent, v_total_overhead_spent
    from public.operational_expenses o;

    select min(e.ts)
    into v_earliest_ms
    from (
        select t."timestamp" as ts from public.transactions t where t.status <> 'VOIDED'
        union all
        select c."timestamp" from public.cash_outs c
        union all
        select o."timestamp" from public.operational_expenses o
    ) e;

    if v_earliest_ms is not null then
        v_pace_days := greatest(
            1,
            least(
                14,
                (v_today_day - (to_timestamp(v_earliest_ms::double precision / 1000.0) at time zone 'Asia/Manila')::date) + 1
            )
        );
    else
        v_pace_days := 1;
    end if;

    select coalesce(sum(t.total_amount), 0)::numeric
    into v_pace_paid_14d
    from public.transactions t
    where t.status = 'PAID'
      and coalesce(t.settled_timestamp, t."timestamp") >= v_14d_start_ms
      and coalesce(t.settled_timestamp, t."timestamp") <= v_now_ms;

    if v_include_ops then
        select coalesce(sum(c.amount), 0)::numeric
        into v_pace_emp_14d
        from public.cash_outs c
        where c."timestamp" >= v_14d_start_ms
          and c."timestamp" <= v_now_ms;

        select coalesce(sum(o.amount), 0)::numeric
        into v_pace_overhead_14d
        from public.operational_expenses o
        where o.category <> 'RESTOCK'
          and o."timestamp" >= v_14d_start_ms
          and o."timestamp" <= v_now_ms;
    end if;

    v_avg_daily_paid_sales := round(v_pace_paid_14d / v_pace_days, 2);
    v_avg_daily_operating_cost := case
        when v_include_ops then round((v_pace_emp_14d + v_pace_overhead_14d) / v_pace_days, 2)
        else 0::numeric
    end;
    v_avg_daily_net_cash_in := round(v_avg_daily_paid_sales - v_avg_daily_operating_cost, 2);

    for v_rec in
        select
            o.id,
            o.title,
            o.supplier,
            o.note,
            o.receipt_path,
            o."timestamp",
            o.amount::numeric as amount
        from public.operational_expenses o
        where o.category = 'RESTOCK'
        order by o."timestamp" asc, o.id asc
    loop
        v_n := v_n + 1;
        v_ids := array_append(v_ids, v_rec.id);
        v_titles := array_append(v_titles, v_rec.title);
        v_suppliers := array_append(v_suppliers, v_rec.supplier);
        v_notes := array_append(v_notes, v_rec.note);
        v_receipts := array_append(v_receipts, v_rec.receipt_path);
        v_ts := array_append(v_ts, v_rec."timestamp");
        v_purchase := array_append(v_purchase, v_rec.amount);
        v_emp_cost := array_append(v_emp_cost, 0::numeric);
        v_overhead_cost := array_append(v_overhead_cost, 0::numeric);
        v_paid_sales := array_append(v_paid_sales, 0::numeric);
        v_paid_orders := array_append(v_paid_orders, 0);
        v_recovered := array_append(v_recovered, false);
        v_recovered_ts := array_append(v_recovered_ts, null::bigint);
        v_completed_seq := array_append(v_completed_seq, null::bigint);
        v_first_seq := array_append(v_first_seq, null::bigint);
        v_first_amt := array_append(v_first_amt, 0::numeric);
        v_utang_amt := array_append(v_utang_amt, 0::numeric);
        v_utang_cnt := array_append(v_utang_cnt, 0);
    end loop;

    if v_n = 0 then
        return jsonb_build_object(
            'as_of_ms', v_now_ms,
            'summary', jsonb_build_object(
                'include_operating_costs', v_include_ops,
                'total_batches', 0,
                'recovered_batches', 0,
                'recovering_batches', 0,
                'queued_batches', 0,
                'total_restock_spent', round(v_total_restock_spent, 2),
                'total_overhead_spent', round(v_total_overhead_spent, 2),
                'total_net_profit', 0,
                'total_remaining_all_batches', 0,
                'avg_days_to_breakeven', null,
                'fastest_days_to_breakeven', null,
                'avg_daily_paid_sales', v_avg_daily_paid_sales,
                'avg_daily_operating_cost', v_avg_daily_operating_cost,
                'avg_daily_net_cash_in', v_avg_daily_net_cash_in,
                'pace_window_days', v_pace_days,
                'estimated_days_all_batches', null,
                'all_outstanding_utang_total', round(v_all_utang_total, 2),
                'all_outstanding_utang_count', v_all_utang_count
            ),
            'active_batch', null,
            'active_curve_granularity', 'day',
            'active_curve', '[]'::jsonb,
            'batches', '[]'::jsonb,
            'supplier_summary', '[]'::jsonb
        );
    end if;

    for v_ev in
        select ev_ts, ev_prio, ev_id, ev_kind, ev_amount
        from (
            select
                c."timestamp" as ev_ts,
                1 as ev_prio,
                c.id as ev_id,
                'WAGE'::text as ev_kind,
                c.amount::numeric as ev_amount
            from public.cash_outs c
            where v_include_ops
              and c.amount > 0
              and c."timestamp" >= v_ts[1]

            union all

            select
                o."timestamp" as ev_ts,
                2 as ev_prio,
                o.id as ev_id,
                'OVERHEAD'::text as ev_kind,
                o.amount::numeric as ev_amount
            from public.operational_expenses o
            where v_include_ops
              and o.category <> 'RESTOCK'
              and o.amount > 0
              and o."timestamp" >= v_ts[1]

            union all

            select
                coalesce(t.settled_timestamp, t."timestamp") as ev_ts,
                3 as ev_prio,
                t.id as ev_id,
                'SALE'::text as ev_kind,
                t.total_amount::numeric as ev_amount
            from public.transactions t
            where t.status = 'PAID'
              and t.total_amount > 0
              and coalesce(t.settled_timestamp, t."timestamp") >= v_ts[1]
        ) events
        order by ev_ts asc, ev_prio asc, ev_id asc
    loop
        v_seq := v_seq + 1;

        while v_avail < v_n and v_ts[v_avail + 1] <= v_ev.ev_ts loop
            v_avail := v_avail + 1;
        end loop;

        if v_avail = 0 then
            continue;
        end if;

        if v_ev.ev_kind in ('WAGE', 'OVERHEAD') then
            v_target := null;
            for v_k in 1..v_avail loop
                if not v_recovered[v_k] then
                    v_target := v_k;
                    exit;
                end if;
            end loop;
            if v_target is null then
                v_target := v_avail;
            end if;

            if v_ev.ev_kind = 'WAGE' then
                v_emp_cost[v_target] := round(v_emp_cost[v_target] + v_ev.ev_amount, 2);
            else
                v_overhead_cost[v_target] := round(v_overhead_cost[v_target] + v_ev.ev_amount, 2);
            end if;

            v_total_cost_k := round(v_purchase[v_target] + v_emp_cost[v_target] + v_overhead_cost[v_target], 2);
            if v_paid_sales[v_target] < v_total_cost_k then
                v_recovered[v_target] := false;
                v_recovered_ts[v_target] := null;
                v_completed_seq[v_target] := null;
            end if;
        else
            v_rem := v_ev.ev_amount;
            while v_rem > 0.0001 loop
                v_target := null;
                for v_k in 1..v_avail loop
                    if not v_recovered[v_k] then
                        v_target := v_k;
                        exit;
                    end if;
                end loop;

                if v_target is not null then
                    v_total_cost_k := round(v_purchase[v_target] + v_emp_cost[v_target] + v_overhead_cost[v_target], 2);
                    v_needed := greatest(0::numeric, round(v_total_cost_k - v_paid_sales[v_target], 2));
                    if v_needed <= 0.0001 then
                        v_recovered[v_target] := true;
                        v_recovered_ts[v_target] := v_ev.ev_ts;
                        v_completed_seq[v_target] := v_seq;
                        continue;
                    end if;

                    if v_rem < v_needed then
                        v_alloc := round(v_rem, 2);
                        v_paid_sales[v_target] := round(v_paid_sales[v_target] + v_alloc, 2);
                        v_paid_orders[v_target] := v_paid_orders[v_target] + 1;
                        if v_first_seq[v_target] is null then
                            v_first_seq[v_target] := v_seq;
                            v_first_amt[v_target] := v_alloc;
                        elsif v_first_seq[v_target] = v_seq then
                            v_first_amt[v_target] := round(v_first_amt[v_target] + v_alloc, 2);
                        end if;
                        v_rem := 0;
                    else
                        v_alloc := round(v_needed, 2);
                        v_paid_sales[v_target] := round(v_paid_sales[v_target] + v_alloc, 2);
                        v_paid_orders[v_target] := v_paid_orders[v_target] + 1;
                        if v_first_seq[v_target] is null then
                            v_first_seq[v_target] := v_seq;
                            v_first_amt[v_target] := v_alloc;
                        elsif v_first_seq[v_target] = v_seq then
                            v_first_amt[v_target] := round(v_first_amt[v_target] + v_alloc, 2);
                        end if;
                        v_recovered[v_target] := true;
                        v_recovered_ts[v_target] := v_ev.ev_ts;
                        v_completed_seq[v_target] := v_seq;
                        v_rem := round(v_rem - v_alloc, 2);
                    end if;
                else
                    v_target := v_avail;
                    v_alloc := round(v_rem, 2);
                    v_paid_sales[v_target] := round(v_paid_sales[v_target] + v_alloc, 2);
                    v_paid_orders[v_target] := v_paid_orders[v_target] + 1;
                    if v_first_seq[v_target] is null then
                        v_first_seq[v_target] := v_seq;
                        v_first_amt[v_target] := v_alloc;
                    elsif v_first_seq[v_target] = v_seq then
                        v_first_amt[v_target] := round(v_first_amt[v_target] + v_alloc, 2);
                    end if;
                    v_rem := 0;
                end if;
            end loop;
        end if;
    end loop;

    for v_i in 1..v_n loop
        v_window_end_ms := case when v_i < v_n then v_ts[v_i + 1] - 1 else null end;
        select
            coalesce(sum(t.total_amount), 0)::numeric,
            count(*)::integer
        into v_tmp_utang_amt, v_tmp_utang_cnt
        from public.transactions t
        where t.status = 'UNPAID'
          and t."timestamp" >= v_ts[v_i]
          and (v_window_end_ms is null or t."timestamp" <= v_window_end_ms);
        v_utang_amt[v_i] := v_tmp_utang_amt;
        v_utang_cnt[v_i] := v_tmp_utang_cnt;
    end loop;

    v_active_idx := null;
    for v_i in 1..v_n loop
        if not v_recovered[v_i] then
            v_active_idx := v_i;
            exit;
        end if;
    end loop;
    if v_active_idx is null then
        v_active_idx := v_n;
    end if;

    for v_i in reverse v_n..1 loop
        v_window_end_ms := case when v_i < v_n then v_ts[v_i + 1] - 1 else null end;
        v_batch_total_cost := round(v_purchase[v_i] + v_emp_cost[v_i] + v_overhead_cost[v_i], 2);
        v_batch_net := round(v_paid_sales[v_i] - v_batch_total_cost, 2);
        v_batch_rem := greatest(0::numeric, round(v_batch_total_cost - v_paid_sales[v_i], 2));
        v_batch_rate := case
            when v_batch_total_cost > 0 then round((v_paid_sales[v_i] / v_batch_total_cost) * 100.0, 1)
            else 100.0
        end;
        v_batch_proj_bal := round(v_paid_sales[v_i] + v_utang_amt[v_i] - v_batch_total_cost, 2);
        v_batch_proj_rate := case
            when v_batch_total_cost > 0 then round(((v_paid_sales[v_i] + v_utang_amt[v_i]) / v_batch_total_cost) * 100.0, 1)
            else 100.0
        end;

        v_batch_is_active := (v_i = v_active_idx);
        v_batch_is_queued := (v_i > v_active_idx and v_paid_sales[v_i] = 0);

        v_batch_start_day := (to_timestamp(v_ts[v_i]::double precision / 1000.0) at time zone 'Asia/Manila')::date;
        v_batch_days_elapsed := greatest(1, (v_today_day - v_batch_start_day) + 1);

        if v_window_end_ms is not null then
            v_batch_end_day := (to_timestamp(v_window_end_ms::double precision / 1000.0) at time zone 'Asia/Manila')::date;
            v_batch_days_covered := greatest(1, (v_batch_end_day - v_batch_start_day) + 1);
        else
            v_batch_days_covered := v_batch_days_elapsed;
        end if;

        if v_recovered[v_i] and v_recovered_ts[v_i] is not null then
            v_batch_rec_day := (to_timestamp(v_recovered_ts[v_i]::double precision / 1000.0) at time zone 'Asia/Manila')::date;
            v_batch_days_to_be := greatest(1, (v_batch_rec_day - v_batch_start_day) + 1);
            v_sum_days_to_be := v_sum_days_to_be + v_batch_days_to_be;
            v_count_days_to_be := v_count_days_to_be + 1;
            if v_fastest_days is null or v_batch_days_to_be < v_fastest_days then
                v_fastest_days := v_batch_days_to_be;
            end if;
        else
            v_batch_days_to_be := null;
        end if;

        v_batch_is_stale := (
            v_i = v_n
            and v_recovered[v_i]
            and v_batch_days_elapsed > 30
        );

        if v_batch_is_queued then
            v_batch_status := 'QUEUED';
            v_queued_count := v_queued_count + 1;
        elsif v_batch_net > 0 then
            v_batch_status := 'PROFITING';
            v_recovered_count := v_recovered_count + 1;
        elsif v_batch_net = 0 then
            v_batch_status := 'BREAKEVEN';
            v_recovered_count := v_recovered_count + 1;
        elsif v_batch_is_active then
            v_batch_status := 'RECOVERING';
            v_recovering_count := v_recovering_count + 1;
        else
            v_batch_status := 'DEFICIT';
        end if;

        if v_batch_is_active and v_batch_rem > 0 and v_avg_daily_net_cash_in > 0 then
            v_batch_est_days := ceil(v_batch_rem / v_avg_daily_net_cash_in)::integer;
            v_batch_est_ms := (extract(epoch from (((v_today_day + v_batch_est_days)::timestamp) at time zone 'Asia/Manila')) * 1000)::bigint;
        else
            v_batch_est_days := null;
            v_batch_est_ms := null;
        end if;

        v_total_net_profit := round(v_total_net_profit + v_batch_net, 2);
        if v_batch_rem > 0 then
            v_total_remaining_all := round(v_total_remaining_all + v_batch_rem, 2);
        end if;

        v_batch_json := jsonb_build_object(
            'id', v_ids[v_i],
            'title', v_titles[v_i],
            'supplier', v_suppliers[v_i],
            'note', v_notes[v_i],
            'receipt_path', v_receipts[v_i],
            'timestamp', v_ts[v_i],
            'window_end_ms', v_window_end_ms,
            'purchase_amount', round(v_purchase[v_i], 2),
            'employee_cash_outs', round(v_emp_cost[v_i], 2),
            'overhead_expenses', round(v_overhead_cost[v_i], 2),
            'total_cost', v_batch_total_cost,
            'paid_sales', round(v_paid_sales[v_i], 2),
            'paid_orders', v_paid_orders[v_i],
            'pending_utang_amount', round(v_utang_amt[v_i], 2),
            'pending_utang_count', v_utang_cnt[v_i],
            'net_balance', v_batch_net,
            'remaining_to_breakeven', v_batch_rem,
            'recovery_rate', v_batch_rate,
            'projected_with_utang_balance', v_batch_proj_bal,
            'projected_recovery_rate', v_batch_proj_rate,
            'status', v_batch_status,
            'is_active', v_batch_is_active,
            'is_queued', v_batch_is_queued,
            'is_stale', v_batch_is_stale,
            'recovered_timestamp', v_recovered_ts[v_i],
            'days_elapsed', v_batch_days_elapsed,
            'days_covered', v_batch_days_covered,
            'days_to_breakeven', v_batch_days_to_be,
            'estimated_days_remaining', v_batch_est_days,
            'estimated_breakeven_ms', v_batch_est_ms
        );

        v_batches := v_batches || jsonb_build_array(v_batch_json);
        if v_batch_is_active then
            v_active_batch := v_batch_json;
        end if;
    end loop;

    if v_count_days_to_be > 0 then
        v_avg_days_to_be := round(v_sum_days_to_be / v_count_days_to_be, 1);
    end if;

    if v_total_remaining_all > 0 and v_avg_daily_net_cash_in > 0 then
        v_est_days_all := ceil(v_total_remaining_all / v_avg_daily_net_cash_in)::integer;
    end if;

    -- Supplier summary rollup across all RESTOCK batches
    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'supplier', s.supplier_name,
                'order_count', s.order_count,
                'total_spent', round(s.total_spent, 2),
                'recovered_count', s.recovered_count,
                'avg_days_to_breakeven', s.avg_days_to_be,
                'total_net_profit', round(s.total_net_profit, 2)
            )
            order by s.total_spent desc, s.supplier_name asc
        ),
        '[]'::jsonb
    )
    into v_supplier_summary
    from (
        select
            coalesce(nullif(btrim(b->>'supplier'), ''), 'Unspecified supplier') as supplier_name,
            count(*)::integer as order_count,
            sum((b->>'purchase_amount')::numeric) as total_spent,
            count(*) filter (where (b->>'status') in ('PROFITING', 'BREAKEVEN'))::integer as recovered_count,
            round(avg((b->>'days_to_breakeven')::numeric) filter (where b->>'days_to_breakeven' is not null), 1) as avg_days_to_be,
            sum((b->>'net_balance')::numeric) as total_net_profit
        from jsonb_array_elements(v_batches) b
        group by 1
    ) s;

    -- Active batch cumulative curve
    v_active_start_ms := v_ts[v_active_idx];
    v_active_start_day := (to_timestamp(v_active_start_ms::double precision / 1000.0) at time zone 'Asia/Manila')::date;
    v_active_prev_done_seq := case when v_active_idx > 1 then coalesce(v_completed_seq[v_active_idx - 1], 0) else 0 end;
    v_active_first_seq := v_first_seq[v_active_idx];
    v_active_first_amt := v_first_amt[v_active_idx];

    if (v_today_day - v_active_start_day) > 90 then
        v_curve_granularity := 'week';
    else
        v_curve_granularity := 'day';
    end if;

    with sequenced_events as (
        select
            row_number() over (order by ev_ts asc, ev_prio asc, ev_id asc) as seq,
            ev_ts,
            ev_kind,
            ev_amount
        from (
            select
                c."timestamp" as ev_ts,
                1 as ev_prio,
                c.id as ev_id,
                'WAGE'::text as ev_kind,
                c.amount::numeric as ev_amount
            from public.cash_outs c
            where v_include_ops
              and c.amount > 0
              and c."timestamp" >= v_ts[1]

            union all

            select
                o."timestamp" as ev_ts,
                2 as ev_prio,
                o.id as ev_id,
                'OVERHEAD'::text as ev_kind,
                o.amount::numeric as ev_amount
            from public.operational_expenses o
            where v_include_ops
              and o.category <> 'RESTOCK'
              and o.amount > 0
              and o."timestamp" >= v_ts[1]

            union all

            select
                coalesce(t.settled_timestamp, t."timestamp") as ev_ts,
                3 as ev_prio,
                t.id as ev_id,
                'SALE'::text as ev_kind,
                t.total_amount::numeric as ev_amount
            from public.transactions t
            where t.status = 'PAID'
              and t.total_amount > 0
              and coalesce(t.settled_timestamp, t."timestamp") >= v_ts[1]
        ) raw_ev
    ),
    active_events as (
        select
            date_trunc(
                v_curve_granularity,
                to_timestamp(se.ev_ts::double precision / 1000.0) at time zone 'Asia/Manila'
            ) as bucket,
            case
                when se.ev_kind = 'SALE' then
                    case
                        when v_active_first_seq is null then 0::numeric
                        when se.seq = v_active_first_seq then v_active_first_amt
                        when se.seq > v_active_first_seq then se.ev_amount
                        else 0::numeric
                    end
                else 0::numeric
            end as paid_amt,
            case
                when se.ev_kind in ('WAGE', 'OVERHEAD')
                     and se.ev_ts >= v_active_start_ms
                     and se.seq > v_active_prev_done_seq
                then se.ev_amount
                else 0::numeric
            end as op_cost_amt
        from sequenced_events se
    ),
    active_utang as (
        select
            date_trunc(
                v_curve_granularity,
                to_timestamp(t."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila'
            ) as bucket,
            sum(t.total_amount)::numeric as unpaid_amt
        from public.transactions t
        where t.status = 'UNPAID'
          and t."timestamp" >= v_active_start_ms
          and (v_active_idx = v_n or t."timestamp" < v_ts[v_active_idx + 1])
        group by 1
    ),
    buckets as (
        select generate_series(
            date_trunc(v_curve_granularity, v_active_start_day::timestamp),
            date_trunc(v_curve_granularity, greatest(v_today_day, v_active_start_day)::timestamp),
            case when v_curve_granularity = 'week' then interval '7 days' else interval '1 day' end
        ) as bucket
    ),
    ev_agg as (
        select
            bucket,
            coalesce(sum(paid_amt), 0)::numeric as paid_amt,
            coalesce(sum(op_cost_amt), 0)::numeric as op_cost_amt
        from active_events
        group by bucket
    ),
    daily as (
        select
            b.bucket,
            coalesce(ea.paid_amt, 0)::numeric as daily_paid_sales,
            coalesce(ea.op_cost_amt, 0)::numeric as daily_operating_cost,
            coalesce(au.unpaid_amt, 0)::numeric as daily_unpaid_sales,
            sum(coalesce(ea.paid_amt, 0)) over (order by b.bucket asc)::numeric as cum_paid,
            (v_purchase[v_active_idx] + sum(coalesce(ea.op_cost_amt, 0)) over (order by b.bucket asc))::numeric as cum_target,
            sum(coalesce(au.unpaid_amt, 0)) over (order by b.bucket asc)::numeric as cum_utang
        from buckets b
        left join ev_agg ea on ea.bucket = b.bucket
        left join active_utang au on au.bucket = b.bucket
    )
    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'bucket_start_ms', (extract(epoch from (d.bucket at time zone 'Asia/Manila')) * 1000)::bigint,
                'daily_paid_sales', round(d.daily_paid_sales, 2),
                'daily_operating_cost', round(d.daily_operating_cost, 2),
                'daily_unpaid_sales', round(d.daily_unpaid_sales, 2),
                'cumulative_paid_sales', round(d.cum_paid, 2),
                'cumulative_target_cost', round(d.cum_target, 2),
                'cumulative_net', round(d.cum_paid - d.cum_target, 2),
                'cumulative_projected_with_utang', round(d.cum_paid + d.cum_utang, 2)
            )
            order by d.bucket asc
        ),
        '[]'::jsonb
    )
    into v_active_curve
    from daily d;

    return jsonb_build_object(
        'as_of_ms', v_now_ms,
        'summary', jsonb_build_object(
            'include_operating_costs', v_include_ops,
            'total_batches', v_n,
            'recovered_batches', v_recovered_count,
            'recovering_batches', v_recovering_count,
            'queued_batches', v_queued_count,
            'total_restock_spent', round(v_total_restock_spent, 2),
            'total_overhead_spent', round(v_total_overhead_spent, 2),
            'total_net_profit', v_total_net_profit,
            'total_remaining_all_batches', v_total_remaining_all,
            'avg_days_to_breakeven', v_avg_days_to_be,
            'fastest_days_to_breakeven', v_fastest_days,
            'avg_daily_paid_sales', v_avg_daily_paid_sales,
            'avg_daily_operating_cost', v_avg_daily_operating_cost,
            'avg_daily_net_cash_in', v_avg_daily_net_cash_in,
            'pace_window_days', v_pace_days,
            'estimated_days_all_batches', v_est_days_all,
            'all_outstanding_utang_total', round(v_all_utang_total, 2),
            'all_outstanding_utang_count', v_all_utang_count
        ),
        'active_batch', v_active_batch,
        'active_curve_granularity', v_curve_granularity,
        'active_curve', v_active_curve,
        'batches', v_batches,
        'supplier_summary', v_supplier_summary
    );
end;
$$;

-- ── 4. On-demand exact FIFO curve for ANY restock batch ─────────────────────
create or replace function public.owner_batch_curve(
    p_batch_id integer,
    p_include_operating_costs boolean default true
)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_include_ops boolean := coalesce(p_include_operating_costs, true);
    v_today_day date := (now() at time zone 'Asia/Manila')::date;

    v_ids integer[] := array[]::integer[];
    v_ts bigint[] := array[]::bigint[];
    v_purchase numeric[] := array[]::numeric[];
    v_emp_cost numeric[] := array[]::numeric[];
    v_overhead_cost numeric[] := array[]::numeric[];
    v_paid_sales numeric[] := array[]::numeric[];
    v_recovered boolean[] := array[]::boolean[];
    v_recovered_ts bigint[] := array[]::bigint[];

    v_ev_ts bigint[] := array[]::bigint[];
    v_ev_kind text[] := array[]::text[];
    v_ev_amt numeric[] := array[]::numeric[];

    v_n integer := 0;
    v_target_idx integer := null;
    v_rec record;
    v_ev record;
    v_avail integer := 0;
    v_target integer;
    v_rem numeric;
    v_needed numeric;
    v_alloc numeric;
    v_total_cost_k numeric;
    v_k integer;

    v_start_day date;
    v_end_day date;
    v_granularity text := 'day';
    v_window_end_ms bigint;
    v_curve jsonb := '[]'::jsonb;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    for v_rec in
        select o.id, o."timestamp", o.amount::numeric as amount
        from public.operational_expenses o
        where o.category = 'RESTOCK'
        order by o."timestamp" asc, o.id asc
    loop
        v_n := v_n + 1;
        v_ids := array_append(v_ids, v_rec.id);
        v_ts := array_append(v_ts, v_rec."timestamp");
        v_purchase := array_append(v_purchase, v_rec.amount);
        v_emp_cost := array_append(v_emp_cost, 0::numeric);
        v_overhead_cost := array_append(v_overhead_cost, 0::numeric);
        v_paid_sales := array_append(v_paid_sales, 0::numeric);
        v_recovered := array_append(v_recovered, false);
        v_recovered_ts := array_append(v_recovered_ts, null::bigint);
        if v_rec.id = p_batch_id then
            v_target_idx := v_n;
        end if;
    end loop;

    if v_target_idx is null then
        return jsonb_build_object(
            'batch_id', p_batch_id,
            'granularity', 'day',
            'curve', '[]'::jsonb
        );
    end if;

    for v_ev in
        select ev_ts, ev_prio, ev_id, ev_kind, ev_amount
        from (
            select c."timestamp" as ev_ts, 1 as ev_prio, c.id as ev_id, 'WAGE'::text as ev_kind, c.amount::numeric as ev_amount
            from public.cash_outs c
            where v_include_ops and c.amount > 0 and c."timestamp" >= v_ts[1]
            union all
            select o."timestamp" as ev_ts, 2 as ev_prio, o.id as ev_id, 'OVERHEAD'::text as ev_kind, o.amount::numeric as ev_amount
            from public.operational_expenses o
            where v_include_ops and o.category <> 'RESTOCK' and o.amount > 0 and o."timestamp" >= v_ts[1]
            union all
            select coalesce(t.settled_timestamp, t."timestamp") as ev_ts, 3 as ev_prio, t.id as ev_id, 'SALE'::text as ev_kind, t.total_amount::numeric as ev_amount
            from public.transactions t
            where t.status = 'PAID' and t.total_amount > 0 and coalesce(t.settled_timestamp, t."timestamp") >= v_ts[1]
        ) events
        order by ev_ts asc, ev_prio asc, ev_id asc
    loop
        while v_avail < v_n and v_ts[v_avail + 1] <= v_ev.ev_ts loop
            v_avail := v_avail + 1;
        end loop;

        if v_avail = 0 then
            continue;
        end if;

        if v_ev.ev_kind in ('WAGE', 'OVERHEAD') then
            v_target := null;
            for v_k in 1..v_avail loop
                if not v_recovered[v_k] then
                    v_target := v_k;
                    exit;
                end if;
            end loop;
            if v_target is null then
                v_target := v_avail;
            end if;

            if v_ev.ev_kind = 'WAGE' then
                v_emp_cost[v_target] := round(v_emp_cost[v_target] + v_ev.ev_amount, 2);
            else
                v_overhead_cost[v_target] := round(v_overhead_cost[v_target] + v_ev.ev_amount, 2);
            end if;

            if v_target = v_target_idx then
                v_ev_ts := array_append(v_ev_ts, v_ev.ev_ts);
                v_ev_kind := array_append(v_ev_kind, 'OP_COST');
                v_ev_amt := array_append(v_ev_amt, round(v_ev.ev_amount, 2));
            end if;

            v_total_cost_k := round(v_purchase[v_target] + v_emp_cost[v_target] + v_overhead_cost[v_target], 2);
            if v_paid_sales[v_target] < v_total_cost_k then
                v_recovered[v_target] := false;
                v_recovered_ts[v_target] := null;
            end if;
        else
            v_rem := v_ev.ev_amount;
            while v_rem > 0.0001 loop
                v_target := null;
                for v_k in 1..v_avail loop
                    if not v_recovered[v_k] then
                        v_target := v_k;
                        exit;
                    end if;
                end loop;

                if v_target is not null then
                    v_total_cost_k := round(v_purchase[v_target] + v_emp_cost[v_target] + v_overhead_cost[v_target], 2);
                    v_needed := greatest(0::numeric, round(v_total_cost_k - v_paid_sales[v_target], 2));
                    if v_needed <= 0.0001 then
                        v_recovered[v_target] := true;
                        v_recovered_ts[v_target] := v_ev.ev_ts;
                        continue;
                    end if;

                    v_alloc := case when v_rem < v_needed then round(v_rem, 2) else round(v_needed, 2) end;
                    v_paid_sales[v_target] := round(v_paid_sales[v_target] + v_alloc, 2);
                    if v_target = v_target_idx then
                        v_ev_ts := array_append(v_ev_ts, v_ev.ev_ts);
                        v_ev_kind := array_append(v_ev_kind, 'SALE');
                        v_ev_amt := array_append(v_ev_amt, v_alloc);
                    end if;
                    if v_rem >= v_needed then
                        v_recovered[v_target] := true;
                        v_recovered_ts[v_target] := v_ev.ev_ts;
                    end if;
                    v_rem := round(v_rem - v_alloc, 2);
                else
                    v_target := v_avail;
                    v_alloc := round(v_rem, 2);
                    v_paid_sales[v_target] := round(v_paid_sales[v_target] + v_alloc, 2);
                    if v_target = v_target_idx then
                        v_ev_ts := array_append(v_ev_ts, v_ev.ev_ts);
                        v_ev_kind := array_append(v_ev_kind, 'SALE');
                        v_ev_amt := array_append(v_ev_amt, v_alloc);
                    end if;
                    v_rem := 0;
                end if;
            end loop;
        end if;
    end loop;

    v_window_end_ms := case when v_target_idx < v_n then v_ts[v_target_idx + 1] - 1 else null end;
    v_start_day := (to_timestamp(v_ts[v_target_idx]::double precision / 1000.0) at time zone 'Asia/Manila')::date;
    if v_window_end_ms is not null then
        v_end_day := (to_timestamp(v_window_end_ms::double precision / 1000.0) at time zone 'Asia/Manila')::date;
    else
        v_end_day := greatest(v_today_day, v_start_day);
    end if;
    if v_recovered_ts[v_target_idx] is not null then
        v_end_day := greatest(
            v_end_day,
            (to_timestamp(v_recovered_ts[v_target_idx]::double precision / 1000.0) at time zone 'Asia/Manila')::date
        );
    end if;
    v_end_day := greatest(v_end_day, v_start_day);

    if (v_end_day - v_start_day) > 90 then
        v_granularity := 'week';
    else
        v_granularity := 'day';
    end if;

    with batch_ev as (
        select
            date_trunc(
                v_granularity,
                to_timestamp(u.ev_ts::double precision / 1000.0) at time zone 'Asia/Manila'
            ) as bucket,
            coalesce(sum(u.ev_amt) filter (where u.ev_kind = 'SALE'), 0)::numeric as paid_amt,
            coalesce(sum(u.ev_amt) filter (where u.ev_kind = 'OP_COST'), 0)::numeric as op_cost_amt
        from unnest(v_ev_ts, v_ev_kind, v_ev_amt) as u(ev_ts, ev_kind, ev_amt)
        group by 1
    ),
    batch_utang as (
        select
            date_trunc(
                v_granularity,
                to_timestamp(t."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila'
            ) as bucket,
            sum(t.total_amount)::numeric as unpaid_amt
        from public.transactions t
        where t.status = 'UNPAID'
          and t."timestamp" >= v_ts[v_target_idx]
          and (v_window_end_ms is null or t."timestamp" <= v_window_end_ms)
        group by 1
    ),
    buckets as (
        select generate_series(
            date_trunc(v_granularity, v_start_day::timestamp),
            date_trunc(v_granularity, v_end_day::timestamp),
            case when v_granularity = 'week' then interval '7 days' else interval '1 day' end
        ) as bucket
    ),
    daily as (
        select
            b.bucket,
            coalesce(be.paid_amt, 0)::numeric as daily_paid_sales,
            coalesce(be.op_cost_amt, 0)::numeric as daily_operating_cost,
            coalesce(bu.unpaid_amt, 0)::numeric as daily_unpaid_sales,
            sum(coalesce(be.paid_amt, 0)) over (order by b.bucket asc)::numeric as cum_paid,
            (v_purchase[v_target_idx] + sum(coalesce(be.op_cost_amt, 0)) over (order by b.bucket asc))::numeric as cum_target,
            sum(coalesce(bu.unpaid_amt, 0)) over (order by b.bucket asc)::numeric as cum_utang
        from buckets b
        left join batch_ev be on be.bucket = b.bucket
        left join batch_utang bu on bu.bucket = b.bucket
    )
    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'bucket_start_ms', (extract(epoch from (d.bucket at time zone 'Asia/Manila')) * 1000)::bigint,
                'daily_paid_sales', round(d.daily_paid_sales, 2),
                'daily_operating_cost', round(d.daily_operating_cost, 2),
                'daily_unpaid_sales', round(d.daily_unpaid_sales, 2),
                'cumulative_paid_sales', round(d.cum_paid, 2),
                'cumulative_target_cost', round(d.cum_target, 2),
                'cumulative_net', round(d.cum_paid - d.cum_target, 2),
                'cumulative_projected_with_utang', round(d.cum_paid + d.cum_utang, 2)
            )
            order by d.bucket asc
        ),
        '[]'::jsonb
    )
    into v_curve
    from daily d;

    return jsonb_build_object(
        'batch_id', p_batch_id,
        'granularity', v_granularity,
        'curve', v_curve
    );
end;
$$;

-- ── 5. Include receipt_path in Daily P&L itemized expenses ──────────────────
create or replace function public.owner_daily_pnl(
    p_start_ms bigint,
    p_end_ms bigint
)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_summary jsonb;
    v_days jsonb;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;
    if p_start_ms is null
        or p_end_ms is null
        or p_start_ms < 0
        or p_end_ms < p_start_ms then
        raise exception 'invalid_date_range';
    end if;

    with tx_by_sale_day as (
        select
            (to_timestamp(t."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila')::date as day_date,
            coalesce(sum(t.total_amount) filter (where t.status <> 'VOIDED'), 0)::numeric as total_sales,
            coalesce(sum(t.total_amount) filter (where t.status = 'PAID'), 0)::numeric as paid_sales,
            coalesce(sum(t.total_amount) filter (where t.status = 'UNPAID'), 0)::numeric as unpaid_sales,
            count(*) filter (where t.status <> 'VOIDED')::integer as order_count
        from public.transactions t
        where t."timestamp" between p_start_ms and p_end_ms
        group by 1
    ),
    tx_by_cash_day as (
        select
            (to_timestamp(coalesce(t.settled_timestamp, t."timestamp")::double precision / 1000.0) at time zone 'Asia/Manila')::date as day_date,
            coalesce(sum(t.total_amount), 0)::numeric as cash_collected
        from public.transactions t
        where t.status = 'PAID'
          and coalesce(t.settled_timestamp, t."timestamp") between p_start_ms and p_end_ms
        group by 1
    ),
    exp_by_day as (
        select
            (to_timestamp(o."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila')::date as day_date,
            coalesce(sum(o.amount) filter (where o.category = 'RESTOCK'), 0)::numeric as restock_expenses,
            coalesce(sum(o.amount) filter (where o.category <> 'RESTOCK'), 0)::numeric as overhead_expenses,
            coalesce(sum(o.amount), 0)::numeric as store_expenses,
            jsonb_agg(
                jsonb_build_object(
                    'id', o.id,
                    'title', o.title,
                    'category', o.category,
                    'supplier', o.supplier,
                    'receipt_path', o.receipt_path,
                    'amount', o.amount,
                    'note', o.note,
                    'timestamp', o."timestamp"
                )
                order by o."timestamp" desc, o.id desc
            ) as store_expense_items
        from public.operational_expenses o
        where o."timestamp" between p_start_ms and p_end_ms
        group by 1
    ),
    cash_by_day as (
        select
            (to_timestamp(c."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila')::date as day_date,
            coalesce(sum(c.amount), 0)::numeric as employee_cash_outs,
            jsonb_agg(
                jsonb_build_object(
                    'id', c.id,
                    'cashier_name', c.cashier_name,
                    'amount', c.amount,
                    'note', c.note,
                    'timestamp', c."timestamp"
                )
                order by c."timestamp" desc, c.id desc
            ) as cash_out_items
        from public.cash_outs c
        where c."timestamp" between p_start_ms and p_end_ms
        group by 1
    ),
    all_days as (
        select day_date from tx_by_sale_day
        union
        select day_date from tx_by_cash_day
        union
        select day_date from exp_by_day
        union
        select day_date from cash_by_day
    ),
    combined as (
        select
            d.day_date,
            to_char(d.day_date, 'YYYY-MM-DD') as date_key,
            (extract(epoch from (d.day_date::timestamp at time zone 'Asia/Manila')) * 1000)::bigint as day_start_ms,
            coalesce(ts.total_sales, 0)::numeric as total_sales,
            coalesce(ts.paid_sales, 0)::numeric as paid_sales,
            coalesce(ts.unpaid_sales, 0)::numeric as unpaid_sales,
            coalesce(tc.cash_collected, 0)::numeric as cash_collected,
            coalesce(ts.order_count, 0)::integer as order_count,
            coalesce(ex.restock_expenses, 0)::numeric as restock_expenses,
            coalesce(ex.overhead_expenses, 0)::numeric as overhead_expenses,
            coalesce(ex.store_expenses, 0)::numeric as store_expenses,
            coalesce(ca.employee_cash_outs, 0)::numeric as employee_cash_outs,
            (coalesce(ex.store_expenses, 0) + coalesce(ca.employee_cash_outs, 0))::numeric as total_expenses,
            coalesce(ex.store_expense_items, '[]'::jsonb) as store_expense_items,
            coalesce(ca.cash_out_items, '[]'::jsonb) as cash_out_items
        from all_days d
        left join tx_by_sale_day ts on ts.day_date = d.day_date
        left join tx_by_cash_day tc on tc.day_date = d.day_date
        left join exp_by_day ex on ex.day_date = d.day_date
        left join cash_by_day ca on ca.day_date = d.day_date
    ),
    with_running as (
        select
            c.*,
            round(c.total_sales - c.total_expenses, 2) as daily_net,
            round(c.cash_collected - c.total_expenses, 2) as daily_cash_net,
            round(sum(c.total_sales - c.total_expenses) over (order by c.day_date asc), 2) as running_cumulative_net,
            round(sum(c.cash_collected - c.total_expenses) over (order by c.day_date asc), 2) as running_cumulative_cash_net
        from combined c
    )
    select
        jsonb_build_object(
            'total_sales', coalesce(sum(w.total_sales), 0)::numeric,
            'paid_sales', coalesce(sum(w.paid_sales), 0)::numeric,
            'unpaid_sales', coalesce(sum(w.unpaid_sales), 0)::numeric,
            'cash_collected', coalesce(sum(w.cash_collected), 0)::numeric,
            'order_count', coalesce(sum(w.order_count), 0)::integer,
            'restock_expenses', coalesce(sum(w.restock_expenses), 0)::numeric,
            'overhead_expenses', coalesce(sum(w.overhead_expenses), 0)::numeric,
            'store_expenses', coalesce(sum(w.store_expenses), 0)::numeric,
            'employee_cash_outs', coalesce(sum(w.employee_cash_outs), 0)::numeric,
            'total_expenses', coalesce(sum(w.total_expenses), 0)::numeric,
            'net_operating', round(coalesce(sum(w.total_sales), 0) - coalesce(sum(w.total_expenses), 0), 2),
            'net_cash', round(coalesce(sum(w.cash_collected), 0) - coalesce(sum(w.total_expenses), 0), 2),
            'cash_recovery_rate', case
                when coalesce(sum(w.total_expenses), 0) > 0 then
                    round((coalesce(sum(w.cash_collected), 0) / sum(w.total_expenses)) * 100.0, 1)
                else 100.0
            end,
            'days_count', count(*)::integer
        ),
        coalesce(
            jsonb_agg(
                jsonb_build_object(
                    'date_key', w.date_key,
                    'day_start_ms', w.day_start_ms,
                    'total_sales', round(w.total_sales, 2),
                    'paid_sales', round(w.paid_sales, 2),
                    'unpaid_sales', round(w.unpaid_sales, 2),
                    'cash_collected', round(w.cash_collected, 2),
                    'order_count', w.order_count,
                    'restock_expenses', round(w.restock_expenses, 2),
                    'overhead_expenses', round(w.overhead_expenses, 2),
                    'store_expenses', round(w.store_expenses, 2),
                    'employee_cash_outs', round(w.employee_cash_outs, 2),
                    'total_expenses', round(w.total_expenses, 2),
                    'daily_net', w.daily_net,
                    'daily_cash_net', w.daily_cash_net,
                    'running_cumulative_net', w.running_cumulative_net,
                    'running_cumulative_cash_net', w.running_cumulative_cash_net,
                    'store_expense_items', w.store_expense_items,
                    'cash_out_items', w.cash_out_items
                )
                order by w.day_date desc
            ),
            '[]'::jsonb
        )
    into v_summary, v_days
    from with_running w;

    return jsonb_build_object(
        'range', jsonb_build_object(
            'start_ms', p_start_ms,
            'end_ms', p_end_ms,
            'timezone', 'Asia/Manila'
        ),
        'summary', v_summary,
        'days', v_days
    );
end;
$$;

-- ── Function privileges ─────────────────────────────────────────────────────
revoke all on function public.owner_expense_recovery(boolean) from public, anon;
revoke all on function public.owner_batch_curve(integer, boolean) from public, anon;
revoke all on function public.owner_daily_pnl(bigint, bigint) from public, anon;

grant execute on function public.owner_expense_recovery(boolean) to authenticated;
grant execute on function public.owner_batch_curve(integer, boolean) to authenticated;
grant execute on function public.owner_daily_pnl(bigint, bigint) to authenticated;

notify pgrst, 'reload schema';
