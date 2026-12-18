-- Broadcast dispatch cursor + safe single-row claim for manual dispatch.
ALTER TABLE public.broadcast_dispatch_queue ADD COLUMN IF NOT EXISTS last_user_id uuid;
CREATE OR REPLACE FUNCTION public.set_broadcast_dispatch_cursor(p_id uuid,p_cursor uuid)
RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path='' AS $$
BEGIN UPDATE public.broadcast_dispatch_queue SET last_user_id=p_cursor,updated_at=now() WHERE id=p_id AND status IN ('processing','pending'); RETURN FOUND; END $$;
CREATE OR REPLACE FUNCTION public.claim_broadcast_dispatch_by_id(p_id uuid)
RETURNS public.broadcast_dispatch_queue LANGUAGE plpgsql SECURITY DEFINER SET search_path='' AS $$
DECLARE q public.broadcast_dispatch_queue%rowtype;
BEGIN UPDATE public.broadcast_dispatch_queue SET status='processing',attempts=attempts+1,locked_at=now(),updated_at=now() WHERE id=p_id AND status='pending' AND next_attempt_at<=now() RETURNING * INTO q; IF NOT FOUND THEN RETURN NULL; END IF; RETURN q; END $$;
REVOKE EXECUTE ON FUNCTION public.set_broadcast_dispatch_cursor(uuid,uuid),public.claim_broadcast_dispatch_by_id(uuid) FROM PUBLIC,anon,authenticated;
GRANT EXECUTE ON FUNCTION public.set_broadcast_dispatch_cursor(uuid,uuid),public.claim_broadcast_dispatch_by_id(uuid) TO service_role;
