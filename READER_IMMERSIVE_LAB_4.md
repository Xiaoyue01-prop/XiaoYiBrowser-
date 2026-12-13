# Reader Immersive Lab 4 — visible HUD

Lab 3 only emitted logcat messages; Lab 4 adds a passive on-screen readout at the top right of the Reader surface. It is a sibling of the article BlurTarget, not part of the scroll content. It is shown on entry, updates every 250ms even without selection, and is removed with Reader. No debug gate; available in both debug and release. Existing logcat trace remains.

Reproduce the stall and hold for three seconds; screenshot or record the HUD while held. All geometry is in physical pixels. `still` measures sampled time since selection offsets or scrollY last changed; it does not indicate whether a drag is active. `End~` estimates the text endpoint, not the system popup handle. `Window touch` and `cancel` cover Activity-delivered touch events only, and cannot prove that a system gesture captured the drag. `vis` is the global visible rect bottom and may be in a different coordinate origin from screen-space view bottom. No article text is included.

No changes to immersive mode, toolbar removal, insets policy, scroll geometry, selection or glass engine. The HUD is non-clickable and non-focusable, so it does not claim touch input; it does visually cover a small portion of the article. Source-level checks only; no Android SDK/device in editing environment.
