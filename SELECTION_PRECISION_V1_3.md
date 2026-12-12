# Selection Precision V1.3 — Native scroll isolation

Baseline: Summit-Selection-Precision-V1.2-NativeToolbarFix.zip. V1.2 was reported to suppress the duplicate OEM toolbar, but edge dragging still does not scroll the page on Honor. Chrome on the same device does scroll. Chrome and the system WebView are not necessarily equivalent.

## Candidate change
The TabWebViewConfigurator scroll callback previously called setBarHidden() during active native selection. That can trigger updateBottomReserve(), layout/inset work, and website adjustments. V1.3 skips that automatic chrome update only while the selected WebView owns an active ActionMode. The existing address pill state remains unchanged; normal scroll resumes automatic changes after selection ends. No custom scrolling, gesture injection, selection JS, changes to the native toolbar parking mechanism, or speed limits are introduced. This is a conservative isolation change, not a verified restoration of native auto-scroll.

## Verification
23/23 host Kotlin policy checks passed, including five new checks for the scroll guard. The host does not have Android SDK/ADB/emulator, so APK compilation, physical handle dragging, scroll speed and actual restoration remain unverified. No claim of successful native auto-scroll is made.

## Device test / Codex handoff if needed
1. Build with the existing project CI and retain V1.2 for comparison. On the same Honor device and long article, compare V1.2 and V1.3: drag either handle toward both viewport edges, hold briefly, move away, release. Test expanded/compact address pill, zoom, portrait/landscape, copy and translate. Confirm no duplicate native menu and that ordinary scrolling still changes chrome after ending selection.
2. If V1.3 fails, create a debug-only plain Android WebView fixture (same provider, same long local HTML, same approximate view dimensions and insets, no bridge or custom ActionMode). Compare actual native handle autoscroll against Summit. Record provider package/version and scroll offsets only, not selected text, URLs, or private content.
3. If plain WebView scrolls, isolate Summit's custom ActionMode parking vs ordinary native content rect, layout/insets and edge script separately. Use temporary diagnostic variants; preserve the V1.2 toolbar suppression in production unless a verified replacement exists. Do not treat native handle PopupWindow events as Activity touch events.
4. If plain WebView also fails, report provider limitation before proposing an alternative. Do not add timer-based guessed scroll, reflection, synthetic gestures or JS replacement selection. Do not attempt speed adjustment until native scrolling is verified.
5. Run the existing policy checks and Android build. Report exactly what ran and what is not verified.
