# Summit Runtime V2.1 — Persistence Hardening

Baseline: exact uploaded `Summit-Runtime-Optimization-V2-source.zip`. No merge/push. No changes to glass, motion, Smart Reach, WebView policies, PSL, private profile, tab limit, capture size, backup formats or Sync/Recovery record schemas.

## Changes

- `Store` distinguishes committed, retryable and blocked writes. An unconfirmed metadata write (`commit() == false`) or preview failure gets one immediate retry only if the snapshot is still the newest. Authentication/schema/key failures remain fail-closed. The mailbox keeps a failed latest snapshot for in-process restore and the next submit, without spinning. Newer submissions supersede it; JPEG and IO still run outside the mailbox monitor.
- `ProtectedRecords.write(..., durableTabs = true)` is restricted to the existing saved_tabs/tab_groups pair and uses synchronous SharedPreferences commit on the tab writer. It validates both records and keeps the existing encryption/key verification/transaction lock. Other writes retain apply(). A false return is an unconfirmed write, not proof of disk failure or rollback. No preview cleanup until confirmation.
- New previews use `tab_<id>_v<version>.jpg`, with AES-GCM AAD bound to both ID and version. Existing `tab_<id>.jpg` and TH1 ciphertext remain readable. Before replacing a legacy image, the writer materializes and verifies the old committed version, then removes the legacy filename; the newer version is separate. Restore loads the metadata version; failed/unconfirmed metadata commits retain old and new preview files. Prune follows a confirmed commit. Existing V2 image/metadata mismatches cannot be detected retroactively; cache rollback to V2 may require regenerating versioned previews. The metadata and archive formats are unchanged.

## Verification actually run

- Kotlin JVM `security-eval/run-recovery-r2.sh`: 17/17 crypto/filename/reminder checks plus 8/8 Python source policy checks.
- `security-eval/run-phase2b-host.sh`: 12/12 scenarios with simulated preferences/security, including commit failure before and after RAM publication and key loss. This is not Android disk or Keystore testing.
- `security-eval/PhaseTwoBHardeningTest.py`: 10/10.
- `security-eval/SheetGlassPolicyTest.py`: 5/5.
- Actual TabSnapshotWriter, host WriterFailureTest: 3/3 scenarios (retention/no spin, next publish, concurrent latest-wins/nonblocking mailbox).
- Existing source assertions referring to the old filename/save signature updated to the new actual path; security intent retained. New JVM fixture integrated into tools/check_all.py. Added JUnit regression (not run) and Android preview probe (not compiled/run here).

## Device gates / trade-offs

- No Android SDK/device here: debug/release, Gradle JUnit, full suite, real AtomicFile/Keystore and Honor instrumentation remain unverified. Do not treat this as a certified release.
- `commit()` now runs on the background writer, not on the UI publisher. However, the existing shared ProtectedRecords lock covers metadata commit; other protected-record accesses from main may wait for that disk operation. Android may also wait for SharedPreferences at lifecycle boundaries. Measure with Perfetto before declaring overall UI latency preserved. The JPEG/encryption/file path and mailbox remain separate.
- Process kill before the queued snapshot reaches durable commit can still lose the newest tab changes. This is not a guarantee of zero loss. After persistent failure, uncommitted snapshot/bitmap references can remain until a later save; orphan version files are kept until a confirmed commit permits cleanup. Power-loss/filesystem guarantees depend on Android AtomicFile and SharedPreferences; fault-injection on real storage remains required.
- On a disposable test profile, compare V2/V2.1 with 1/10/30/100 tabs. Verify rapid close/switch/recreation, private exclusion, encrypted and plaintext metadata, missing/corrupt previews, disk-full and process kill at each write phase. Confirm previous committed tab/group and matching preview restore. Run the `preview_durability=1` instrumentation mode (see SecurityInstrumentation) and default security probe; run full build and host suites. Trace ProtectedRecords lock wait and writer commit latency, not only mailbox time. Verify Sync and Recovery with test data.

Rollback: apply reverse patch or return to the exact V2 source on a separate test profile. Existing tab/group JSON remains compatible, but V2 cannot decode V2.1 versioned image filenames; affected preview caches may need regeneration. Do not delete protected metadata or keys to roll back.
