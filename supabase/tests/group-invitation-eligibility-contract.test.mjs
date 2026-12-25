import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';

const migration = fs.readFileSync(new URL('../migrations/20261225160000_group_invitation_recipient_eligibility.sql', import.meta.url), 'utf8');
const assertions = fs.readFileSync(new URL('./referral_postgres_assertions.pgfixture', import.meta.url), 'utf8');

test('direct group invites share private-account and onboarding eligibility rules', () => {
  assert.match(migration, /coalesce\(p\.onboarding_completed,false\)=true/);
  assert.match(migration, /us\.private_account,false\)=true/);
  assert.match(migration, /GROUP_INVITEE_NOT_ELIGIBLE/);
  assert.ok(migration.indexOf('GROUP_INVITEE_NOT_ELIGIBLE') < migration.indexOf('insert into public.blink_group_invitations'));
});

test('active members remain idempotent and admin authorization is enforced', () => {
  assert.match(migration, /cp\.user_id=v_actor[\s\S]*?cp\.is_admin=true[\s\S]*?cp\.left_at is null/);
  assert.match(migration, /cp\.user_id=p_user_id[\s\S]*?cp\.left_at is null[\s\S]*?return true/);
  assert.match(migration, /GROUP_INVITATION_BLOCKED/);
  assert.match(migration, /GROUP_MEMBER_LIMIT/);
});

test('anonymous execution is revoked and authenticated execution is explicit', () => {
  assert.match(migration, /revoke all on function public\.blink_group_invite\(uuid,uuid\) from public,anon/);
  assert.match(migration, /grant execute on function public\.blink_group_invite\(uuid,uuid\) to authenticated/);
  assert.match(migration, /has_function_privilege\('anon'/);
});

test('PostgreSQL regression fixture closes its invitation block correctly', () => {
  const start = assertions.indexOf('-- Invitation-only group creation must not add people before they consent.');
  const end = assertions.indexOf('-- Recipients may independently accept or decline;', start);
  assert.ok(start >= 0 && end > start, 'group-invitation regression section must exist');
  const section = assertions.slice(start, end);
  assert.match(section, /set role authenticated;\\s*do \\$\\$\\s*declare group_id uuid;/);
  assert.match(section, /end \$\$;\s*reset role;/);
  assert.match(section, /Private account received a direct group invitation/);
  assert.match(section, /Unonboarded account received a direct group invitation/);
});
