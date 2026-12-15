# Refactor plan

1. Establish host, Gradle and device baselines and preserve the ZIP and source branch. Add one repeatable check entry point and behavior tests.
2. Isolate WebView defaults and URL identities, retaining the stored preference key. Keep the document injection lifecycle while reducing template churn.
3. Optimize thumbnail snapshots using committed metadata, explicit ownership and serialized writes. Preserve storage format and transaction ordering. Extract only coherent storage slices.
4. Prefer small composition units, authoritative logical tab identity and lifecycle-bound callbacks. Keep view ownership with Android controllers.
5. Gate live glass, morph and MenuTabs rendering changes on device baselines. Establish the surface inventory and verification matrix first.
6. Document feature contracts and move code only where callers can follow a stable boundary.
7. Add a typed internal action dispatcher, with narrowly scoped trusted execution, validation, private isolation and tests through a fake executor.
8. Compare host allocation and algorithmic costs. Record device-only gaps for Perfetto, FrameMetrics and physical-device review.
9. Record release evidence and remaining security checks. Verify staged diffs and local commit history.

Each code slice should compile and run relevant checks before commit. Record existing failures and blocked device-only work separately.
