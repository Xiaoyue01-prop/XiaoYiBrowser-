# Summit Selection Precision V1

Baseline: Summit-Smart-Organizer-V1.1.2-TopicFix.zip. No change to organizer, theme, menu actions, build configuration or dependencies.

## Changes
- Shared DOM classifier checks the glyph range under the touch, editing targets, images, compact link labels and linked cards. Card title/prose and long inline link text are selection-first. A compact link label or explicit URL remains a link. Unknown DOM target falls through to Chromium; old speculative anchor resolution is removed. Native and JS menu paths guard active selection and use the existing real-touch gate. JS bridge origin/schema/rate checks remain unchanged.
- WebView CSS coordinates use WebView.scale directly, with density as fallback. Device page zoom / visual viewport behavior requires on-device validation.
- SelectionPillController retains native ActionMode and handles. Transient geometry, offscreen selection, unavailable menu items and insufficient room hide only the pill. A selection spanning the viewport can place the pill at the visible top margin. Native selection lifetime still ends on legitimate lifecycle/focus/allowed-state changes or native destruction.
- The pill hides on observed non-pill touch and changes to the selection rectangle/scroll geometry. Reappears after a 240ms quiet interval and touch release when Activity receives the stream. For handles in native popup windows, geometry stability is a heuristic: a motionless hold may allow the pill to return early. No synthetic touch, custom handle or custom autoscroll is injected.
- MainActivity disables competing pull-to-refresh and tab-swipe tracking while selection is active. Reader uses the same pill policy and observes Activity touches.

## Reproducible host checks
From Summit root:
```
python tools/selection-precision/dom_simulation.py
kotlinc app/src/main/java/com/example/webedge/SelectionPrecisionPolicy.kt tools/selection-precision/PolicySimulation.kt -include-runtime -d /tmp/selection-policy.jar
java -jar /tmp/selection-policy.jar
```
DOM checks use real headless desktop Chromium, including browser-generated trusted contextmenu events; this does not simulate Android native handle drag. The Kotlin simulation runs the actual timing and placement helpers. Results: 16/16 DOM checks, 13/13 Kotlin policy checks. Kotlin script constants also compiled independently. No Android SDK, Gradle, ADB or emulator available in this environment; app compile, actual long-press and native autoscroll are not verified. Device tests should cover linked cards, text in cross-origin frames, pinch zoom, scrolling while dragging handles, holding a stationary handle, Select All, Copy/Paste/Translate, Reader, and landscape. If Chromium refuses native text selection inside a link even after both Summit menu paths yield, additional device-specific work is needed.
