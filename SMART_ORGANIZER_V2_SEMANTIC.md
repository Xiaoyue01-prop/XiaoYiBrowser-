# Smart Organizer V2 / Worker 0.4.6

Baseline: Summit-Seabed-MenuTabs-FrozenPalette-V2.zip (SHA-256 0f153ab0628afa3d9da8cf53f2662981d7c2523a3e2c41535a1d35fa2039a434).
The separate Worker 0.4.5 was also checked. Outside the Organizer code and root version string, Worker 0.4.6 is identical to that version.

## Semantic behavior

- The request format stays `{tabs:[{id,title,host}]}`. Titles are Unicode-normalized, whitespace-normalized, redacted, and limited to 120 UTF-16 units without splitting a surrogate pair. Titles retain their original language. Full URL, private tabs, history, page text, cookies, and credentials are still excluded by the existing eligibility/payload rules. Title redaction is heuristic and consent is still required as before.
- The same AI model produces a proposal in one call. The prompt asks it to distinguish subject and purpose from website/platform, recognize related searches, articles, reviews, videos and documentation across sites and languages, and keep isolated/uncertain pages ungrouped. Project-specific names are allowed where supported by titles.
- Worker repair: accept bounded JSON/message wrappers and canonical decimal ID strings, deduplicate IDs, merge repeated names, shorten labels, reject unknown IDs, remove overlapping assignments to different topics, reject label collisions after truncation and discard groups with fewer than two IDs. An unrecoverable nonempty result remains an explicit 502. Logs contain counts/reasons only.
- Android independently checks the normalized integer IDs, label constraints, and uniqueness. High-confidence explicit topic evidence corrects contradictions in common AI group labels; it does not override specific project names or ambiguous titles. Displaced tabs are moved to an unambiguous matching proposal or a repeated topic; otherwise they stay in Main. The user still reviews and confirms.
- The local fallback recognizes common subjects across English, Vietnamese with/without diacritics, and selected Chinese phrases. Explicit title evidence precedes specialist-domain hints; mixed evidence is left alone. Generic search, video, social and marketplace hosts do not form groups just because a hostname matches. It runs after a valid empty or malformed AI result, not on authorization or transport errors.
- If the AI result is malformed and local suggestions are empty, keep the previous preview and do not mark a successful analysis. Automatic interval/retry, learning, encrypted storage and apply/undo are retained. Only Organizer status/explanation text changes; the layout, animation, MenuTabs palette fix and other Summit features are unchanged.

## Verification

- Node syntax, authenticated Organizer route, output normalization cases and 1000 deterministic randomized normalization cases passed.
- Auth 12 groups, Notify Me 21 groups, extractor 3 cases passed (mock AI/HTML and SQLite).
- OrganizerPolicyTest.kt adds fixtures for multilingual cross-host grouping, generic platform exclusion, clear AI contradictions, project-name preservation and title normalization. The tests are included for CI. Local Gradle 9.7.0 distribution download failed due to blocked network, so Android compilation/JVM unit tests and on-device behavior remain unverified.
- Live AI grouping quality has not been measured. Test on a real mixed session: football news and fixtures, FC Online/Valorant, printer searches, cooking pages, Summit development, and unrelated generic tabs. Inspect both groups and the ungrouped tabs.

## Deployment

Replace the existing Summit Notify Worker script with tools/notify-me-ai/worker.mjs (also provided separately), retaining configured bindings, secrets, D1 and deployment settings. No migration or quota change. GET / should report 0.4.6-organizer-semantic once deployed. The ZIP contains Android source for the existing CI build. No live deployment was performed.
