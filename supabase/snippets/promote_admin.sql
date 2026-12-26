-- Bootstrap the owner account
-- =============================================================================
-- 1. Supabase Dashboard → Authentication → Users → Add user → Create new user
--    - email: the owner's email (e.g. owner@example.com)
--    - password: a strong password, 8+ characters
--    - "Auto Confirm User": ON (otherwise the account cannot sign in yet)
--    Every new auth user gets a profile with role = 'cashier', created by the
--    on_auth_user_created trigger in the first migration.
--
-- 2. Replace the email below with that account's email and run this in the
--    SQL Editor. This is what makes the account an admin.
--
-- 3. Accounts you create for staff afterwards are already usable as cashiers.
--    To give them a nicer display name (used on cash-out records), set it here
--    too, e.g.  UPDATE public.profiles SET display_name = 'Maria' ...

update public.profiles p
set role = 'admin',
    display_name = 'Alyn'
from auth.users u
where u.id = p.id
  and u.email = 'owner@example.com';

-- Check it:
-- select u.email, p.role, p.display_name
-- from auth.users u join public.profiles p on p.id = u.id order by u.email;
