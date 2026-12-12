# Notify Me Live Update DEMO — StablePhase

Local-only sample, available in release builds. Uses the production notification builder, channel, small icon, static Nebula LargeIcon and transparent opening relay. No website, WebView prefetch, AI or backend request is initiated by the demo; opening the ordinary browser may run its normal startup tasks.

## Test on Android 16+
1. Menu > Cài đặt > Test Live Update > Gửi mẫu (or use the DEMO button in Notify Me). Grant notifications permission if needed.
2. Return home, inspect the chip `129 mới` and expanded notification. Verify Nebula placement and promotion status. No app-specified notification expiry.
3. Tap Xem ngay: the same ID, small/large icons, short critical text, flags, channel and actions are retained. Only content text changes to `Đang chuẩn bị…`. The local relay simulates preparation for 3 seconds, then opens Summit normally (not a real chapter; existing lock policy remains). No visible ready stage.
4. Post again, disable Wi-Fi and mobile data (including any other internet-capable network), then tap Xem ngay. The demo checks local connectivity only and displays `Kết nối gián đoạn`, changing Xem ngay to `Thử lại` with the same PendingIntent. Restore connectivity and retry.
5. Xem sau saves only the existing demo sample and cancels the card, even during preparation. Hủy mẫu cancels; repost creates a new sample session so stale actions cannot update or cancel it.
6. Check `FLAG_PROMOTED_ONGOING` via the test dialog; logcat tag `SummitNotifyDemo` records the eligibility at text update. Record whether the chip remains visible during the relay. If the LargeIcon is missing, misplaced or breaks promotion on MagicOS, stop trying to force the layout; it is OEM-controlled. No animation is added.

The demo simulates success at 3 seconds and local offline failure; it does not measure the real 5-second prefetch timeout or simulate HTTP errors. Build and OEM rendering require verification on Android.
