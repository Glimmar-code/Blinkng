-- Stage 9: prevent direct engagement writes against posts outside the caller's audience.
-- Restrictive checks compose with legacy write policies and do not grant new permissions.
begin;
drop policy if exists post_likes_insert_audience_guard on public.post_likes;
create policy post_likes_insert_audience_guard on public.post_likes as restrictive for insert to authenticated
with check (user_id = (select auth.uid()) and public.blink_can_view_feed_post(post_id));
drop policy if exists post_reposts_insert_audience_guard on public.post_reposts;
create policy post_reposts_insert_audience_guard on public.post_reposts as restrictive for insert to authenticated
with check (user_id = (select auth.uid()) and public.blink_can_view_feed_post(post_id));
drop policy if exists post_bookmarks_insert_audience_guard on public.post_bookmarks;
create policy post_bookmarks_insert_audience_guard on public.post_bookmarks as restrictive for insert to authenticated
with check (user_id = (select auth.uid()) and public.blink_can_view_feed_post(post_id));
drop policy if exists post_shares_insert_audience_guard on public.post_shares;
create policy post_shares_insert_audience_guard on public.post_shares as restrictive for insert to authenticated
with check (user_id = (select auth.uid()) and public.blink_can_view_feed_post(post_id));
drop policy if exists post_views_insert_audience_guard on public.post_views;
create policy post_views_insert_audience_guard on public.post_views as restrictive for insert to authenticated
with check (viewer_id = (select auth.uid()) and public.blink_can_view_feed_post(post_id));
drop policy if exists poll_votes_insert_audience_guard on public.poll_votes;
create policy poll_votes_insert_audience_guard on public.poll_votes as restrictive for insert to authenticated
with check (user_id = (select auth.uid()) and exists (select 1 from public.polls p where p.id = poll_votes.poll_id and public.blink_can_view_feed_post(p.post_id)));
drop policy if exists comment_replies_insert_audience_guard on public.comment_replies;
create policy comment_replies_insert_audience_guard on public.comment_replies as restrictive for insert to authenticated
with check (author_id = (select auth.uid()) and exists (select 1 from public.comments c where c.id = comment_replies.comment_id and public.blink_can_view_feed_post(c.post_id)));
drop policy if exists comment_likes_insert_audience_guard on public.comment_likes;
create policy comment_likes_insert_audience_guard on public.comment_likes as restrictive for insert to authenticated
with check (user_id = (select auth.uid()) and exists (select 1 from public.comments c where c.id = comment_likes.comment_id and public.blink_can_view_feed_post(c.post_id)));
commit;
