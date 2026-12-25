-- Run as database owner against staging after applying
-- 20261225120000_fix_admin_announcement_push_delivery.sql.
-- Read-only contract check; no test announcement is sent.
do $test$
declare
  v_definition text := lower(pg_get_functiondef(
    'private.admin_send_announcement_impl(text,uuid,text,text)'::regprocedure
  ));
begin
  if v_definition !~ 'insert into public\.notifications\([^)]*\)[[:space:]]*select[[:space:]]+r\.id,[[:space:]]*v_actor' then
    raise exception 'ADMIN_ANNOUNCEMENT_NOTIFICATION_ACTOR_MUST_BE_AUTHENTICATED_ADMIN';
  end if;
  if v_definition !~ '''kind''[[:space:]]*,[[:space:]]*''blink_admin_announcement''' then
    raise exception 'ADMIN_ANNOUNCEMENT_PUSH_MARKER_MISSING';
  end if;
  if v_definition !~ 'insert into public\.activities' then
    raise exception 'ADMIN_ANNOUNCEMENT_ACTIVITY_FANOUT_MISSING';
  end if;
end
$test$;
