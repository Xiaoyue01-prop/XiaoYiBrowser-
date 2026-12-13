# Reader Immersive Lab (based on Graphite V3.3)
Diagnostic build only. Reader skips toolbar construction and removes its 96dp bottom reserve. Actual system/cutout insets remain in effect. MainActivity hides both system bars while Reader is active and restores previous visibility and behavior when exiting. Android can reveal transient bars via an edge swipe; use system Back to exit (selection may close first). No selection code or WebView viewport policy changes.

Test on the same long article, with no active speech session: long press/select text, scroll with a separate gesture, then separately drag the selection handles. Repeat in both orientations. Compare with V3.3. A successful result does not isolate toolbar removal from immersive mode; an intermediate toolbar-free, navigation-visible control may be needed.

Optional ADB log: `adb logcat -s SummitReaderLab:D '*:S'`. Logs navigation visibility/insets, mandatory/system gesture insets, root size and activity-level ACTION_CANCEL (not proof of system interception). No selected text logged.

No Android build or physical-device runtime test performed here.
