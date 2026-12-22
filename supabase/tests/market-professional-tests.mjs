import assert from 'node:assert/strict';

export async function marketProfessionalTests(db) {
  const owner='00000000-0000-4000-8000-000000052001';
  const buyer='00000000-0000-4000-8000-000000052002';
  const exec = text => db.exec(text);
  const q = text => db.query(text);
  const as = async id => exec(`reset role;select set_config('request.jwt.claim.sub','${id}',false);set role authenticated;`);
  try {
    await exec(`reset role;
      insert into auth.users(id,email) values
        ('${owner}','pro-owner@invalid.example'),('${buyer}','pro-buyer@invalid.example');
      insert into public.profiles(id,username,full_name,university,is_verified,verification_badge,
        verification_expires_at,is_seller_active,seller_status,seller_store_name)
      values
        ('${owner}','pro_owner','Professional Owner','FUTA',true,'BLUE',
          now()+interval '20 days',true,'active','FUTA Campus Shop'),
        ('${buyer}','pro_buyer','Professional Buyer','FUTA',false,'NONE',
          null,false,'inactive','');
    `);
    await as(owner);
    const application=await q(`select public.submit_market_seller_application(
        'FUTA Campus Shop','08012345678','08012345678','Ondo','Akure',
        'Federal University of Technology, Akure','business',
        'Campus shop offering reliable student essentials',
        array['Books & Study Materials','Electronics'],true,true,true,null
      ) as submitted`);
    assert.equal(application.rows[0].submitted,true);
    const applicationProfile=await q(`select seller_kind,product_categories,policies_accepted_at
      from public.market_seller_profiles where user_id='${owner}'`);
    assert.equal(applicationProfile.rows[0].seller_kind,'business');
    assert.deepEqual(applicationProfile.rows[0].product_categories,
      ['Books & Study Materials','Electronics']);
    assert.ok(applicationProfile.rows[0].policies_accepted_at,
      'Seller policy consent must be persisted in the same transaction');
    await assert.rejects(q(`select public.submit_market_seller_application(
        'FUTA Campus Shop','08012345678','08012345678','Ondo','Akure',
        'Federal University of Technology, Akure','business',
        'Campus shop offering reliable student essentials',
        array['Books & Study Materials'],true,true,false,null
      )`), /INVALID_SELLER_PROFILE/);

    const details=await q(`select public.complete_market_seller_profile(`
        'business','Campus shop offering quality student essentials',
        array['Books & Study Materials'],true,true,null) as completed`);
    assert.equal(details.rows[0].completed,true);
    const profile=await q(`select seller_kind from public.market_seller_profiles where user_id='${owner}'`);
    assert.equal(profile.rows[0].seller_kind,'business');
    const sellerCard=await q(`select public.get_market_public_seller_card('${owner}') as card`);
    assert.equal(sellerCard.rows[0].card.verified_seller,false,'approval is independent from blue badge');

    await as(buyer);
    await assert.rejects(
      q(`select public.complete_market_seller_profile(
       'individual','Selling my reliable student equipment',
       array['Books & Study Materials'],true,true,null)`),
      /SELLER_REGISTRATION_REQUIRED/);
    await as(owner);
    await assert.rejects(q(`insert into public.market_items(
      seller_id,title,description,price,category,image_url,university,location)
      values('${owner}','Unapproved Sample','Do not sell before Market approval',
       2500,'Books & Study Materials','https://example.invalid/preview.png','FUTA','Akure')`),
      /MARKET_SELLER_APPROVAL_REQUIRED/);
    await exec(`reset role;update private.market_seller_approvals
      set decision='approved' where user_id='${owner}';`);
    await as(owner);
    assert.equal(
      (await q(`select public.get_market_public_seller_card('${owner}') as card`))
        .rows[0].card.verified_seller,true);
    const listing=await q(`insert into public.market_items(
      seller_id,title,description,price,category,image_url,university,location)
      values('${owner}','Professional Textbooks','Genuine university textbooks in good condition',
       4500,'Books & Study Materials','https://example.invalid/book.png','FUTA','Akure')
      returning id`);
    const id=listing.rows[0].id;

    await as(buyer);
    const offer=await q(`select public.make_market_offer('${id}',4000,'Can meet on campus') as id`);
    assert.ok(offer.rows[0].id);
    await assert.rejects(
      q(`select public.make_market_offer('${id}',3000,'Repeated offer')`),
      /OFFER_ALREADY_OPEN/);
    await assert.rejects(
      q(`select public.respond_market_offer('${offer.rows[0].id}','accepted')`),
      /BUYER_MAY_ONLY_CANCEL/);
    await as(owner);
    const response=await q(`select public.respond_market_offer('${offer.rows[0].id}',
        'countered',4200,'Could do this price') as ok`);
    assert.equal(response.rows[0].ok,true);

    const rankedBeforeSale=await q(`select id from public.discover_market_items_v2(
       'Textbooks','FUTA',null,20,0,null,null)`);
    assert.ok(rankedBeforeSale.rows.some(row=>row.id===id),
      'Available approved listing must appear in verified Market discovery');

    await exec(`reset role;insert into public.marketplace_orders(
      item_id,buyer_id,seller_id,quantity,unit_price,total_price,status)
      values('${id}','${buyer}','${owner}',1,4500,4500,'completed');`);
    const order=await q(`select id from public.marketplace_orders where item_id='${id}' limit 1`);
    await as(buyer);
    const dispute=await q(`select public.open_market_dispute('${order.rows[0].id}',
       'Item condition differs','A private complaint with no payment claims') as id`);
    assert.ok(dispute.rows[0].id);

    const rankedAfterSale=await q(`select id from public.discover_market_items_v2(
       'Textbooks','FUTA',null,20,0,null,null)`);
    assert.equal(rankedAfterSale.rows.some(row=>row.id===id),false,
      'Sold or reserved inventory must not return to organic Market results');

    await exec('reset role;');
    const maintenance=await q('select private.market_daily_maintenance() as summary');
    assert.ok(maintenance.rows[0].summary.paused_stale_listings>=0);

    await exec(`reset role;update public.profiles
      set verification_expires_at=now()-interval '1 second' where id='${owner}';`);
    await as(buyer);
    const expiredStatus=await q(`select verification_active
      from public.get_public_profile_verification_statuses(array['${owner}'::uuid])`);
    assert.equal(expiredStatus.rows[0].verification_active,false,
      'Expired BLUE verification must not be exposed as active');
    await exec(`reset role;
      insert into public.blocks(blocker_id,blocked_id) values('${buyer}','${owner}');
    `);
    await as(buyer);
    const blockedStatus=await q(`select id from public.get_public_profile_verification_statuses(array['${owner}'::uuid])`);
    assert.equal(blockedStatus.rows.length,0,
      'Blocked profiles must not be exposed by public verification projection');

    console.log('PASS professional Market seller badge, atomic onboarding, offers, dispute, verification expiry and maintenance');
  } finally {
    await exec('reset role;');
  }
}
