-- Synchronizacja telefon <-> komputer, tylko dla admina
create table if not exists public.admin_sync (
  id text primary key,
  data jsonb not null default '{}'::jsonb,
  device text not null default '',
  updated_at timestamptz not null default now()
);
alter table public.admin_sync enable row level security;
create policy admin_sync_select on public.admin_sync for select to authenticated using (public.is_admin());
create policy admin_sync_insert on public.admin_sync for insert to authenticated with check (public.is_admin());
create policy admin_sync_update on public.admin_sync for update to authenticated using (public.is_admin()) with check (public.is_admin());
revoke all on public.admin_sync from anon;
