-- Manage staff display names and roles
-- =============================================================================
-- Run these snippets in the Supabase Dashboard → SQL Editor.
-- Login emails live in auth.users; display_name and role live in public.profiles.
-- A new Auth user automatically gets a profile with role = 'cashier'.
-- After changing a person's name or role, have them sign out and back in.
--
-- Keep display names distinct: public.current_display_name() is what lets a
-- cashier edit their own cash-out records (cash_outs.cashier_name).

-- 1. See every staff account and their current role/name
select u.email, p.display_name, p.role, u.last_sign_in_at, u.created_at
from auth.users u
join public.profiles p on p.id = u.id
order by p.role, p.display_name, u.email;

-- 2. Set a display name only (keeps their current role)
update public.profiles p
set display_name = 'Maria'
from auth.users u
where u.id = p.id
  and lower(u.email) = lower('maria@example.com');

-- 3. Make an existing user an admin (also sets their display name)
update public.profiles p
set role = 'admin',
    display_name = 'Alyn'
from auth.users u
where u.id = p.id
  and lower(u.email) = lower('owner@example.com');

-- 4. Make an existing user a cashier with a clean display name
update public.profiles p
set role = 'cashier',
    display_name = 'Maria'
from auth.users u
where u.id = p.id
  and lower(u.email) = lower('maria@example.com');

-- Note: the display_name in auth.users.raw_user_meta_data is only read by the
-- trigger when an account is first created. Updating metadata later does not
-- change the profile; run the update above instead.
