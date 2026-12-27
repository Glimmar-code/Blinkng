-- Retain only the latest seven days of pg_cron execution history.
-- This is operational metadata only; it does not touch application/customer data.
begin;

delete from cron.job_run_details
where start_time < now() - interval '7 days';

do $migration$
begin
  if not exists (
    select 1
    from cron.job
    where jobname = 'blink-cron-history-retention'
  ) then
    perform cron.schedule(
      'blink-cron-history-retention',
      '15 3 * * *',
      $job$delete from cron.job_run_details
           where start_time < now() - interval '7 days'$job$
    );
  end if;
end;
$migration$;

commit;
