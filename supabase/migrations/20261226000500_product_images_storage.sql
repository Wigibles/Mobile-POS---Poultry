-- =============================================================================
-- Product Images Storage Bucket (Admin Upload, Public Read for Catalog)
-- =============================================================================
-- Safe, additive migration. Does NOT modify any business tables or data.
-- Run this in Supabase SQL Editor (or `supabase db push`) so product photos
-- uploaded from the owner's phone sync instantly to every cashier phone and
-- the owner web portal.
-- =============================================================================

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'product-images',
    'product-images',
    true,
    5242880, -- 5 MB max per product photo
    array['image/jpeg', 'image/png', 'image/webp']
)
on conflict (id) do update
set public = true,
    file_size_limit = 5242880,
    allowed_mime_types = array['image/jpeg', 'image/png', 'image/webp'];

-- Anyone (including Coil on cashier phones and browsers on the web portal)
-- can display non-sensitive product catalog photos.
drop policy if exists product_images_public_read on storage.objects;
create policy product_images_public_read
    on storage.objects for select
    to public
    using (bucket_id = 'product-images');

-- Only admins (store owner) can upload, replace, or delete product photos.
drop policy if exists product_images_admin_insert on storage.objects;
create policy product_images_admin_insert
    on storage.objects for insert
    to authenticated
    with check (bucket_id = 'product-images' and public.is_admin());

drop policy if exists product_images_admin_update on storage.objects;
create policy product_images_admin_update
    on storage.objects for update
    to authenticated
    using (bucket_id = 'product-images' and public.is_admin())
    with check (bucket_id = 'product-images' and public.is_admin());

drop policy if exists product_images_admin_delete on storage.objects;
create policy product_images_admin_delete
    on storage.objects for delete
    to authenticated
    using (bucket_id = 'product-images' and public.is_admin());
