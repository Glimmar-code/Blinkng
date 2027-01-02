#!/usr/bin/env node
// Public homepage smoke: verify paused analytics emits no Supabase Edge calls.
import assert from 'node:assert/strict';
import {chromium} from 'playwright';

const endpoint='https://jhwgifrlxwspoedxjaly.supabase.co/functions/v1/blink-site-analytics';
const browser=await chromium.launch({headless:true,args:['--no-sandbox']});
try{
 const context=await browser.newContext({locale:'en-NG',viewport:{width:390,height:780},isMobile:true,hasTouch:true});
 const page=await context.newPage();
 const errors=[];
 const analyticsRequests=[];
 page.on('pageerror',error=>errors.push(String(error.message).slice(0,100)));
 page.on('request',request=>{if(request.url()===endpoint)analyticsRequests.push(request.method());});
 await page.goto('https://blink.com.ng/',{waitUntil:'domcontentloaded',timeout:25000});
 const next=await page.evaluate(()=>({
   analyticsScriptLoaded:[...document.scripts].some(x=>x.src.endsWith('/site-analytics.js')),
   canonical:document.querySelector('link[rel=canonical]')?.href
 }));
 assert.ok(next.analyticsScriptLoaded,'Paused analytics script should remain available for future controlled reactivation');
 assert.equal(next.canonical,'https://blink.com.ng/','Public site canonical mismatch');
 await page.waitForTimeout(1500);
 assert.deepEqual(analyticsRequests,[],'Public page must not call the Supabase analytics Edge Function');
 assert.deepEqual(errors,[],'Public page script crashed');
 console.log('PASS real mobile Chrome: homepage loads and sends zero Supabase analytics requests');
 await context.close();
}finally{await browser.close();}
