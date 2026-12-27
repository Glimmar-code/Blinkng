-- Add covering indexes for the remaining unindexed foreign-key columns.
set local lock_timeout='5s';
set local statement_timeout='90s';
do $foreign_key_indexes$
declare v_fk record; v_index_name text;
begin
  for v_fk in
    select c.conname,n.nspname,t.relname,
      (select string_agg(a.attname,'_' order by k.ord)
       from unnest(c.conkey) with ordinality k(attnum,ord)
       join pg_attribute a on a.attrelid=c.conrelid and a.attnum=k.attnum) as column_suffix,
      (select string_agg(format('%I',a.attname),', ' order by k.ord)
       from unnest(c.conkey) with ordinality k(attnum,ord)
       join pg_attribute a on a.attrelid=c.conrelid and a.attnum=k.attnum) as column_list
    from pg_constraint c
    join pg_class t on t.oid=c.conrelid
    join pg_namespace n on n.oid=t.relnamespace
    where c.contype='f' and n.nspname in ('public','private')
      and not exists (
        select 1 from pg_index i
        where i.indrelid=c.conrelid and i.indisvalid and i.indisready
          and i.indnkeyatts>=cardinality(c.conkey)
          and (select array_agg((i.indkey::smallint[])[s] order by s)
               from generate_series(0,cardinality(c.conkey)-1) s)=c.conkey
      )
  loop
    v_index_name:=left('idx_'||v_fk.relname||'_'||v_fk.column_suffix||'_fk',63);
    execute format('create index if not exists %I on %I.%I (%s)',
      v_index_name,v_fk.nspname,v_fk.relname,v_fk.column_list);
  end loop;
end;
$foreign_key_indexes$;

create or replace function public.broadcast_semver_at_least(a text,b text)
returns boolean language plpgsql immutable set search_path=''
as $function$
declare aa int[]; bb int[]; i int;
begin
  if b is null or b='' then return true; end if;
  if a is null or a='' then return false; end if;
  aa:=string_to_array(regexp_replace(a,'^[vV]',''),'.')::int[];
  bb:=string_to_array(regexp_replace(b,'^[vV]',''),'.')::int[];
  for i in 1..greatest(array_length(aa,1),array_length(bb,1),3) loop
    if coalesce(aa[i],0)>coalesce(bb[i],0) then return true;
    elsif coalesce(aa[i],0)<coalesce(bb[i],0) then return false; end if;
  end loop;
  return true;
exception when others then return false;
end;
$function$;

create or replace function public.broadcast_semver_compare(a text,b text)
returns integer language plpgsql immutable set search_path=''
as $function$
declare aa int[]; bb int[]; i int; va text; vb text;
begin
  if a is null or b is null then return null; end if;
  va:=split_part(split_part(regexp_replace(a,'^[vV]',''),'+',1),'-',1);
  vb:=split_part(split_part(regexp_replace(b,'^[vV]',''),'+',1),'-',1);
  aa:=string_to_array(va,'.')::int[];
  bb:=string_to_array(vb,'.')::int[];
  for i in 1..greatest(array_length(aa,1),array_length(bb,1),3) loop
    if coalesce(aa[i],0)>coalesce(bb[i],0) then return 1;
    elsif coalesce(aa[i],0)<coalesce(bb[i],0) then return -1; end if;
  end loop;
  return 0;
exception when others then return null;
end;
$function$;
do $verify$
begin
  if public.broadcast_semver_at_least('1.2.3','1.2.0') is distinct from true then
    raise exception 'BROADCAST_SEMVER_AT_LEAST_REGRESSION';
  end if;
  if public.broadcast_semver_compare('1.2.3','1.2.4') is distinct from -1 then
    raise exception 'BROADCAST_SEMVER_COMPARE_REGRESSION';
  end if;
end;
$verify$;
