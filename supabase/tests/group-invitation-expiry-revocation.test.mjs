import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';

const migration=fs.readFileSync(new URL('../migrations/20261225180000_group_invitation_expiry_revocation.sql',import.meta.url),'utf8');

test('pending group invitations expire after seven days and legacy rows are backfilled',()=>{
  assert.match(migration,/add column if not exists expires_at timestamptz/);
  assert.match(migration,/set expires_at=coalesce\(expires_at,invited_at\+interval '7 days'\)/);
  assert.match(migration,/expires_at set default \(now\(\)\+interval '7 days'\)/);
  assert.match(migration,/expires_at=now\(\)\+interval '7 days'/);
});

test('expired and revoked invitations are hidden and cannot be accepted or declined',()=>{
  assert.match(migration,/inv\.revoked_at is null and inv\.expires_at>now\(\)/);
  assert.match(migration,/and inv\.status='pending' and inv\.revoked_at is null[\s\S]*?for update/);
  assert.match(migration,/if v_expires<=now\(\) then raise exception 'GROUP_INVITATION_EXPIRED'/);
});

test('only active group admins can revoke a still-pending invitation',()=>{
  assert.match(migration,/function public\.blink_group_revoke_invitation\(\s*p_conversation_id uuid,p_invitee_id uuid/);
  assert.match(migration,/cp\.user_id=v_actor[\s\S]*?cp\.is_admin=true[\s\S]*?cp\.left_at is null/);
  assert.match(migration,/status='pending' and revoked_at is null and expires_at>now\(\)/);
  assert.match(migration,/GROUP_ADMIN_REQUIRED/);
});

test('all invitation lifecycle RPCs have explicit authenticated-only grants',()=>{
  assert.match(migration,/revoke all on function public\.blink_group_revoke_invitation\(uuid,uuid\) from public,anon/);
  assert.match(migration,/grant execute on function public\.blink_group_revoke_invitation\(uuid,uuid\) to authenticated/);
  assert.match(migration,/has_function_privilege\('anon'/);
});
