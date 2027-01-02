#!/usr/bin/env node
// Public website analytics is intentionally paused during Supabase quota recovery.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';

const read=p=>readFileSync(p,'utf8');
const web=read('web/site-analytics.js');
const edge=read('supabase/functions/blink-site-analytics/index.ts');
const migration=read('supabase/migrations/20261018090100_blink_site_aggregate_metrics.sql');
const config=read('supabase/config.toml');
const app=read('web/app.js');
const privacy=read('web/privacy/index.html');

function simulate(path='/') {
  const requests=[];
  runInNewContext(web,{
    location:{protocol:'https:',hostname:'blink.com.ng',pathname:path,search:'',href:'https://blink.com.ng'+path},
    navigator:{globalPrivacyControl:false,doNotTrack:'0'},
    document:{readyState:'complete',addEventListener(){}},
    URL,URLSearchParams,
    fetch:(url,options)=>{requests.push({url,options});return Promise.resolve({status:204});}
  });
  return requests;
}
for(const path of ['/', '/about/', '/features/', '/download/', '/faq/', '/privacy/', '/login', '/feed', '/messages', '/site-stats', '/@private-user']) {
  assert.equal(simulate(path).length,0,'Paused analytics must not invoke Supabase Edge: '+path);
}
assert.ok(web.includes('const ENABLED = false;'),'Browser analytics must remain disabled');
assert.ok(edge.includes('Deno.env.get("BLINK_SITE_ANALYTICS_ENABLED")!=="true"'),'Backend analytics must fail closed unless explicitly enabled');
assert.ok(config.includes('[functions.blink-site-analytics]')&&config.includes('verify_jwt = true'),'Analytics endpoint must require JWT');
assert.ok(privacy.includes('Public page-view and APK-download analytics are currently paused.'),'Privacy policy must disclose paused analytics');
assert.ok(!web.includes("localStorage")&&!web.includes("sessionStorage")&&!web.includes("document.cookie")&&!web.includes("navigator.userAgent"),"Do not persist visitor identifiers");
assert.ok(!edge.includes("console.log(")&&!edge.includes("console.error("),"Edge handler must not log requests");
assert.ok(edge.includes('request.headers.get("origin")!==OFFICIAL_ORIGIN'),'Canonical origin restriction must remain');
assert.ok(edge.includes('raw.length>160'),'Bound request size');
assert.ok(edge.includes('Object.keys(parsed).some(k=>k!=="page"&&k!=="kind")'),'Do not allow identifying payload fields');
assert.ok(migration.includes('create table if not exists public.blink_site_metric_daily'),'Aggregate schema remains available for future authorized reactivation');
assert.ok(!/(?:ip_address|user_id|device_id|session_id|fingerprint|email|user_agent)\s+(?:text|uuid|varchar|inet|jsonb)/i.test(migration),"No visitor ID columns");
assert.ok(migration.includes('limiter.total < 120'),'Keep database rate cap');
assert.ok(migration.includes('revoke all on function public.record_blink_site_metric(text,text)'),'Writer must not be public');
assert.ok(migration.includes('to service_role;'),'Writer must remain service-role-only');
assert.ok(migration.includes('private.require_blink_admin()'),'Admin reads must remain guarded');
assert.ok(app.includes("if(path==='/site-stats')return renderSiteAnalytics()"),'Admin metrics dashboard route missing');
assert.ok(app.includes("rpc('get_blink_site_metrics',{p_days:30})"),'Admin metrics RPC missing');
new Function(web);
new Function(app);
console.log('PASS: all public/private website routes make zero analytics Edge requests while paused');
