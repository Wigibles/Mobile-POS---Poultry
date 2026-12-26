-- AlynPOS — Product Image Automation Helper RPC
-- =============================================================================
-- Additive, zero-downtime migration (100% backward-compatible with Android v1.13):
--   * Adds admin-only public.update_product_image(p_product_id, p_image_uri)
--     so the Owner Web Portal's Image Studio and external-image mirror can
--     update ONLY image_uri without deleting/reinserting product_variations
--     or touching stock counts.
--
-- Security:
--   * No anon access.
--   * Re-checks public.is_admin() and raises 42501 otherwise.
-- =============================================================================

create or replace function public.update_product_image(
    p_product_id integer,
    p_image_uri  text
)
returns public.products
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_clean text := nullif(btrim(coalesce(p_image_uri, '')), '');
    v_row   public.products;
begin
    if not public.is_admin() then
        raise exception 'not_authorized' using errcode = '42501';
    end if;

    if p_product_id is null then
        raise exception 'product_not_found';
    end if;

    if v_clean is not null and v_clean !~* '^https?://' then
        raise exception 'invalid_image_url';
    end if;

    update public.products
    set
        image_uri = v_clean,
        updated_at = now()
    where id = p_product_id
    returning * into v_row;

    if not found then
        raise exception 'product_not_found';
    end if;

    return v_row;
end;
$$;

revoke all on function public.update_product_image(integer, text) from public, anon;
grant execute on function public.update_product_image(integer, text) to authenticated;
