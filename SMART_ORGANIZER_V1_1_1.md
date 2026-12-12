# Smart Organizer V1.1.1
- Reuses GlassSystem.GlassSwitch for both settings instead of Android's platform Switch.
- Retains eligible public tabs with missing titles using saved title or hostname, without sending full URLs.
- Distinguishes insufficient eligible tabs, cloud errors and empty AI results. An empty successful AI result can produce a labeled, local exact-host proposal; transport/auth/schema failures remain errors. No automatic mutation.
- Preserves encrypted proposal storage; optional localFallback field is backward compatible. No Worker change, no change to 8-hour scheduling or private-tab exclusion.
- Worker organizer mock tests passed; 8 JVM tests passed against actual TabManager and OrganizerPolicy with Android/JUnit stubs. Android build, UI/animation and real Cloudflare AI not verified. Actual failure on user's device is not yet diagnosed without its error message.
