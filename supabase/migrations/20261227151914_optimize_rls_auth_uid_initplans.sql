-- Hoist auth.uid() out of per-row RLS evaluation. This is a semantics-preserving
-- expression rewrite: each policy retains its table, command, role and predicates.
-- Existing statement-level initplans are left untouched.
set local lock_timeout='2s';
set local statement_timeout='45s';
do $$
declare
  r record;
  v_using text;
  v_check text;
  v_stmt text;
  v_marker constant text := '__BLINK_SAFE_AUTH_UID_INITPLAN__';
begin
  for r in
    select schemaname,tablename,policyname,cmd,qual,with_check
    from pg_policies
    where schemaname in ('public','storage','private')
      and (
        regexp_replace(coalesce(qual,''), E'\\(\\s*SELECT\\s+auth\\.uid\\(\\)\\s+AS\\s+uid\\s*\\)', v_marker, 'gi') ilike '%auth.uid()%'
        or
        regexp_replace(coalesce(with_check,''), E'\\(\\s*SELECT\\s+auth\\.uid\\(\\)\\s+AS\\s+uid\\s*\\)', v_marker, 'gi') ilike '%auth.uid()%'
      )
  loop
    v_using := r.qual;
    v_check := r.with_check;
    if v_using is not null then
      v_using := regexp_replace(v_using, E'\\(\\s*SELECT\\s+auth\\.uid\\(\\)\\s+AS\\s+uid\\s*\\)', v_marker, 'gi');
      v_using := replace(v_using, 'auth.uid()', '( SELECT auth.uid() AS uid)');
      v_using := replace(v_using, v_marker, '( SELECT auth.uid() AS uid)');
    end if;
    if v_check is not null then
      v_check := regexp_replace(v_check, E'\\(\\s*SELECT\\s+auth\\.uid\\(\\)\\s+AS\\s+uid\\s*\\)', v_marker, 'gi');
      v_check := replace(v_check, 'auth.uid()', '( SELECT auth.uid() AS uid)');
      v_check := replace(v_check, v_marker, '( SELECT auth.uid() AS uid)');
    end if;

    v_stmt := format('alter policy %I on %I.%I',r.policyname,r.schemaname,r.tablename);
    if r.cmd in ('ALL','SELECT','UPDATE','DELETE') and v_using is not null then
      v_stmt := v_stmt || format(' using (%s)',v_using);
    end if;
    if r.cmd in ('ALL','INSERT','UPDATE') and v_check is not null then
      v_stmt := v_stmt || format(' with check (%s)',v_check);
    end if;
    execute v_stmt;
  end loop;
end $$;
