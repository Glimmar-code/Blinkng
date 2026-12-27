-- Retain only the latest seven days of pg_cron execution history.
-- Kept current with main's latest authenticated-service error feedback changes.
-- This is operational metadata only; it does not touch application/customer data.
-- destructive-change-reviewed: purge is limited to pg_cron diagnostic history older than seven days.
-- rollback-plan: stop the retention job with cron.unschedule('blink-cron-history-retention'); deleted run history is not reconstructed by down SQL and can only be restored from a retained database backup/PITR point if available. No app data or schema is removed.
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
