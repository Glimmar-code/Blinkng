-- BLINK spin wheel v1 (in-app rewards only). TESTLAB ONLY: NOT applied to the live project.
-- rollback-plan: drop functions public.spin_blink_wheel(text,boolean), public.get_blink_spin_wheels(), private.blink_spin_move_coins(uuid,bigint,text,text,jsonb), private.blink_rand(),
--   then tables blink_spin_history, blink_spin_tickets, blink_spin_state, blink_spin_prizes. No existing table or function is changed.
-- Approved design: 4 wheels (free, spin_100, spin_500, spin_1000), 25 prizes each. Odds live in blink_spin_prizes.weight (percent per wheel, each wheel sums to 100).
-- Lucky hour 00:00-00:59 Africa/Lagos: paid wheels use only prizes that have lucky_weight (their top 10), max 5 paid spins per user in that hour.
-- Pity: after 10 paid spins in a row on one wheel with no prize worth at least the cost, the next spin only draws prizes worth at least the cost.
-- Free wheel: once per Lagos calendar day. Spin streak: 7 consecutive days of free spins -> one free 100-coin ticket, then the streak restarts.
-- Results are drawn on the server with a random value derived from gen_random_uuid(). Rewards are in-app only (coins, store catalog items, spin tickets).
-- Verified on the live schema inside a rolled-back transaction: free/paid/ticket/pity paths, item grants from blink_store_catalog, ledger writes.
-- Not yet verified: ledger balance_after vs balance when many rows share one timestamp (the test harness could not order them); re-check on Testlab.
begin;

create table if not exists public.blink_spin_prizes (
  id uuid primary key default gen_random_uuid(),
  tier text not null check (tier in ('free','spin_100','spin_500','spin_1000')),
  sort_order integer not null,
  label text not null,
  kind text not null check (kind in ('coins','items','ticket')),
  coins integer check (coins is null or coins > 0),
  items_spec text not null default '',
  ticket_tier text check (ticket_tier is null or ticket_tier in ('spin_100','spin_500','spin_1000')),
  ticket_qty integer check (ticket_qty is null or ticket_qty > 0),
  value_coins integer not null check (value_coins > 0),
  weight numeric(8,3) not null check (weight > 0),
  lucky_weight numeric(8,3) check (lucky_weight is null or lucky_weight > 0),
  active boolean not null default true,
  unique (tier, sort_order)
);
create table if not exists public.blink_spin_state (
  user_id uuid primary key references auth.users(id) on delete cascade,
  last_free_day date,
  streak_days integer not null default 0,
  streak_last_day date,
  pity jsonb not null default '{}'::jsonb,
  updated_at timestamptz not null default now()
);
create table if not exists public.blink_spin_tickets (
  user_id uuid not null references auth.users(id) on delete cascade,
  tier text not null check (tier in ('spin_100','spin_500','spin_1000')),
  quantity integer not null default 0 check (quantity >= 0),
  primary key (user_id, tier)
);
create table if not exists public.blink_spin_history (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  tier text not null,
  prize_id uuid references public.blink_spin_prizes(id),
  prize_label text not null,
  cost_coins integer not null default 0,
  value_coins integer not null default 0,
  source text not null check (source in ('free','coins','ticket')),
  lucky_hour boolean not null default false,
  pity_applied boolean not null default false,
  spin_day date not null,
  spun_at timestamptz not null default now()
);
create index if not exists blink_spin_history_user_idx on public.blink_spin_history(user_id, spun_at desc);
alter table public.blink_spin_prizes enable row level security;
alter table public.blink_spin_state enable row level security;
alter table public.blink_spin_tickets enable row level security;
alter table public.blink_spin_history enable row level security;
revoke all on public.blink_spin_prizes from public, anon, authenticated;
revoke all on public.blink_spin_state from public, anon, authenticated;
revoke all on public.blink_spin_tickets from public, anon, authenticated;
revoke all on public.blink_spin_history from public, anon, authenticated;
grant select, insert, update, delete on public.blink_spin_prizes to service_role;
grant select, insert, update, delete on public.blink_spin_state to service_role;
grant select, insert, update, delete on public.blink_spin_tickets to service_role;
grant select, insert, update, delete on public.blink_spin_history to service_role;

insert into public.blink_spin_prizes (tier, sort_order, label, kind, coins, items_spec, ticket_tier, ticket_qty, value_coins, weight, lucky_weight) values
('free',1,'2 coins','coins',2,'',null,null,2,26.623,null),
('free',2,'3 coins','coins',3,'',null,null,3,16.92,null),
('free',3,'5 coins','coins',5,'',null,null,5,9.561,null),
('free',4,'8 coins','coins',8,'',null,null,8,5.655,null),
('free',5,'10 coins','coins',10,'',null,null,10,4.407,null),
('free',6,'Profile Highlight 1h','items',null,'profile_highlight_1h:1',null,null,10,4.407,null),
('free',7,'Comment Highlight','items',null,'comment_highlight:1',null,null,10,4.407,null),
('free',8,'15 coins','coins',15,'',null,null,15,2.801,null),
('free',9,'Special Comment Color','items',null,'comment_color:1',null,null,15,2.801,null),
('free',10,'Animated Like Effect','items',null,'animated_like:1',null,null,15,2.801,null),
('free',11,'20 coins','coins',20,'',null,null,20,2.031,null),
('free',12,'Profile Glow 1h','items',null,'profile_glow_1h:1',null,null,20,2.031,null),
('free',13,'Custom Chat Bubble Theme','items',null,'chat_bubble_theme:1',null,null,20,2.031,null),
('free',14,'Special Reaction Pack','items',null,'reaction_pack:1',null,null,20,2.031,null),
('free',15,'Custom Profile Ring','items',null,'profile_ring:1',null,null,25,1.583,null),
('free',16,'Username Glow 24h','items',null,'username_glow_24h:1',null,null,25,1.583,null),
('free',17,'Post Border Effect','items',null,'post_border:1',null,null,25,1.583,null),
('free',18,'30 coins','coins',30,'',null,null,30,1.291,null),
('free',19,'Story Highlight Effect','items',null,'story_highlight:1',null,null,30,1.291,null),
('free',20,'Profile Background Theme','items',null,'profile_background:1',null,null,30,1.291,null),
('free',21,'Exclusive Emoji Pack','items',null,'emoji_pack:1',null,null,30,1.291,null),
('free',22,'50 coins','coins',50,'',null,null,50,0.73,null),
('free',23,'Free 100-coin spin ticket','ticket',null,'','spin_100',1,70,0.6,null),
('free',24,'100 coins','coins',100,'',null,null,100,0.2,null),
('free',25,'200 coins','coins',200,'',null,null,200,0.05,null),
('spin_100',1,'20 coins','coins',20,'',null,null,20,4.507,null),
('spin_100',2,'30 coins','coins',30,'',null,null,30,4.507,null),
('spin_100',3,'50 coins','coins',50,'',null,null,50,4.507,null),
('spin_100',4,'75 coins','coins',75,'',null,null,75,4.507,19.211),
('spin_100',5,'100 coins','coins',100,'',null,null,100,4.507,13.878),
('spin_100',6,'150 coins','coins',150,'',null,null,150,4.507,8.775),
('spin_100',7,'200 coins','coins',200,'',null,null,200,4.507,6.339),
('spin_100',8,'Animated Profile Ring','items',null,'animated_profile_ring:1',null,null,35,4.507,null),
('spin_100',9,'Chat Background Theme','items',null,'chat_background:1',null,null,35,4.507,null),
('spin_100',10,'Profile Entrance Animation','items',null,'profile_entrance_animation:1',null,null,40,4.507,null),
('spin_100',11,'Post Highlight 1h','items',null,'post_highlight_1h:1',null,null,40,4.507,null),
('spin_100',12,'Reel Highlight 1h','items',null,'reel_highlight_1h:1',null,null,40,4.507,null),
('spin_100',13,'Profile Visitor Insights 24h','items',null,'visitor_insights_24h:1',null,null,40,4.507,null),
('spin_100',14,'Profile Spotlight 1h','items',null,'profile_spotlight_1h:1',null,null,50,4.507,null),
('spin_100',15,'Premium Sticker Pack','items',null,'sticker_pack:1',null,null,50,4.507,null),
('spin_100',16,'Post Boost','items',null,'post_boost:1',null,null,60,4.507,null),
('spin_100',17,'Custom Profile Badge','items',null,'custom_profile_badge:1',null,null,70,4.507,null),
('spin_100',18,'Animated Name Effect','items',null,'animated_name:1',null,null,75,4.507,19.211),
('spin_100',19,'Post Spotlight 6h','items',null,'post_spotlight_6h:1',null,null,80,4.507,17.859),
('spin_100',20,'Profile Spotlight 24h','items',null,'profile_spotlight_24h:1',null,null,100,4.507,13.878),
('spin_100',21,'Free 100-coin spin ticket','ticket',null,'','spin_100',1,70,4.507,null),
('spin_100',22,'10 coins','coins',10,'',null,null,10,4.503,null),
('spin_100',23,'300 coins','coins',300,'',null,null,300,0.6,0.6),
('spin_100',24,'500 coins','coins',500,'',null,null,500,0.2,0.2),
('spin_100',25,'1,000 coins','coins',1000,'',null,null,1000,0.05,0.049),
('spin_500',1,'150 coins','coins',150,'',null,null,150,4.507,null),
('spin_500',2,'200 coins','coins',200,'',null,null,200,4.507,null),
('spin_500',3,'250 coins','coins',250,'',null,null,250,4.507,null),
('spin_500',4,'300 coins','coins',300,'',null,null,300,4.507,null),
('spin_500',5,'400 coins','coins',400,'',null,null,400,4.507,18.1),
('spin_500',6,'500 coins','coins',500,'',null,null,500,4.507,13.935),
('spin_500',7,'600 coins','coins',600,'',null,null,600,4.507,11.253),
('spin_500',8,'800 coins','coins',800,'',null,null,800,4.507,8.032),
('spin_500',9,'1,000 coins','coins',1000,'',null,null,1000,4.507,6.184),
('spin_500',10,'Post Boost Plus','items',null,'post_boost_plus:1',null,null,100,4.507,null),
('spin_500',11,'7-Day Profile Glow','items',null,'profile_glow_7d:1',null,null,120,4.507,null),
('spin_500',12,'Premium Profile Frame','items',null,'premium_profile_frame:1',null,null,130,4.507,null),
('spin_500',13,'Premium Creator Badge','items',null,'creator_badge:1',null,null,150,4.507,null),
('spin_500',14,'Post Spotlight 24h','items',null,'post_spotlight_24h:1',null,null,150,4.507,null),
('spin_500',15,'Reel Spotlight 24h','items',null,'reel_spotlight_24h:1',null,null,150,4.507,null),
('spin_500',16,'7-Day Discovery Boost','items',null,'discovery_boost_7d:1',null,null,180,4.507,null),
('spin_500',17,'Premium Profile Theme Bundle','items',null,'profile_theme_bundle:1',null,null,200,4.507,null),
('spin_500',18,'Creator Promotion Bundle','items',null,'creator_promo_bundle:1',null,null,250,4.507,null),
('spin_500',19,'Marketplace Promotion Bundle','items',null,'market_promo_bundle:1',null,null,300,4.507,null),
('spin_500',20,'Blink VIP 10 days','items',null,'blink_vip_10d:1',null,null,350,4.507,21.167),
('spin_500',21,'Free 500-coin spin ticket','ticket',null,'','spin_500',1,360,4.507,20.479),
('spin_500',22,'100 coins','coins',100,'',null,null,100,4.503,null),
('spin_500',23,'1,500 coins','coins',1500,'',null,null,1500,0.6,0.6),
('spin_500',24,'2,500 coins','coins',2500,'',null,null,2500,0.2,0.2),
('spin_500',25,'5,000 coins','coins',5000,'',null,null,5000,0.05,0.05),
('spin_1000',1,'300 coins','coins',300,'',null,null,300,4.507,null),
('spin_1000',2,'400 coins','coins',400,'',null,null,400,4.507,null),
('spin_1000',3,'500 coins','coins',500,'',null,null,500,4.507,null),
('spin_1000',4,'600 coins','coins',600,'',null,null,600,4.507,null),
('spin_1000',5,'800 coins','coins',800,'',null,null,800,4.507,23.879),
('spin_1000',6,'1,000 coins','coins',1000,'',null,null,1000,4.507,14.831),
('spin_1000',7,'1,200 coins','coins',1200,'',null,null,1200,4.507,10.05),
('spin_1000',8,'1,500 coins','coins',1500,'',null,null,1500,4.507,6.242),
('spin_1000',9,'2,000 coins','coins',2000,'',null,null,2000,4.507,3.378),
('spin_1000',10,'Premium Profile Frame','items',null,'premium_profile_frame:1',null,null,130,4.507,null),
('spin_1000',11,'Premium Creator Badge','items',null,'creator_badge:1',null,null,150,4.507,null),
('spin_1000',12,'7-Day Discovery Boost','items',null,'discovery_boost_7d:1',null,null,180,4.507,null),
('spin_1000',13,'Creator Promotion Bundle','items',null,'creator_promo_bundle:1',null,null,250,4.507,null),
('spin_1000',14,'Marketplace Promotion Bundle','items',null,'market_promo_bundle:1',null,null,300,4.507,null),
('spin_1000',15,'Blink VIP 10 days','items',null,'blink_vip_10d:1',null,null,350,4.507,null),
('spin_1000',16,'3x Post Boost Plus','items',null,'post_boost_plus:3',null,null,300,4.507,null),
('spin_1000',17,'Creator Mega Bundle (badge + promo + theme)','items',null,'creator_badge:1,creator_promo_bundle:1,profile_theme_bundle:1',null,null,600,4.507,null),
('spin_1000',18,'Market Mega Bundle (2x promo + seller spotlight)','items',null,'market_promo_bundle:2,market_seller_spotlight:1',null,null,690,4.507,null),
('spin_1000',19,'Blink VIP 30 days (3x 10-day)','items',null,'blink_vip_10d:3',null,null,1050,4.507,13.364),
('spin_1000',20,'Free 1,000-coin spin ticket','ticket',null,'','spin_1000',1,750,4.507,27.406),
('spin_1000',21,'2x free 500-coin spin tickets','ticket',null,'','spin_500',2,720,4.507,null),
('spin_1000',22,'200 coins','coins',200,'',null,null,200,4.503,null),
('spin_1000',23,'3,000 coins','coins',3000,'',null,null,3000,0.6,0.6),
('spin_1000',24,'5,000 coins','coins',5000,'',null,null,5000,0.2,0.2),
('spin_1000',25,'10,000 coins','coins',10000,'',null,null,10000,0.05,0.05)
on conflict (tier, sort_order) do nothing;

create or replace function private.blink_rand() returns double precision
language sql volatile set search_path = '' as $$
  select (('x' || substr(replace(gen_random_uuid()::text, '-', ''), 1, 13))::bit(52)::bigint)::double precision / 4503599627370496.0
$$;

create or replace function private.blink_spin_move_coins(p_user uuid, p_delta bigint, p_kind text, p_name text, p_meta jsonb)
returns bigint language plpgsql security definer set search_path = '' as $$
declare v_bal bigint;
begin
  insert into public.user_balances(user_id, spendable_coin_balance, updated_at) values (p_user, 0, now()) on conflict (user_id) do nothing;
  update public.user_balances set spendable_coin_balance = spendable_coin_balance + p_delta, updated_at = now()
   where user_id = p_user and spendable_coin_balance + p_delta >= 0
  returning floor(spendable_coin_balance)::bigint into v_bal;
  if v_bal is null then raise exception 'INSUFFICIENT_COINS'; end if;
  perform set_config('blink.coin_sync_bypass', '1', true);
  insert into public.game_profiles(user_id, coins, updated_at) values (p_user, v_bal, now())
    on conflict (user_id) do update set coins = excluded.coins, updated_at = now();
  perform set_config('blink.coin_sync_bypass', '0', true);
  insert into public.blink_coin_transactions(user_id, kind, item_name, amount, balance_after, metadata)
    values (p_user, p_kind, p_name, p_delta, v_bal, p_meta);
  return v_bal;
end $$;

create or replace function public.get_blink_spin_wheels()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
  v_user uuid := auth.uid(); v_local timestamp := (now() at time zone 'Africa/Lagos');
  v_day date := (now() at time zone 'Africa/Lagos')::date; v_state public.blink_spin_state%rowtype;
  v_lucky boolean := extract(hour from (now() at time zone 'Africa/Lagos')) = 0;
begin
  if v_user is null then raise exception 'AUTH_REQUIRED' using errcode = '42501'; end if;
  select * into v_state from public.blink_spin_state where user_id = v_user;
  return jsonb_build_object(
    'lagos_date', v_day,
    'lucky_hour', jsonb_build_object('active', v_lucky,
      'ends_at', ((date_trunc('day', v_local) + interval '1 hour') at time zone 'Africa/Lagos'),
      'next_start', (date_trunc('day', v_local) + interval '1 day') at time zone 'Africa/Lagos'),
    'free_available', coalesce(v_state.last_free_day, date '1970-01-01') < v_day,
    'next_free_at', ((v_day + 1)::timestamp at time zone 'Africa/Lagos'),
    'streak_days', coalesce(v_state.streak_days, 0),
    'tickets', coalesce((select jsonb_object_agg(t.tier, t.quantity) from public.blink_spin_tickets t where t.user_id = v_user and t.quantity > 0), '{}'::jsonb),
    'pity', coalesce(v_state.pity, '{}'::jsonb),
    'wheels', (select jsonb_agg(jsonb_build_object('tier', w.tier,
        'cost', case w.tier when 'free' then 0 when 'spin_100' then 100 when 'spin_500' then 500 else 1000 end,
        'prizes', (select jsonb_agg(jsonb_build_object('id', p.id, 'label', p.label, 'kind', p.kind, 'value', p.value_coins,
            'chance', p.weight, 'lucky_chance', p.lucky_weight) order by p.weight desc, p.sort_order)
          from public.blink_spin_prizes p where p.tier = w.tier and p.active)) order by w.ord)
      from (values ('free', 1), ('spin_100', 2), ('spin_500', 3), ('spin_1000', 4)) as w(tier, ord))
  );
end $$;

create or replace function public.spin_blink_wheel(p_tier text, p_use_ticket boolean default false)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := auth.uid(); v_local timestamp := (now() at time zone 'Africa/Lagos'); v_day date := (now() at time zone 'Africa/Lagos')::date;
  v_cost integer; v_lucky boolean; v_state public.blink_spin_state%rowtype; v_pity integer; v_pity_on boolean; v_source text;
  v_pid uuid; v_prize public.blink_spin_prizes%rowtype; v_roll double precision := private.blink_rand(); v_balance bigint;
  v_spun integer; v_part text; v_cat text; v_qty integer; v_status text; v_streak integer; v_streak_reward boolean := false; v_tmp integer;
begin
  if v_user is null then raise exception 'AUTH_REQUIRED' using errcode = '42501'; end if;
  v_cost := case p_tier when 'free' then 0 when 'spin_100' then 100 when 'spin_500' then 500 when 'spin_1000' then 1000 else null end;
  if v_cost is null then raise exception 'INVALID_TIER'; end if;
  perform pg_advisory_xact_lock(hashtextextended('blink_spin:' || v_user::text, 0));
  insert into public.blink_spin_state(user_id) values (v_user) on conflict do nothing;
  select * into v_state from public.blink_spin_state where user_id = v_user for update;
  v_lucky := v_cost > 0 and extract(hour from v_local) = 0;
  if p_tier = 'free' then
    if p_use_ticket then raise exception 'INVALID_TIER'; end if;
    if v_state.last_free_day = v_day then raise exception 'FREE_SPIN_USED'; end if;
    v_source := 'free';
  else
    if v_lucky then
      select count(*) into v_spun from public.blink_spin_history where user_id = v_user and lucky_hour and spun_at > now() - interval '1 hour';
      if v_spun >= 5 then raise exception 'LUCKY_HOUR_LIMIT'; end if;
    end if;
    if p_use_ticket then
      update public.blink_spin_tickets set quantity = quantity - 1 where user_id = v_user and tier = p_tier and quantity > 0 returning quantity into v_tmp;
      if not found then raise exception 'NO_TICKET'; end if;
      v_source := 'ticket';
    else
      v_balance := private.blink_spin_move_coins(v_user, -v_cost, 'SPIN_COST', 'Spin wheel ' || p_tier, jsonb_build_object('tier', p_tier));
      v_source := 'coins';
    end if;
  end if;
  v_pity := coalesce((v_state.pity->>p_tier)::integer, 0);
  v_pity_on := v_cost > 0 and v_pity >= 10;
  select q.id into v_pid from (
    select r.id, sum(r.w) over (order by r.sort_order, r.id) as cum, sum(r.w) over () as tot
      from (select id, sort_order, case when v_lucky then lucky_weight else weight end as w
              from public.blink_spin_prizes
             where tier = p_tier and active and (not v_lucky or lucky_weight is not null) and (not v_pity_on or value_coins >= v_cost)) r
  ) q where q.cum >= v_roll * q.tot order by q.cum limit 1;
  if v_pid is null then raise exception 'NO_PRIZES_CONFIGURED'; end if;
  select * into v_prize from public.blink_spin_prizes where id = v_pid;
  if v_prize.kind = 'coins' then
    v_balance := private.blink_spin_move_coins(v_user, v_prize.coins, 'SPIN_PRIZE', v_prize.label, jsonb_build_object('tier', p_tier, 'prize_id', v_prize.id));
  elsif v_prize.kind = 'ticket' then
    insert into public.blink_spin_tickets(user_id, tier, quantity) values (v_user, v_prize.ticket_tier, v_prize.ticket_qty)
      on conflict (user_id, tier) do update set quantity = public.blink_spin_tickets.quantity + excluded.quantity;
  else
    foreach v_part in array string_to_array(v_prize.items_spec, ',') loop
      v_cat := split_part(v_part, ':', 1); v_qty := greatest(1, nullif(split_part(v_part, ':', 2), '')::integer);
      select case when c.item_type = 'PERMANENT' then 'PERMANENT' else 'AVAILABLE' end into v_status from public.blink_store_catalog c where c.id = v_cat;
      if v_status is null then raise exception 'UNKNOWN_CATALOG_ITEM'; end if;
      insert into public.blink_inventory(user_id, catalog_id, quantity, status, metadata)
        values (v_user, v_cat, v_qty, v_status, jsonb_build_object('source', 'spin_wheel', 'tier', p_tier, 'prize_id', v_prize.id));
    end loop;
  end if;
  if v_cost > 0 then
    v_pity := case when v_prize.value_coins >= v_cost then 0 else v_pity + 1 end;
    update public.blink_spin_state set pity = jsonb_set(pity, array[p_tier], to_jsonb(v_pity), true), updated_at = now() where user_id = v_user;
  else
    v_streak := case when v_state.streak_last_day = v_day - 1 then v_state.streak_days + 1 else 1 end;
    if v_streak >= 7 then
      insert into public.blink_spin_tickets(user_id, tier, quantity) values (v_user, 'spin_100', 1)
        on conflict (user_id, tier) do update set quantity = public.blink_spin_tickets.quantity + 1;
      v_streak_reward := true; v_streak := 0;
    end if;
    update public.blink_spin_state set last_free_day = v_day, streak_days = v_streak, streak_last_day = v_day, updated_at = now() where user_id = v_user;
  end if;
  insert into public.blink_spin_history(user_id, tier, prize_id, prize_label, cost_coins, value_coins, source, lucky_hour, pity_applied, spin_day)
    values (v_user, p_tier, v_prize.id, v_prize.label, case when v_source = 'coins' then v_cost else 0 end, v_prize.value_coins, v_source, v_lucky, v_pity_on, v_day);
  select coalesce(floor(spendable_coin_balance), 0)::bigint into v_balance from public.user_balances where user_id = v_user;
  return jsonb_build_object('prize', jsonb_build_object('id', v_prize.id, 'label', v_prize.label, 'kind', v_prize.kind, 'value', v_prize.value_coins,
      'coins', v_prize.coins, 'items_spec', v_prize.items_spec, 'ticket_tier', v_prize.ticket_tier, 'ticket_qty', v_prize.ticket_qty),
    'balance', coalesce(v_balance, 0), 'lucky_hour', v_lucky, 'pity_applied', v_pity_on, 'source', v_source,
    'streak_reward', v_streak_reward, 'streak_days', case when p_tier = 'free' then v_streak else null end);
end $$;

revoke all on function private.blink_rand() from public, anon, authenticated;
revoke all on function private.blink_spin_move_coins(uuid, bigint, text, text, jsonb) from public, anon, authenticated;
revoke all on function public.get_blink_spin_wheels() from public, anon;
revoke all on function public.spin_blink_wheel(text, boolean) from public, anon;
grant execute on function public.get_blink_spin_wheels(), public.spin_blink_wheel(text, boolean) to authenticated;
notify pgrst, 'reload schema';
commit;
