# Performance audit

## Tab previews

Baseline copied every available normal-tab bitmap during snapshot creation. The writer later limited saved tabs to 100 and checked the prior version on disk. The refactor applies that limit before allocating copies. With no older write pending, it copies only new or changed versions and thumbnails whose committed files are missing. The version map is published after a successful metadata write. A failed or unconfirmed write falls back to copying on the next save. Queued writes use the conservative path because an older write can prune a tab that returns to the retained set.

`tools/thumbnail-persistence/Benchmark.kt` exercised the real copy-selection policy with host file probes, 100 warm-up iterations and 500 timing samples per scenario. All expected copy counts matched.

| Tabs with thumbnails | Baseline copies | Confirmed, no changes | Confirmed, one change | Cold, all changed | Host P95, unchanged plan |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 1 | 0 | 1 | 1 | 15 µs |
| 10 | 10 | 0 | 1 | 10 | 39 µs |
| 30 | 30 | 0 | 1 | 30 | 86 µs |
| 100 | 100 | 0 | 1 | 100 | 190 µs |

For an illustrative 360 × 720 RGB_565 preview, avoiding 99 copies removes 51,321,600 nominal pixel bytes. This is a byte-size calculation. The host benchmark creates empty files and counts copy decisions, so these times include host file probes and exclude Android bitmap allocation, JPEG, Keystore and rendering. The new snapshot check adds a file existence probe on the caller thread for each confirmed, unchanged preview. Measure that trade-off on device.

## Edge and rendering

- Functional fixed, sticky and safety cases in the Chromium edge eval returned the same scores. Its 6,000-node average run time crossed the 20 ms gate on the baseline. Scroll averages crossed 18 ms in shared-host runs. See progress for measurements and timing conditions.
- The JavaScript asset, MutationObserver configuration, listeners and injection order are identical to baseline. The native template now compiles placeholder positions once and emits the same script in one builder, avoiding six sequential whole-template replacements. A JVM test compares the production asset's emitted text with the baseline algorithm.
- The script disconnects its observer on `beforeunload`, clears the page-background timer and keeps per-document listener/closure state. Existing SPA watchers, `pageshow` behavior and mutation batching stay in place. Document-start edge injection and broader teardown need renderer, BFCache and document-lifecycle verification.
- AdBlocker now computes its top-level party once at navigation. It computes a resource's party only after the blocklist matches. The raw host and block result cache remain bounded. PSL loading adds synchronous parsing to existing AdBlocker initialization. A standalone JVM probe timed nine full reads of the shipped asset through PublicSuffixRules: 545.0 ms on the first read and 140.5 ms median on the shared host while builds were active. These timings include file IO and first-use class initialization and JIT effects inside the measured interval. Verify the startup cost with a cold Android trace before certifying the change on Honor.
- BlurSync, surface invalidation, MenuTabs reflow, activity startup and the PiP timing workarounds still require device measurements. An unrelated host CPU result cannot measure the hardware shader or Honor GPU.
- Store still serializes encrypted records and files. The refactor preserves existing ProtectedRecords and ThumbnailStorage transaction and encryption paths. Preview copies, JPEG, protected metadata and writes should appear as different measurement sections.

## Device trace plan

Run identical baseline/refactor scenarios with release-equivalent settings on the same WebView and display refresh rate. Trace tab snapshots for 1, 10, 30 and 100 tabs, rapid tab close/version changes, cold startup, tab switch and MenuTabs/submenu morph. Record copy count, allocation bytes, main time, writer IO, peak memory, GC and P50/P95/P99 frame times. Inspect Main, RenderThread, GPU, IO and WebView renderer lanes separately. Include the device and WebView versions and run both light and dark page samples.
