-- Stage 5: close engagement and poll side-table audience bypasses.
-- The legacy SELECT policies on likes, reposts, shares, views, polls, poll
-- options and poll votes are broad. RESTRICTIVE policies compose with them.
-- Counts remain available through feed_posts; raw actor-level rows are visible
-- only when the viewer can read the parent post.
begin;

alter table public.post_likes enable row level security;
alter table public.post_reposts enable row level security;
alter table public.post_bookmarks enable row level security;
alter table public.post_shares enable row level security;
alter table public.post_views enable row level security;
alter table public.polls enable row level security;
alter table public.poll_options enable row level security;
alter table public.poll_votes enable row level security;
alter table public.comment_replies enable row level security;
alter table public.comment_likes enable row level security;

drop policy if exists post_likes_post_audience_guard on public.post_likes;
create policy post_likes_post_audience_guard
on public.post_likes as restrictive for select to authenticated
using (public.blink_can_view_feed_post(post_id));

drop policy if exists post_reposts_post_audience_guard on public.post_reposts;
create policy post_reposts_post_audience_guard
on public.post_reposts as restrictive for select to authenticated
using (public.blink_can_view_feed_post(post_id));

drop policy if exists post_bookmarks_post_audience_guard on public.post_bookmarks;
create policy post_bookmarks_post_audience_guard
on public.post_bookmarks as restrictive for select to authenticated
using (public.blink_can_view_feed_post(post_id));

drop policy if exists post_shares_post_audience_guard on public.post_shares;
create policy post_shares_post_audience_guard
on public.post_shares as restrictive for select to authenticated
using (public.blink_can_view_feed_post(post_id));

drop policy if exists post_views_post_audience_guard on public.post_views;
create policy post_views_post_audience_guard
on public.post_views as restrictive for select to authenticated
using (public.blink_can_view_feed_post(post_id));

drop policy if exists polls_post_audience_guard on public.polls;
create policy polls_post_audience_guard
on public.polls as restrictive for select to authenticated
using (public.blink_can_view_feed_post(post_id));

drop policy if exists poll_options_post_audience_guard on public.poll_options;
create policy poll_options_post_audience_guard
on public.poll_options as restrictive for select to authenticated
using (exists (
  select 1 from public.polls p
  where p.id = poll_options.poll_id
    and public.blink_can_view_feed_post(p.post_id)
));

drop policy if exists poll_votes_post_audience_guard on public.poll_votes;
create policy poll_votes_post_audience_guard
on public.poll_votes as restrictive for select to authenticated
using (exists (
  select 1 from public.polls p
  where p.id = poll_votes.poll_id
    and public.blink_can_view_feed_post(p.post_id)
));

drop policy if exists comment_replies_post_audience_guard on public.comment_replies;
create policy comment_replies_post_audience_guard
on public.comment_replies as restrictive for select to authenticated
using (exists (
  select 1 from public.comments c
  where c.id = comment_replies.comment_id
    and public.blink_can_view_feed_post(c.post_id)
));

drop policy if exists comment_likes_post_audience_guard on public.comment_likes;
create policy comment_likes_post_audience_guard
on public.comment_likes as restrictive for select to authenticated
using (exists (
  select 1 from public.comments c
  where c.id = comment_likes.comment_id
    and public.blink_can_view_feed_post(c.post_id)
));

commit;
