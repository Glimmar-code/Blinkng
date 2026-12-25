-- Ensure reaction changes are available to authenticated realtime clients.
-- The Android client still uses get_message_action_state for an authoritative
-- snapshot; this publication makes cross-device reaction updates observable.
BEGIN;

ALTER TABLE public.message_reactions REPLICA IDENTITY FULL;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1
    FROM pg_publication_tables
    WHERE pubname = 'supabase_realtime'
      AND schemaname = 'public'
      AND tablename = 'message_reactions'
  ) THEN
    ALTER PUBLICATION supabase_realtime ADD TABLE public.message_reactions;
  END IF;
END $$;

COMMIT;
