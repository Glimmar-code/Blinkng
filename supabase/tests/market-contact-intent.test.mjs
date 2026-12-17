import assert from 'node:assert/strict';
import fs from 'node:fs';
import { PGlite } from '@electric-sql/pglite';

const db = new PGlite();
const seller = '10000000-0000-4000-8000-000000000001';
const buyer = '10000000-0000-4000-8000-000000000002';
const otherSeller = '10000000-0000-4000-8000-000000000003';
const listing = '20000000-0000-4000-8000-000000000001';
const phoneListing = '20000000-0000-4000-8000-000000000002';

try {
  await db.exec(`
    create role anon;
    create role authenticated;
    create role service_role;
    create schema auth;
    create function auth.uid() returns uuid language sql stable
      as $$ select nullif(current_setting('request.jwt.claim.sub',true),'')::uuid $$;
    create table public.market_items(
      id uuid primary key,
      seller_id uuid not null,
      status text not null default 'active',
      is_sold boolean not null default false
    );
    insert into public.market_items(id,seller_id) values
      ('${listing}','${seller}'),('${phoneListing}','${otherSeller}');
  `);
  for (const path of [
    '../migrations/20261205090000_market_contact_intent.sql',
    '../migrations/20261208100000_market_contact_enabled_channel_guard.sql',
  ]) {
    await db.exec(fs.readFileSync(new URL(path, import.meta.url), 'utf8'));
  }

  const setViewer = id => db.query(
    'select set_config(\'request.jwt.claim.sub\',$1,false)', [id]
  );
  const record = async (itemId, channel) => {
    const result = await db.query(
      'select public.record_market_contact($1::uuid,$2::text) as recorded',
      [itemId, channel]
    );
    return result.rows[0].recorded;
  };

  await db.query(`update public.market_items set contact_options=array['blink_chat'] where id=$1`, [listing]);
  await db.query(`update public.market_items set contact_options=array['phone'] where id=$1`, [phoneListing]);
  await db.exec('set role authenticated');
  await setViewer(buyer);
  assert.equal(await record(listing, 'whatsapp'), false,
    'Disabled WhatsApp must not be recorded');
  assert.equal(await record(listing, 'phone'), false,
    'Disabled phone must not be recorded');
  assert.equal(await record(listing, 'blink_chat'), true,
    'Enabled Blink chat is recorded');
  assert.equal(await record(listing, 'blink_chat'), false,
    'Same buyer/listing/channel/day is counted once');
  assert.equal(await record(phoneListing, 'phone'), true,
    'Enabled phone channel is recorded');
  await setViewer(seller);
  assert.equal(await record(listing, 'blink_chat'), false,
    'Seller self-contact is ignored');

  const ownSummary = await db.query(
    'select channel, contacts, unique_buyers from public.market_contact_summary($1::uuid,30)',
    [listing]
  );
  assert.deepEqual(ownSummary.rows.map(row => [row.channel, Number(row.contacts), Number(row.unique_buyers)]),
    [['blink_chat', 1, 1]], 'Owner summary includes only the enabled, deduplicated buyer contact');
  const otherSummary = await db.query(
    'select channel from public.market_contact_summary($1::uuid,30)',
    [phoneListing]
  );
  assert.equal(otherSummary.rows.length, 0, 'A seller cannot read another seller\'s listing summary');

  await db.exec('reset role');
  const grants = (await db.query(`
    select has_function_privilege('authenticated','public.record_market_contact(uuid,text)','EXECUTE') as auth_ok,
           has_function_privilege('anon','public.record_market_contact(uuid,text)','EXECUTE') as anon_ok,
           has_function_privilege('public','public.record_market_contact(uuid,text)','EXECUTE') as public_ok
  `)).rows[0];
  assert.equal(grants.auth_ok, true);
  assert.equal(grants.anon_ok, false);
  assert.equal(grants.public_ok, false);
  console.log('PASS market contact intent: seller-enabled channels, deduplication, self-exclusion, owner-only summaries and grants');
} finally {
  await db.close();
}
