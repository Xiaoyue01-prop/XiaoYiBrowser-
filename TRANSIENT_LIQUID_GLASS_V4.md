# Summit transient liquid glass V4

Baseline: Summit-Status-Bar-Download-LiquidGlass-V3.zip.
All Summit DropletMotion surfaces now use the V3 in-place moving contour for clipping, rim and optical shader, with shared early content reveal and role-specific spring/material tuning. The spring response is not an exact animation duration.

| Preset | Pop response | Open response | Close response | Overlap delay | Optical blur |
| --- | --- | --- | --- | --- | --- |
| Toast | 250 ms | 400 ms | 300 ms | 85 ms | 3.5 dp |
| Banner | 340 ms | 600 ms | 460 ms | 130 ms | 5 dp |
| Dialog | 300 ms | 540 ms | 400 ms | 100 ms | 5 dp |

Call sites: download confirmation; in-app toast (including undo); Reader suggestion; translation choice; Reader speech preparation; GlassDialogController (permissions, JS dialogs, auth, styled confirmations and choice dialogs in browser/sheets); Reader speed/timer now use GlassDialogController instead of native AlertDialog. Reader speech feedback uses its own in-window ToastController while Reader is active. System toasts used from services, fallback paths, debug tooling or separate windows remain native. Bottom sheets, OS permission UI, origin transitions (pill, Orb, menu, tab switcher) remain unchanged. Translation actions remove the banner synchronously before capture, and lifecycle/security teardown is immediate. Reader suggestion still settles before handing its origin to Reader.

Validation: 12 pure Kotlin geometry tests executed with local lightweight JUnit assertion adapter. No Android SDK/Gradle available; APK compilation, IME behavior, touch handling, actual shader rendering and frame pacing still need device testing.
