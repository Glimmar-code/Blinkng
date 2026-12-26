# Blink native voice and video calls

Blink uses WebRTC for one-to-one voice and video media, Supabase for authenticated call state/signaling, and FCM for incoming-call delivery.

## Production requirements

- Keep the Supabase project URL/publishable client key in the normal app configuration. Never ship a service-role key in the APK.
- Android requests short-lived TURN credentials from the authenticated `call-turn-credentials` Supabase Edge Function. The request is best-effort and bounded; a missing or unavailable relay falls back to public STUN so it cannot stall local media startup.
- Production relay setup requires a TURN provider/server that supports Coturn REST shared-secret authentication (HMAC-SHA1). In Supabase Dashboard → Edge Functions → Secrets, configure `TURN_URLS` (comma-separated `turn:`/`turns:` URLs), `TURN_SHARED_SECRET` (the provider/server shared secret), and optionally `TURN_TTL_SECONDS=600`. Do not put the shared secret, fixed TURN usernames or passwords in Android BuildConfig, source control, or the APK.
- Keep `FIREBASE_SERVICE_ACCOUNT_JSON` only in Supabase Edge Function Secrets for `send-call-notification`; never place that credential in Android source or BuildConfig. The function must have this secret to deliver incoming-call FCM alerts.
- Android 13+ users must grant notification permission for incoming-call notifications.
- Voice calls require microphone permission. Video calls require microphone and camera permission.
- Android foreground-service runtime types must match the active call: microphone for voice, microphone + camera for video.
- WebRTC signaling writes are serialized and incoming signals are reconciled from the database so out-of-order Realtime delivery cannot skip SDP.
- If the caller stays on `Calling…`, first confirm a row appears in `public.calls`. If there is no row, the installed build is not reaching this Supabase project (check the installed app version and backend URL). If the row exists but the recipient never rings, inspect `send-call-notification`, `call_push_dispatches`, the recipient's active `fcm_tokens`, and Android notification permission before investigating ICE/TURN.
- Remote ICE candidates are buffered until the remote SDP is installed.
- The call media client acquires voice-communication audio focus for the active call and releases it during cleanup.

## Verification

Before release, test calls between two physical devices on Wi-Fi, Wi-Fi-to-mobile-data, and mobile-data-to-mobile-data. Cover app foreground/background, locked-screen incoming calls, decline/cancel/missed calls, speaker/mute/camera switching, network handoff, and call teardown.
