import test from "node:test";import assert from "node:assert/strict";import fs from "node:fs";const root=new URL("../",import.meta.url),read=p=>fs.readFileSync(new URL(p,root),"utf8");
const dispatch=read("migrations/20261124116000_broadcast_dispatch_queue_worker.sql"),cursor=read("migrations/20261124118000_broadcast_dispatch_cursor.sql"),hard=read("migrations/20261124113000_broadcast_security_contract_hardening.sql"),worker=read("functions/broadcast-dispatch-worker/index.ts"),send=read("functions/send-broadcast/index.ts");
test("dispatch migration uses valid dollar delimiters",()=>{assert.doesNotMatch(dispatch,/AS \$(?!\$)/);assert.doesNotMatch(dispatch,/^\$;$/m);});
test("cursor claim/set functions are service-only",()=>{assert.match(cursor,/last_user_id uuid/);assert.match(cursor,/claim_broadcast_dispatch_by_id/);assert.match(cursor,/TO service_role/);assert.match(cursor,/IF NOT FOUND THEN RETURN NULL/);});
test("worker pagination, quiet-hours pause and 429 retry",()=>{assert.match(worker,/row\.last_user_id/);assert.match(worker,/set_broadcast_dispatch_cursor/);assert.match(worker,/paused=true;break/);assert.match(worker,/last\.status!==429/);});
test("manual dispatch uses queue claim",()=>{assert.match(worker,/claim_broadcast_dispatch_by_id/);assert.match(send,/dispatch_id/);assert.match(send,/broadcast_dispatch_queue/);});
test("maintenance and version gates",()=>{assert.match(hard,/broadcast_writes_allowed/);assert.match(hard,/MAINTENANCE_MODE/);assert.match(hard,/FORCE_UPDATE_REQUIRED/);});
test("FCM invalid tokens handled",()=>{assert.match(worker,/status==="UNREGISTERED"/);assert.match(worker,/disabled_at/);});
test("Brevo transient retry bounded",()=>{assert.match(worker,/sendBrevoRetry/);assert.match(worker,/last\.status===429\|\|last\.status>=500/);});
