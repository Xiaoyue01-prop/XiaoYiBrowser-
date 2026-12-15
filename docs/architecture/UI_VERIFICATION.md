# Menu, glass and morph verification

The device gate applies to changes in rendering, gesture timing and presentation ownership. The available runner reported no connected Android device. The refactor extracts MenuTabs selection into a per-opening state object and adds a visibility probe. Grid layout, reflow, renderer, source visibility and animation callbacks follow their existing paths.

## MenuTabs ownership

| Concern | Current owner |
| --- | --- |
| Tabs and groups | TabManager, with current-mode/current-group lists and regular/private isolation |
| Grid packing | TabGridPacking, with per-opening selection in MenuTabSelection and close/reflow orchestration in TabSwitcherController.show |
| Thumbnail handoff | TabDestinationPreview and TabBackdrop, controlled by the opening/closing session |
| Backdrop | TabBackdrop controls live capture and the retained close frame. GlassSystem receives the resulting target. |
| Morph and interaction | LiquidMotionEngine/GlassMorphRenderer drive visuals. TabSwitcherController coordinates drawing order, selection, group popup and cancellation. |
| Orientation | MainActivity dismisses incompatible transient surfaces and the controller restores chrome for the new layout. |

## Glass inventory

| Surface | Examples |
| --- | --- |
| WebView-backed | AddressGlassView and page chrome sample the principal blur target. |
| Composite backdrop | MenuGlassBackdropView can sample the composed menu backdrop and use the Live Affine path. |
| Local optical | LocalGlassLens and optical controls apply local optical profiles. |
| Opaque | Views using explicit solid material, including surfaces with deliberate readability requirements. |
| Frozen | MenuTabs close retains a sampled frame instead of reading moving content. |
| Morph | GlassMorphRenderer drives the transient source and destination surface with its own geometry and content alpha. |

LiquidMotionEngine owns the source hide lease while a morph is active. Cancel and detach cleanup restore source state. MenuController chooses the real submenu origin, while ElasticPull and the backdrop consume presentation geometry. Retargeting the geometry and closing the submenu are distinct operations.

## Device runs

Install the debug app and instrumentation APK on a disposable API 36/37 install. Run these variants separately. Expect `INSTRUMENTATION_CODE: -1` and each probe's `PASS` line.

```sh
adb shell am instrument -w -e morph_source 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e menu_backdrop 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e live_affine_controls layered com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e optical_glass 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
```

Repeat the following with light and dark pages, both dock sides and both rotation directions. Collect a recording and frame timings if comparing performance.

- Pull in all eight directions, release fast and slowly, reverse mid-gesture, tap repeatedly, and press Back while opening and closing.
- Enter and exit MenuTabs repeatedly. Change group, private mode and multi-selection, close one tab and several tabs, and check card reflow, frozen close backdrop and thumbnail-to-WebView alignment.
- Open a submenu from a real button, press Back, reopen, rotate with the submenu opening or closing, and verify the original button returns exactly once at normal alpha. Repeat immediately after an ElasticPull release.
- Switch Smart Reach sides and check page chrome plus Home, Reader, Overlay Browser, MenuTabs, submenu and Selection Pill.
- Test fullscreen media and PiP entry/return across tab switch and rotation. Check source sampling and touch/selection behavior before and after each transition.
