-- AlynPOS — Bulk Inventory Stock Actions (Restock / Set / Make Untracked)
-- =============================================================================
-- Additive, backwards-compatible migration (no table or data schema changes).
-- Adds:
--   public.bulk_update_product_stock(p_product_ids, p_mode, p_amount) -> integer
--
-- Modes:
--   'ADD'     — Atomically adds p_amount (> 0) to each selected product's live
--               supply_count (untracked items start at p_amount). Safe under
--               concurrent POS sales; never deletes/recreates variations.
--   'SET'     — Sets supply_count = p_amount (>= 0) on all selected products.
--   'UNTRACK' — Sets supply_count = null on all selected products so POS no
--               longer tracks, deducts, or blocks them for stock.
--
-- Security:
--   * Admin-only (re-checks public.is_admin(); raises 42501 otherwise).
--   * Revoked from PUBLIC and anon; granted only to authenticated & service_role.
-- =============================================================================

create or replace function public.bulk_update_product_stock(
    p_product_ids integer[],
    p_mode text,
    p_amount double precision default null
)
returns integer
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_mode text := upper(btrim(coalesce(p_mode, '')));
    v_updated integer := 0;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    if p_product_ids is null or coalesce(array_length(p_product_ids, 1), 0) = 0 then
        raise exception 'product_ids_required';
    end if;

    if v_mode not in ('ADD', 'SET', 'UNTRACK') then
        raise exception 'invalid_bulk_stock_mode';
    end if;

    if v_mode = 'ADD' then
        if p_amount is null
           or p_amount = 'NaN'::double precision
           or p_amount = 'Infinity'::double precision
           or p_amount = '-Infinity'::double precision
           or p_amount <= 0 then
            raise exception 'invalid_restock_amount';
        end if;

        update public.products
        set supply_count = round((coalesce(supply_count, 0) + p_amount)::numeric, 4)::double precision,
            updated_at = now()
        where id = any(p_product_ids);

    elsif v_mode = 'SET' then
        if p_amount is null
           or p_amount = 'NaN'::double precision
           or p_amount = 'Infinity'::double precision
           or p_amount = '-Infinity'::double precision
           or p_amount < 0 then
            raise exception 'invalid_stock_amount';
        end if;

        update public.products
        set supply_count = round(p_amount::numeric, 4)::double precision,
            updated_at = now()
        where id = any(p_product_ids);

    else
        -- UNTRACK
        update public.products
        set supply_count = null,
            updated_at = now()
        where id = any(p_product_ids);
    end if;

    get diagnostics v_updated = row_count;
    return v_updated;
end;
$$;

revoke all on function public.bulk_update_product_stock(integer[], text, double precision) from public, anon;
grant execute on function public.bulk_update_product_stock(integer[], text, double precision) to authenticated, service_role;

notify pgrst, 'reload schema';
