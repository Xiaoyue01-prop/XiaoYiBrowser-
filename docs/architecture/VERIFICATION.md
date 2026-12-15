# Verification

Source baseline `12b24b2c376ea7d770bae52b67655629a59dbdd4`. Built using the checked-in Gradle Wrapper and Android SDK Platform 37.0, Build Tools 36/37 and JDK 21. The initial environment had a Java runtime without javac. The baseline's CRLF Unix launcher was bypassed by invoking the Wrapper main class directly. The refactor fixes the launcher itself.

## Build and Android checks

| Check | Baseline | Refactor |
| --- | --- | --- |
| Debug APK | PASS | PASS |
| Debug JUnit | PASS, 187 tests | PASS, 207 tests |
| Instrumentation APK | PASS | PASS |
| Physical device instrumentation | SKIPPED, no authorized device | SKIPPED, no authorized device |
| Release APK and R8 | PASS on the serial retry after an OS memory kill interrupted the first attempt. | PASS, ARM64 trial APK. APK Signature Scheme v2 verified with the Android Debug certificate. |
| Release lint | PASS, 0 errors, 418 warnings, 2 hints. | PASS, identical diagnostic signatures and counts. |
| Honor / production-signed installation | BLOCKED | BLOCKED |
| Optional Robolectric | 39 of 40 passed with the compatible fixture harness. | 39 of 40 passed, with the identical baseline spring-settle failure. |

The refactor debug, instrumentation, release and lint tasks completed successfully. The baseline release build and lint completed on a serial retry after an OS memory kill during the parallel attempt. The baseline ARM64 release APK was 23,033,008 bytes. The refactor trial APK was 23,133,682 bytes.

The added JUnit cases cover tab activation and private/regular selection, restore metadata, PSL/wildcard/IP/IDN identities, legacy-equivalent edge template rendering, thumbnail-copy decisions, MenuTabs selection and typed action dispatch.

## Host verification

The consolidated host invocation finished with 49 PASS, 13 FAIL and 7 Android checks SKIPPED by `--host-only`. Those Android checks have separate build/device results above. The adaptive viewport DOM fixture timed out during one page setup and passed its isolated retry, including full-height player, legacy edge reserves and the reel snap boundaries. The remaining failures reproduce on the baseline.

- Eleven old source suites report failures in adaptive viewport symbols and toolbar sizing, Minimal UI/LinguaSense, Reader Speech engine/advisory/touch/v2/v3.1, Screen Translate, sheet UI and translation menu. Their assertions remain enabled.
- The public Edge evaluator reported fixed 10, sticky 10 and zero safety failures on both revisions. Its 6,000-node CPU average and scroll average failed their timing gates on the shared host. One comparable pair of shared-host runs measured 73.1 ms and 26.3 ms on the baseline, and 68.3 ms and 28.0 ms on the refactor. These runs do not establish a frame-time improvement.
- Dynamic Edge fixtures passed 30/30 on both revisions and 30/30 on the minified script extracted from the release APK. The release asset also scored 10/10 in a functional run with timings excluded. The regular Chromium layout scenarios, navigation/selection JavaScript, Python Live Affine checks, JVM origin and gesture checks, ProtectedRecords, Recovery, encryption envelope and standalone Kotlin policies passed in the final host run.
- Local Worker fixtures passed on both revisions with the project's documented Miniflare version. The latest unpinned Miniflare rejected the fixture configuration before execution. No Worker deployment or live AI instance was used.
- Security source checks that refer to WebView settings or thumbnail IO now validate the extracted implementations and their call sites. Security checks passed in the final host invocation.

## Reproduction

```sh
python tools/check_all.py --host-only
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew --max-workers=1 :app:assembleRelease :app:lintRelease
```

The older Notify fixture tried to read a private constant. Its replacement assertion verifies the actual dismiss action identifier, receiver and the existing delivery behavior. The segmented-control spring assertion keeps its exact-zero expectation. Both builds produced a residual bend of 0.0021148855 in that same fixture; GlassSystem and AnimationSystem match the baseline.

See the [device matrix](UI_VERIFICATION.md) for the pixels, gestures and orientation cases that require Android hardware. See the [performance audit](PERFORMANCE_AUDIT.md) for host methodology and comparisons.
