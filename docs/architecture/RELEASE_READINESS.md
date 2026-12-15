# Security and release readiness

## WebView parity

| Control | Main | Overlay | Popup | Background checker |
| --- | --- | --- | --- | --- |
| Certificate error | Explicit cancel | Provider default cancellation | Provider default cancellation | Provider default cancellation |
| HTTP authentication | Existing native confirmation | Provider default | Provider default | Provider default |
| HTTPS policy | HTTPS First and confirmed HTTP fallback | HTTPS First, delegates fallback to Main | Existing opener/navigation flow | Validates the HTTPS source and allows only matching-host HTTPS navigation |
| Cleartext and mixed content | Manifest allows explicit HTTP; interactive compatibility mode | Interactive compatibility mode | Interactive compatibility mode | Explicit mixed-content prohibition |
| File/content access, Safe Browsing | Blocked local access, Safe Browsing on | Same | Same | Same |
| Camera, microphone, location | Active owner plus Android and website permission policy | Provider default, no app grant | Ownerless permission callbacks deny | No Chrome permission bridge |
| Downloads/external intents | Confirmation and validated dispatch | Sends downloads to Main; gesture-gated external navigation | Existing download policy, opener profile and gesture-gated external navigation | No download handler or external dispatcher |
| WebMessage | Typed bridge with existing provider origin/frame/gesture checks | No privileged bridge installed | No privileged bridge installed | No privileged bridge installed |
| Private browsing | Ephemeral WebView profile, disabled state persistence/autofill | Regular overlay lifetime | Inherits opener's profile | Regular-profile checker with its existing lifetime |
| YouTube blocker | Main configurator and WebView client | Existing general filter only | Existing popup flow | Existing restricted checker |

Overlay and popup use intentional capability differences. A real WebView/identity-provider session should verify app-level behavior before changing popup login/navigation policy or adding YouTube-specific blocking. The checker still uses the provider's regular profile, so isolated checker storage remains a design item that needs verification against authenticated sources and WorkManager behavior.

The Public Suffix List includes ICANN and PRIVATE sections, pinned to `52389f110536e0a394bb64e93ed532183506f2da` from [publicsuffix.org](https://publicsuffix.org/list/public_suffix_list.dat). The bundled MPL-2.0 license accompanies the data. First-party comparison now separates private hosting tenants. Stored per-site AdBlock exceptions still use the legacy key, including its existing scope. Desktop UA aliases and WebMessage/permission origins keep distinct identity rules. The background checker explicitly applies provider security settings through its own restricted profile.

## Protected data and deployment

- Existing AES-GCM records, Android Keystore key ownership, thumbnail encryption, protected record schema, backup exclusions, Sync and Recovery formats remain in use. The host fixtures exercise corrupted inputs, key loss, transaction boundaries and restored data with test substitutes. Real Keystore, restore, Google Drive consent and process-death behavior are device gates.
- Manifest entry points and permissions were reviewed. Main and Overlay are the intentional exported browser surfaces. The debug-only lab has a separate manifest. Worker/service declarations and R8 rules remain in place. Device execution, release signing and Google OAuth installation still require their respective environment.
- Source targets the existing Notify/Organizer Worker and Google Drive/OAuth endpoints. The local Worker harness uses fixture AI, mock upstreams, throwaway keys and local D1. It proves fixture behavior for migrations, account isolation and revocation. Verify deployed variables, bindings, quota and compatibility separately. The required variable/binding names found in the Worker include `AI`, `DB`, `AUTH_LIMIT`, `GOOGLE_CLIENT_ID`, `BETA_TOKEN`, `ALLOWED_HOSTS` and `ENABLE_NOTIFY_CRON`.
- A static scan for common private-key, GitHub, Google API, OpenAI and AWS token patterns reported no matching literals in the inspected production sources. The hard-coded Google OAuth client ID is public client configuration. The scan did not validate deployed secrets or credential rotation.
- The existing release Gradle build falls back to debug signing for trial installation when release credentials are absent. Verify signing and OAuth SHA-1 before distribution. This task's preparation used no production credentials.
- The upstream page confirms EasyList and EasyPrivacy are dual-licensed under GPLv3 or later and CC BY-SA 3.0. `tools/update_tracker_list.sh` and the bundled asset record EasyPrivacy provenance. [Upstream licensing](https://easylist.to/pages/licence.html) EasyList-derived and supplemental lists also need a release attribution/notice review, including upstream revision and derivative redistribution obligations. Cached publisher POMs identified Apache 2.0 for AndroidX, BlurView and coroutines, Android SDK terms for the Google identity libraries, and ML Kit Terms of Service for recognition, barcode, language ID and translation. This is a direct-dependency inventory. Distribution notices for the full transitive runtime graph remain a release gate. The added suffix data is accompanied by its own license.

## Internal actions

The dispatcher is native-only. The Website bridge has no registration or route to it. A trusted caller must grant the exact typed action and supply confirmation for every action that changes browser state or opens UI. The dispatcher serializes execution, checks the session again after confirmation, denies the private profile, respects cancellation, and limits automatic retries to zero. QueryTabState returns only regular tab IDs and counts. The audit line contains action kind, source enum and status. FollowContent opens the existing Notify Me consent flow. Reader and navigation report acceptance of the request while work proceeds in the browser. Account login, arbitrary script, permission changes, data deletion and transactions have no typed entry point.
