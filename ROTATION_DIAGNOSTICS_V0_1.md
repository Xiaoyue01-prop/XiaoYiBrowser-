# Summit · Rotation Diagnostics V0.1 (historical)

Superseded by ROTATION_DIAGNOSTICS_V0_2.md. V0.2 uses the in-app Rotation Lab instead of ADB.

Baseline: Summit-Liquid-Fusion-V1.zip. Passive observation only. No change to orientation policy, rotationAnimation, window flags, spring, shader, Rail state or WebView. Debug build enables the probe by default; trial/release only enables it if log.tag.SummitRotation is DEBUG or more verbose when Activity starts/resumes. No sensor collection when Activity is paused. No URLs, text, screenshots, browsing data or network upload.

## Run on Honor / Android

1. Build through existing CI. Install an APK signed with the same key as the installed app (do not uninstall merely to test; uninstall can lose browser data). Debug artifact or trial artifact with explicit opt-in below.
2. Connect existing ADB session. For release/trial, run `adb shell setprop log.tag.SummitRotation DEBUG`. If necessary send the app to background, reopen and unlock. Debug also supports this command, but does not require it.
3. Start a filtered capture in Termux: `adb logcat -T 1 -v brief -s SummitRotation:I > ~/storage/downloads/Summit-Rotation-Log.txt`. Keep capture running while testing. Do not clear global logcat.
4. Open Summit on a long scrollable page. Turn on system auto-rotate if it is off. Keep keyboard closed and toolbar visible. Hold portrait at rest ~2 s, slowly rotate landscape, hold ~2 s, return portrait, hold ~2 s. Repeat in both directions, then repeat at normal speed. Do 2–3 tilt-and-return trials without an actual rotation. Test without screen recording first, then repeat with recording if desired; recording can alter timings.
5. In landscape, scroll to hide Rail, wait ~2 s, scroll to show it, wait ~2 s. Repeat at least five times. Avoid rapid reversal for baseline durations; separate reversal trials optional.
6. Stop capture (Ctrl+C), send Summit-Rotation-Log.txt back. Optional: `python3 tools/rotation_report.py ~/storage/downloads/Summit-Rotation-Log.txt` from the source repository. The raw log is the authoritative result. If no START marker, background and reopen/unlock while capture is running. For trial/release disable the opt-in afterward: `adb shell setprop log.tag.SummitRotation INFO`, then background/reopen. Debug remains enabled by design.

## Meaning of events

- All timestamps `t_us` use elapsedRealtimeNanos / 1000. Differences divided by 1000 yield ms; callback delivery time, not sensor hardware event time.
- SENSOR: raw OrientationEventListener angle, logged at coarse 15° bands with 30 ms rate limit and movement heartbeat. Thresholds may be skipped; no claim about system rotation threshold. SENSOR_UNKNOWN means no reliable angle.
- DISPLAY_CALLBACK: first observed display callback for each different display rotation (ignores refresh-only callbacks). rot 0/1/2/3 are Surface rotation constants. CONFIG_ENTER / CONFIG_EXIT bracket existing activity config handling up through applyInsets. Configuration callbacks may also be unrelated to rotation. DISMISS_ENTER / DISMISS_EXIT: existing UI reset. DOCK_EDGE: new toolbar dock. ROOT_LAYOUT_ENTER / ROOT_LAYOUT_EXIT: root dimensions changed, may be multiple layout passes.
- PRE_DRAW: first pre-draw callback after observed display/config/size event(s), with reason and size. FRAME_COMMIT: callback for HWUI frame submitted to swap chain, not physical display presentation. Sample IDs pair the two; a commit may be absent if view detached or no frame committed. Nothing forces a redraw.
- RAIL_REQUEST / RAIL_SETTLED: existing Rail request to accepted morph completion; opening extra stretch happens afterward. RAIL_INTERRUPTED and RAIL_SNAP are incomplete morphs; exclude from settled duration averages. FUSION_LAYER_ON/OFF: shared optical layer visibility change (can occur multiple times during one request), not GPU presentation. Seed preparation can be included in request time.

## Limits

This is not a system WindowManager/SurfaceFlinger trace. Cannot identify exactly when the old screen snapshot was captured, when OS rotation starts/ends, or prove a safe pre-rotation window. For those use a synchronized video or Android system trace; don't treat sensor-to-app-callback time as guaranteed usable lead time. Sensor/log callbacks add a small amount of diagnostic overhead. Grouped report assumes separated turns at least 2 seconds apart; it is not reliable for overlapping turns or configuration-only resize. No test-device result is included in this ZIP.
