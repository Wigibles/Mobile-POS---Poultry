-- AlynPOS owner web portal — Historical cost snapshots, bulk cost editor & true profit RPC
-- =============================================================================
-- Additive, zero-downtime migration (100% backward-compatible with Android v1.13):
--   * Creates owner-only public.transaction_item_costs to freeze supplier cost
--     at the moment each sale item is recorded (trigger on transaction_items).
--     Strips trailing " (Custom)" from variation_name so cashier custom-price
--     sales still match the variation's supplier price for below-cost detection.
--   * Adds admin-only public.bulk_upsert_variation_costs(p_costs jsonb) for the
--     spreadsheet-style Quick-Fill Supplier Costs editor.
--   * Adds admin-only STABLE read RPC public.owner_profit_report(p_start_ms,
--     p_end_ms, p_min_margin_pct) computing COGS, Gross Profit, Net Profit,
--     Cost Coverage, Top Profit Products, Below-Cost Alerts (incl. custom prices),
--     and profit time series.
-- =============================================================================

-- ── 1. Historical Cost Snapshot table (owner-only) ──────────────────────────
create table if not exists public.transaction_item_costs (
    transaction_item_id integer primary key references public.transaction_items (id) on delete cascade,
    supplier_price      numeric(14, 2) not null check (supplier_price >= 0),
    source              text not null default 'SNAPSHOT' check (source in ('SNAPSHOT', 'BACKFILL')),
    captured_at         timestamptz not null default now()
);

alter table public.transaction_item_costs enable row level security;

revoke all on table public.transaction_item_costs from anon, authenticated;
grant select, insert, update, delete on table public.transaction_item_costs to authenticated;
grant all on table public.transaction_item_costs to service_role;

drop policy if exists transaction_item_costs_admin_all on public.transaction_item_costs;
create policy transaction_item_costs_admin_all
    on public.transaction_item_costs for all
    to authenticated
    using (public.is_admin())
    with check (public.is_admin());

-- Trigger: automatically snapshot supplier_price when a sale line item is inserted.
create or replace function public.snapshot_transaction_item_cost()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_base_name text;
    v_cost numeric(14, 2);
begin
    v_base_name := lower(btrim(regexp_replace(coalesce(new.variation_name, ''), '\s*\(custom\)\s*$', '', 'i')));

    select vc.supplier_price
    into v_cost
    from public.variation_costs vc
    where vc.product_id = new.product_id
      and lower(btrim(vc.variation_name)) = v_base_name
    limit 1;

    if v_cost is not null then
        insert into public.transaction_item_costs (transaction_item_id, supplier_price, source, captured_at)
        values (new.id, v_cost, 'SNAPSHOT', now())
        on conflict (transaction_item_id) do nothing;
    end if;

    return new;
end;
$$;

revoke all on function public.snapshot_transaction_item_cost() from public, anon, authenticated;

drop trigger if exists trg_snapshot_transaction_item_cost on public.transaction_items;
create trigger trg_snapshot_transaction_item_cost
    after insert on public.transaction_items
    for each row execute function public.snapshot_transaction_item_cost();

-- ── 2. Bulk upsert/delete variation costs (spreadsheet editor) ──────────────
create or replace function public.bulk_upsert_variation_costs(
    p_costs jsonb
)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_rec record;
    v_saved integer := 0;
    v_deleted integer := 0;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    if p_costs is null or jsonb_typeof(p_costs) <> 'array' then
        raise exception 'invalid_supplier_costs';
    end if;

    for v_rec in
        select
            (x->>'product_id')::integer as product_id,
            btrim(coalesce(x->>'variation_name', '')) as variation_name,
            case
                when x->'supplier_price' is null or jsonb_typeof(x->'supplier_price') = 'null'
                    then null::numeric
                else (x->>'supplier_price')::numeric
            end as supplier_price
        from jsonb_array_elements(p_costs) x
    loop
        if v_rec.product_id is null or v_rec.variation_name = '' then
            raise exception 'invalid_supplier_costs';
        end if;
        if not exists (select 1 from public.products p where p.id = v_rec.product_id) then
            raise exception 'product_not_found';
        end if;

        if v_rec.supplier_price is null then
            delete from public.variation_costs vc
            where vc.product_id = v_rec.product_id
              and lower(btrim(vc.variation_name)) = lower(v_rec.variation_name);
            if found then
                v_deleted := v_deleted + 1;
            end if;
        else
            if v_rec.supplier_price < 0 then
                raise exception 'invalid_supplier_costs';
            end if;
            insert into public.variation_costs (product_id, variation_name, supplier_price, updated_at, updated_by)
            values (v_rec.product_id, v_rec.variation_name, round(v_rec.supplier_price, 2), now(), auth.uid())
            on conflict (product_id, lower(btrim(variation_name)))
            do update set
                variation_name = excluded.variation_name,
                supplier_price = excluded.supplier_price,
                updated_at = now(),
                updated_by = auth.uid();
            v_saved := v_saved + 1;
        end if;
    end loop;

    return jsonb_build_object('saved', v_saved, 'deleted', v_deleted);
end;
$$;

-- ── 3. Owner-only True Profit, Margin & Below-Cost Alert RPC ────────────────
create or replace function public.owner_profit_report(
    p_start_ms bigint,
    p_end_ms bigint,
    p_min_margin_pct numeric default 8
)
returns jsonb
language plpgsql
stable
security definer
set search_path = public, pg_temp
as $$
declare
    v_min_margin numeric := greatest(0, coalesce(p_min_margin_pct, 8));
    v_duration_ms bigint;
    v_granularity text;
    v_step interval;
    v_first_bucket timestamp;
    v_last_bucket timestamp;
    v_summary jsonb;
    v_top_profit jsonb;
    v_below_cost jsonb;
    v_series jsonb;
    v_overhead_expenses numeric := 0;
    v_employee_cash_outs numeric := 0;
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

    v_duration_ms := p_end_ms - p_start_ms;
    if v_duration_ms <= 31::bigint * 86400000 then
        v_granularity := 'day';
    elsif v_duration_ms <= 180::bigint * 86400000 then
        v_granularity := 'week';
    else
        v_granularity := 'month';
    end if;

    v_step := case v_granularity
        when 'day' then interval '1 day'
        when 'week' then interval '7 days'
        else interval '1 month'
    end;

    v_first_bucket := date_trunc(
        v_granularity,
        to_timestamp(p_start_ms::double precision / 1000.0) at time zone 'Asia/Manila'
    );
    v_last_bucket := date_trunc(
        v_granularity,
        to_timestamp(p_end_ms::double precision / 1000.0) at time zone 'Asia/Manila'
    );

    -- Period operating expenses (non-RESTOCK overhead + employee cash-outs)
    select coalesce(sum(o.amount), 0)::numeric
    into v_overhead_expenses
    from public.operational_expenses o
    where o.category <> 'RESTOCK'
      and o."timestamp" between p_start_ms and p_end_ms;

    select coalesce(sum(c.amount), 0)::numeric
    into v_employee_cash_outs
    from public.cash_outs c
    where c."timestamp" between p_start_ms and p_end_ms;

    -- Summary KPIs
    with lines as (
        select
            ti.id,
            ti.transaction_id,
            ti.product_id,
            ti.price::numeric as selling_price,
            ti.quantity::numeric as quantity,
            round((ti.price * ti.quantity)::numeric, 2) as line_revenue,
            (ti.variation_name ilike '% (Custom)') as is_custom_price,
            coalesce(tic.supplier_price, vc.supplier_price)::numeric as unit_cost,
            (tic.supplier_price is not null) as is_snapshot
        from public.transaction_items ti
        join public.transactions t on t.id = ti.transaction_id
        left join public.transaction_item_costs tic on tic.transaction_item_id = ti.id
        left join public.variation_costs vc
            on vc.product_id = ti.product_id
           and lower(btrim(vc.variation_name)) = lower(btrim(regexp_replace(coalesce(ti.variation_name, ''), '\s*\(custom\)\s*$', '', 'i')))
        where t."timestamp" between p_start_ms and p_end_ms
          and t.status in ('PAID', 'UNPAID')
    ),
    agg as (
        select
            coalesce(sum(line_revenue), 0)::numeric as total_revenue,
            coalesce(sum(line_revenue) filter (where unit_cost is not null), 0)::numeric as costed_revenue,
            coalesce(sum(line_revenue) filter (where unit_cost is null), 0)::numeric as uncosted_revenue,
            coalesce(sum(round(unit_cost * quantity, 2)) filter (where unit_cost is not null), 0)::numeric as total_cogs,
            count(*) filter (where unit_cost is not null)::integer as costed_items_count,
            count(*) filter (where unit_cost is null)::integer as uncosted_items_count,
            count(*) filter (where is_snapshot)::integer as snapshot_items_count,
            count(*) filter (where unit_cost is not null and selling_price < unit_cost)::integer as below_cost_count,
            coalesce(sum(round((unit_cost - selling_price) * quantity, 2)) filter (where unit_cost is not null and selling_price < unit_cost), 0)::numeric as below_cost_loss,
            count(*) filter (where unit_cost is not null and is_custom_price and selling_price < unit_cost)::integer as custom_below_cost_count,
            count(*) filter (where unit_cost is not null and selling_price > 0 and ((selling_price - unit_cost) / selling_price * 100.0) < v_min_margin)::integer as low_margin_sales_count
        from lines
    )
    select jsonb_build_object(
        'total_revenue', round(a.total_revenue, 2),
        'costed_revenue', round(a.costed_revenue, 2),
        'uncosted_revenue', round(a.uncosted_revenue, 2),
        'total_cogs', round(a.total_cogs, 2),
        'gross_profit', round(a.costed_revenue - a.total_cogs, 2),
        'gross_margin_pct', case
            when a.costed_revenue > 0 then round(((a.costed_revenue - a.total_cogs) / a.costed_revenue) * 100.0, 1)
            else 0
        end,
        'overhead_expenses', round(v_overhead_expenses, 2),
        'employee_cash_outs', round(v_employee_cash_outs, 2),
        'net_profit', round((a.costed_revenue - a.total_cogs) - v_overhead_expenses - v_employee_cash_outs, 2),
        'net_margin_pct', case
            when a.costed_revenue > 0 then round((((a.costed_revenue - a.total_cogs) - v_overhead_expenses - v_employee_cash_outs) / a.costed_revenue) * 100.0, 1)
            else 0
        end,
        'costed_items_count', a.costed_items_count,
        'uncosted_items_count', a.uncosted_items_count,
        'snapshot_items_count', a.snapshot_items_count,
        'coverage_pct', case
            when a.total_revenue > 0 then round((a.costed_revenue / a.total_revenue) * 100.0, 1)
            else 0
        end,
        'below_cost_count', a.below_cost_count,
        'below_cost_loss', round(a.below_cost_loss, 2),
        'custom_below_cost_count', a.custom_below_cost_count,
        'low_margin_sales_count', a.low_margin_sales_count
    )
    into v_summary
    from agg a;

    -- Top 15 products by gross profit
    with lines as (
        select
            ti.product_id,
            coalesce(p.name, ti.product_name) as product_name,
            coalesce(p.category, 'Uncategorized') as category,
            ti.transaction_id,
            ti.quantity::numeric as quantity,
            round((ti.price * ti.quantity)::numeric, 2) as line_revenue,
            coalesce(tic.supplier_price, vc.supplier_price)::numeric as unit_cost
        from public.transaction_items ti
        join public.transactions t on t.id = ti.transaction_id
        left join public.products p on p.id = ti.product_id
        left join public.transaction_item_costs tic on tic.transaction_item_id = ti.id
        left join public.variation_costs vc
            on vc.product_id = ti.product_id
           and lower(btrim(vc.variation_name)) = lower(btrim(regexp_replace(coalesce(ti.variation_name, ''), '\s*\(custom\)\s*$', '', 'i')))
        where t."timestamp" between p_start_ms and p_end_ms
          and t.status in ('PAID', 'UNPAID')
    ),
    grouped as (
        select
            l.product_id,
            max(l.product_name) as product_name,
            max(l.category) as category,
            round(coalesce(sum(l.line_revenue) filter (where l.unit_cost is not null), 0), 2) as costed_revenue,
            round(coalesce(sum(round(l.unit_cost * l.quantity, 2)) filter (where l.unit_cost is not null), 0), 2) as cost,
            round(coalesce(sum(l.line_revenue), 0), 2) as total_revenue,
            round(sum(l.quantity), 3) as quantity,
            count(distinct l.transaction_id)::integer as orders,
            bool_or(l.unit_cost is null) as has_missing_costs,
            bool_or(l.unit_cost is not null) as has_any_cost
        from lines l
        group by l.product_id
        having bool_or(l.unit_cost is not null)
    ),
    ranked as (
        select
            g.product_id,
            g.product_name,
            g.category,
            g.costed_revenue as revenue,
            g.cost,
            round(g.costed_revenue - g.cost, 2) as gross_profit,
            case
                when g.costed_revenue > 0 then round(((g.costed_revenue - g.cost) / g.costed_revenue) * 100.0, 1)
                else 0
            end as margin_pct,
            g.quantity,
            g.orders,
            g.has_missing_costs
        from grouped g
        order by (g.costed_revenue - g.cost) desc, g.product_name asc
        limit 15
    )
    select coalesce(
        jsonb_agg(to_jsonb(ranked) order by ranked.gross_profit desc, ranked.product_name asc),
        '[]'::jsonb
    )
    into v_top_profit
    from ranked;

    -- Most recent 25 sales sold below supplier cost (especially custom-price overrides)
    with alerts as (
        select
            t.id as transaction_id,
            t."timestamp",
            t.customer_name,
            coalesce(p.name, ti.product_name) as product_name,
            ti.variation_name,
            (ti.variation_name ilike '% (Custom)') as is_custom_price,
            round(ti.price::numeric, 2) as selling_price,
            round(coalesce(tic.supplier_price, vc.supplier_price)::numeric, 2) as supplier_price,
            round(ti.quantity::numeric, 3) as quantity,
            round(((coalesce(tic.supplier_price, vc.supplier_price) - ti.price) * ti.quantity)::numeric, 2) as loss_amount,
            pr.display_name as cashier_name
        from public.transaction_items ti
        join public.transactions t on t.id = ti.transaction_id
        left join public.products p on p.id = ti.product_id
        left join public.profiles pr on pr.id = t.created_by
        left join public.transaction_item_costs tic on tic.transaction_item_id = ti.id
        left join public.variation_costs vc
            on vc.product_id = ti.product_id
           and lower(btrim(vc.variation_name)) = lower(btrim(regexp_replace(coalesce(ti.variation_name, ''), '\s*\(custom\)\s*$', '', 'i')))
        where t."timestamp" between p_start_ms and p_end_ms
          and t.status in ('PAID', 'UNPAID')
          and coalesce(tic.supplier_price, vc.supplier_price) is not null
          and ti.price < coalesce(tic.supplier_price, vc.supplier_price)
        order by t."timestamp" desc, ti.id desc
        limit 25
    )
    select coalesce(jsonb_agg(to_jsonb(alerts) order by alerts."timestamp" desc), '[]'::jsonb)
    into v_below_cost
    from alerts;

    -- Time series buckets
    with buckets as (
        select generate_series(v_first_bucket, v_last_bucket, v_step) as bucket
    ),
    item_agg as (
        select
            date_trunc(
                v_granularity,
                to_timestamp(t."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila'
            ) as bucket,
            coalesce(sum(round((ti.price * ti.quantity)::numeric, 2)), 0)::numeric as costed_revenue,
            coalesce(sum(round((coalesce(tic.supplier_price, vc.supplier_price) * ti.quantity)::numeric, 2)), 0)::numeric as cogs
        from public.transaction_items ti
        join public.transactions t on t.id = ti.transaction_id
        left join public.transaction_item_costs tic on tic.transaction_item_id = ti.id
        left join public.variation_costs vc
            on vc.product_id = ti.product_id
           and lower(btrim(vc.variation_name)) = lower(btrim(regexp_replace(coalesce(ti.variation_name, ''), '\s*\(custom\)\s*$', '', 'i')))
        where t."timestamp" between p_start_ms and p_end_ms
          and t.status in ('PAID', 'UNPAID')
          and coalesce(tic.supplier_price, vc.supplier_price) is not null
        group by 1
    ),
    op_agg as (
        select bucket, sum(amt)::numeric as op_cost
        from (
            select
                date_trunc(v_granularity, to_timestamp(o."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila') as bucket,
                o.amount::numeric as amt
            from public.operational_expenses o
            where o.category <> 'RESTOCK'
              and o."timestamp" between p_start_ms and p_end_ms
            union all
            select
                date_trunc(v_granularity, to_timestamp(c."timestamp"::double precision / 1000.0) at time zone 'Asia/Manila') as bucket,
                c.amount::numeric as amt
            from public.cash_outs c
            where c."timestamp" between p_start_ms and p_end_ms
        ) x
        group by 1
    )
    select coalesce(
        jsonb_agg(
            jsonb_build_object(
                'bucket_start_ms', (extract(epoch from (b.bucket at time zone 'Asia/Manila')) * 1000)::bigint,
                'costed_revenue', round(coalesce(ia.costed_revenue, 0), 2),
                'cogs', round(coalesce(ia.cogs, 0), 2),
                'gross_profit', round(coalesce(ia.costed_revenue, 0) - coalesce(ia.cogs, 0), 2),
                'operating_costs', round(coalesce(oa.op_cost, 0), 2),
                'net_profit', round((coalesce(ia.costed_revenue, 0) - coalesce(ia.cogs, 0)) - coalesce(oa.op_cost, 0), 2)
            )
            order by b.bucket asc
        ),
        '[]'::jsonb
    )
    into v_series
    from buckets b
    left join item_agg ia on ia.bucket = b.bucket
    left join op_agg oa on oa.bucket = b.bucket;

    return jsonb_build_object(
        'range', jsonb_build_object(
            'start_ms', p_start_ms,
            'end_ms', p_end_ms,
            'granularity', v_granularity,
            'min_margin_pct', v_min_margin,
            'timezone', 'Asia/Manila'
        ),
        'summary', v_summary,
        'top_profit_products', v_top_profit,
        'below_cost_sales', v_below_cost,
        'series', v_series
    );
end;
$$;

revoke all on function public.bulk_upsert_variation_costs(jsonb) from public, anon;
revoke all on function public.owner_profit_report(bigint, bigint, numeric) from public, anon;

grant execute on function public.bulk_upsert_variation_costs(jsonb) to authenticated;
grant execute on function public.owner_profit_report(bigint, bigint, numeric) to authenticated;

notify pgrst, 'reload schema';
