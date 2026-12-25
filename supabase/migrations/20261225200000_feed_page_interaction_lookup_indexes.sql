-- Accelerate the page-scoped interaction lookups used to paint feed cards.
-- Keep the existing user/created indexes for timelines and ranking; these indexes
-- serve the separate (user_id, post_id IN (...)) page hydration predicate.
begin;
set local lock_timeout = '5s';
set local statement_timeout = '90s';

create index if not exists post_likes_user_post_page_idx
  on public.post_likes (user_id, post_id);

create index if not exists post_bookmarks_user_post_page_idx
  on public.post_bookmarks (user_id, post_id);

commit;
