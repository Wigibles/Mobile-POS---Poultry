-- Alyn's Poultry POS — Staff usernames & server-side session revocation
-- =============================================================================
-- Additive migration supporting:
--   1. Optional unique lowercase `username` on public.profiles (so staff can
--      sign in with simple usernames like `maria` via `@staff.alynpos.local`,
--      while existing email-based accounts continue working untouched).
--   2. Service-role-only `revoke_user_sessions(uuid)` helper called by the
--      admin-only `manage-staff` Edge Function when disabling/deleting a user,
--      demoting an admin, or resetting someone else's password.
--
-- Security notes:
--   * No new client write grants on public.profiles. All staff mutations go
--     through the `manage-staff` Edge Function (admin JWT verified server-side).
--   * handle_new_user() still ALWAYS assigns role = 'cashier'; raw_user_meta_data
--     cannot escalate privileges.
-- =============================================================================

alter table public.profiles
    add column if not exists username text;

do $$
begin
    if not exists (
        select 1
        from pg_constraint
        where conname = 'profiles_username_format'
          and conrelid = 'public.profiles'::regclass
    ) then
        alter table public.profiles
            add constraint profiles_username_format
            check (username is null or username ~ '^[a-z0-9._-]{3,32}$');
    end if;
end;
$$;

create unique index if not exists profiles_username_lower_key
    on public.profiles (lower(username))
    where username is not null;

-- Keep role fixed to 'cashier' on auth.users insert; optionally record a valid
-- username supplied at creation time.
create or replace function public.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_raw_username text := lower(btrim(coalesce(new.raw_user_meta_data ->> 'username', '')));
    v_username     text := null;
begin
    if v_raw_username ~ '^[a-z0-9._-]{3,32}$' then
        v_username := v_raw_username;
    end if;

    insert into public.profiles (id, role, display_name, username)
    values (
        new.id,
        'cashier',
        coalesce(
            nullif(btrim(new.raw_user_meta_data ->> 'display_name'), ''),
            nullif(v_username, ''),
            nullif(split_part(coalesce(new.email, ''), '@', 1), ''),
            'Staff'
        ),
        v_username
    )
    on conflict (id) do nothing;
    return new;
end;
$$;

revoke all on function public.handle_new_user() from public, anon, authenticated;

-- Service-role-only helper to immediately revoke refresh tokens / sessions.
create or replace function public.revoke_user_sessions(p_user_id uuid)
returns integer
language plpgsql
security definer
set search_path = public, auth, pg_temp
as $$
declare
    v_deleted integer := 0;
begin
    if p_user_id is null then
        raise exception 'user_id_required';
    end if;

    delete from auth.sessions
    where user_id = p_user_id;

    get diagnostics v_deleted = row_count;
    return v_deleted;
end;
$$;

revoke all on function public.revoke_user_sessions(uuid) from public, anon, authenticated;
grant execute on function public.revoke_user_sessions(uuid) to service_role;
