-- Expose an optional public reel poster for social previews.
-- Use to_jsonb(row) lookups so installations that do not yet have one of the
-- optional poster columns remain compatible.
begin;

create or replace function public.get_public_web_content(p_content_id uuid, p_content_type text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_post public.feed_posts%rowtype;
    v_author public.profiles%rowtype;
    v_type text := lower(btrim(coalesce(p_content_type, '')));
    v_images jsonb := '[]'::jsonb;
    v_video_thumbnail text := '';
    v_post_json jsonb;
begin
    if p_content_id is null or v_type not in ('post', 'reel') then
        return jsonb_build_object('available', false);
    end if;

    select fp.* into v_post
      from public.feed_posts fp
     where fp.id = p_content_id
       and fp.is_active = true
       and upper(coalesce(fp.audience, 'EVERYONE')) = 'EVERYONE'
       and (case when coalesce(fp.is_reel, false) then 'reel' else 'post' end) = v_type
       and not exists (
           select 1 from public.user_settings s
            where s.user_id = fp.user_id and coalesce(s.private_account, false) = true
       )
     limit 1;

    if not found then return jsonb_build_object('available', false); end if;
    select p.* into v_author from public.profiles p where p.id = v_post.user_id limit 1;

    v_post_json := to_jsonb(v_post);
    v_video_thumbnail := coalesce(
      nullif(v_post_json->>'video_thumbnail_url', ''),
      nullif(v_post_json->>'thumbnail_url', ''),
      nullif(v_post_json->>'poster_url', ''),
      ''
    );

    v_images := case
        when v_post.images is not null and cardinality(v_post.images) > 0 then to_jsonb(v_post.images)
        when nullif(v_post.image_url, '') is not null then jsonb_build_array(v_post.image_url)
        else '[]'::jsonb
    end;

    return jsonb_build_object(
        'available', true,
        'type', v_type,
        'id', v_post.id,
        'content', jsonb_build_object(
            'id', v_post.id,
            'type', v_type,
            'text', coalesce(v_post.text, ''),
            'caption', coalesce(v_post.caption, ''),
            'imageUrls', v_images,
            'videoUrl', coalesce(v_post.video_url, ''),
            'videoThumbnailUrl', v_video_thumbnail,
            'createdAt', v_post.created_at,
            'likeCount', coalesce(v_post.like_count, 0),
            'commentCount', coalesce(v_post.comment_count, 0),
            'shareCount', coalesce(v_post.share_count, 0),
            'repostCount', coalesce(v_post.repost_count, 0),
            'viewCount', coalesce(v_post.view_count, 0),
            'allowComments', coalesce(v_post.allow_comments, true),
            'hideLikes', coalesce(v_post.hide_likes, false),
            'altText', coalesce(v_post.alt_text, ''),
            'audioTitle', coalesce(v_post.audio_title, ''),
            'author', jsonb_build_object(
                'id', coalesce(v_author.id, v_post.user_id),
                'username', coalesce(v_author.username, ''),
                'fullName', coalesce(v_author.full_name, v_author.username, ''),
                'avatarUrl', coalesce(v_author.avatar_url, ''),
                'isVerified', coalesce(v_author.is_verified, false),
                'verificationBadge', coalesce(v_author.verification_badge, v_author.verification_tier::text, '')
            )
        )
    );
end;
$$;

revoke all on function public.get_public_web_content(uuid,text) from public, anon;
grant execute on function public.get_public_web_content(uuid,text) to anon, authenticated, service_role;

notify pgrst, 'reload schema';
commit;
