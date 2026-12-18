-- Rollback cursor metadata/functions only; preserve dispatch and delivery rows.
REVOKE EXECUTE ON FUNCTION public.set_broadcast_dispatch_cursor(uuid,uuid),public.claim_broadcast_dispatch_by_id(uuid) FROM PUBLIC,anon,authenticated;
DROP FUNCTION IF EXISTS public.set_broadcast_dispatch_cursor(uuid,uuid);
DROP FUNCTION IF EXISTS public.claim_broadcast_dispatch_by_id(uuid);
ALTER TABLE public.broadcast_dispatch_queue DROP COLUMN IF EXISTS last_user_id;
