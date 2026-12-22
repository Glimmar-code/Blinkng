// Disposable PGlite integration tests for contest participant chat.
// Uses synthetic identities and never connects to hosted Supabase.
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { PGlite } from "@electric-sql/pglite";

const migration = await readFile(new URL("../migrations/20261214120000_blink_contest_participant_chat.sql", import.meta.url), "utf8");
const db = new PGlite();
const ids = {
  owner: "10000000-0000-4000-8000-000000000001",
  writer: "10000000-0000-4000-8000-000000000002",
  reporter: "10000000-0000-4000-8000-000000000003",
  admin: "10000000-0000-4000-8000-000000000004",
  contest: "20000000-0000-4000-8000-000000000001",
  entry: "30000000-0000-4000-8000-000000000001",
};
const setUser = async (id) => db.query("select set_config('request.jwt.claim.sub',$1,false)", [id]);
const rpc = async (name, args) => db.query(
  "select public." + name + "(" + args.map((_,i)=>"$"+(i+1)).join(",") + ") as result", args
);
const value = (r) => r.rows[0].result;

try {
  await db.exec(`
    create role anon;
    create role authenticated;
    create role service_role;
    create schema auth;
    create schema private;
    create table auth.users(id uuid primary key);
    create function auth.uid() returns uuid language sql stable
      as 'select nullif(current_setting(''request.jwt.claim.sub'',true),'''')::uuid';
    create table public.profiles(
      id uuid primary key references auth.users(id),
      username text not null, full_name text not null, avatar_url text
    );
    create table public.blink_contests(
      id uuid primary key, status text not null, voting_closes_at timestamptz not null
    );
    create table public.blink_contest_entries(
      id uuid primary key, contest_id uuid not null references public.blink_contests(id),
      user_id uuid not null references auth.users(id), status text not null
    );
    create table public.blocks(
      blocker_id uuid not null references auth.users(id),
      blocked_id uuid not null references auth.users(id),
      created_at timestamptz default now(),
      primary key(blocker_id,blocked_id)
    );
    create function private.require_blink_admin() returns uuid
      language plpgsql stable security definer set search_path=''
      as $$ begin
        if auth.uid() <> '10000000-0000-4000-8000-000000000004'::uuid then
          raise exception 'ADMIN_REQUIRED' using errcode='42501';
        end if;
        return auth.uid();
      end $$;
  `);

  for (const [id,username] of [
    [ids.owner,"owner"],[ids.writer,"writer"],[ids.reporter,"reporter"],[ids.admin,"admin"],
  ]) {
    await db.query("insert into auth.users(id) values($1)",[id]);
    await db.query("insert into public.profiles(id,username,full_name) values($1,$2,$2)",[id,username]);
  }
  await db.query("insert into public.blink_contests values($1,'published',now()+interval '2 days')",[ids.contest]);
  await db.query("insert into public.blink_contest_entries values($1,$2,$3,'approved')",
    [ids.entry,ids.contest,ids.owner]);
  await db.exec(migration);

  assert.equal((await db.query("select relrowsecurity from pg_class where oid='public.blink_contest_messages'::regclass")).rows[0].relrowsecurity,true);
  assert.equal((await db.query("select has_table_privilege('authenticated','public.blink_contest_messages','select') as allowed")).rows[0].allowed,false);
  assert.equal((await db.query("select has_function_privilege('anon','public.send_blink_contest_message(uuid,text,uuid)','execute') as allowed")).rows[0].allowed,false);

  await setUser(ids.writer);
  const requestId = "40000000-0000-4000-8000-000000000001";
  const sent = value(await rpc("send_blink_contest_message",[ids.entry,"Hello from the campus!",requestId]));
  const retry = value(await rpc("send_blink_contest_message",[ids.entry,"Hello from the campus!",requestId]));
  assert.equal(sent.id,retry.id,"same request key must return the original message");
  assert.equal((await db.query("select count(*)::int as n from public.blink_contest_messages")).rows[0].n,1);

  await setUser(ids.reporter);
  const receipt = value(await rpc("report_blink_contest_message",[sent.id,"This message needs moderator review"]));
  const duplicateReceipt = value(await rpc("report_blink_contest_message",[sent.id,"This message needs moderator review"]));
  assert.equal(receipt.report_id,duplicateReceipt.report_id);
  assert.equal((await db.query("select count(*)::int as n from public.blink_contest_message_reports")).rows[0].n,1);

  await setUser(ids.owner);
  const pin = value(await rpc("set_blink_contest_thread_pin",[ids.entry,sent.id]));
  assert.equal(pin.pinned,true);
  const page = value(await rpc("get_blink_contest_thread",[ids.entry,null,null,30]));
  assert.equal(page.messages.length,1);
  assert.equal(page.pin.message_id,sent.id);

  await setUser(ids.writer);
  await assert.rejects(() => rpc("set_blink_contest_thread_pin",[ids.entry,sent.id]), /THREAD_OWNER_ONLY/);

  await db.query("insert into public.blocks(blocker_id,blocked_id) values($1,$2)",[ids.owner,ids.writer]);
  await setUser(ids.owner);
  await assert.rejects(() => rpc("set_blink_contest_thread_pin",[ids.entry,sent.id]), /PIN_MESSAGE_NOT_AVAILABLE/);
  await db.query("delete from public.blocks where blocker_id=$1 and blocked_id=$2",[ids.owner,ids.writer]);

  await db.query("insert into public.blocks(blocker_id,blocked_id) values($1,$2)",[ids.reporter,ids.writer]);
  await setUser(ids.reporter);
  const blockedPage = value(await rpc("get_blink_contest_thread",[ids.entry,null,null,30]));
  assert.equal(blockedPage.messages.length,0);
  assert.equal(blockedPage.pin,null,"a pinned message hidden by a block must not leak through pin metadata");
  await db.query("delete from public.blocks where blocker_id=$1 and blocked_id=$2",[ids.reporter,ids.writer]);

  await setUser(ids.admin);
  const queue = value(await rpc("admin_list_blink_contest_message_reports",[50,0]));
  assert.equal(queue.length,1);
  const moderated = value(await rpc("admin_set_blink_contest_message_moderation",[sent.id,"hidden","Hidden after moderator review"]));
  assert.equal(moderated.status,"hidden");

  await setUser(ids.reporter);
  const hiddenPage = value(await rpc("get_blink_contest_thread",[ids.entry,null,null,30]));
  assert.equal(hiddenPage.messages.length,0);
  assert.equal(hiddenPage.pin,null);

  await db.query("update public.blink_contests set status='completed' where id=$1",[ids.contest]);
  await assert.rejects(
    () => rpc("send_blink_contest_message",[ids.entry,"Late message","40000000-0000-4000-8000-000000000002"]),
    /CONTEST_THREAD_READ_ONLY/,
  );

  console.log("PASS contest participant chat: migration replay, RPC auth, idempotency, report, pin, moderation and read-only close");
} finally {
  await db.close();
}
