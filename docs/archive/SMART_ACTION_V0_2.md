# Smart Action V0.2 — Local single-target detector

Baseline: `Summit-Smart-Action-V0.1.zip` (based on V5.9 Frozen MenuTabs).
Welcome/login patch is deliberately not merged; `git apply --check` succeeds on this source.

## Scope
- SA is absent by default and appears only for a recognized entire selection. Copy/Paste/Select All/Search remain available under V0.1 native capability rules. Three equal slots and horizontal scrolling remain; SA is toggled inside the existing row (no glass recreation on classifier result).
- Preview: Back + exactly one relevant disabled action (Dịch or Quy đổi). No execution yet.
- Strict currency amount + explicit code/unambiguous symbol. No ambiguous bare `$`/`¥`, no ranges, multiple amounts, sentences, or arithmetic. Rate retrieval and numeric interpretation deferred.
- Foreign-language hints: short uninterrupted non-Latin scripts (including Japanese mixed Han/kana) or tiny fixed greeting lexicon (`Hello`, `Bonjour`, `Hola`, etc.). NOT general language identification. Arbitrary Latin phrases, multi-line selections, mixed scripts and long texts fail closed. ML Kit/LinguaSense integration belongs to V0.3.
- No AI, API, added dependencies, permission, logging, persistence, clipboard read or new JS bridge. The WebView snapshot reads only a single top-level selection after the existing stability gate, excludes active editable fields/iframes, returns at most 96 UTF-16 units (never a truncated prefix). Reader uses its native TextView selection, excluding text editors.
- One request per settled epoch (reissued after provider prepare, movement/hide or changed page/range); stale asynchronous results rejected using epoch, owner, URL, focus and stability. No periodic JS polling. Existing selection position, smooth scroll policy, morph/elastic engine and MenuTabs code untouched.

## Validation
- Standalone Kotlin/JVM smoke runner: 38 detector cases passed (same vectors as added JUnit tests). No Android UI test.
- Gradle compile attempt blocked by `UnknownHostException: services.gradle.org` while fetching Gradle 9.7.0. No claim of Android build success.
- Archive CRC and file byte comparison against V0.1 performed. Only controller, new detector, detector unit tests and this note changed.

## Device test checklist
1. Select `10 TWD`, `10twd`, `NT$1,200`: SA appears first; tap SA shows Back + Quy đổi (disabled).
2. Select `Hello`, `你好`, `こんにちは`, `안녕하세요`: SA appears; tap SA shows Back + Dịch (disabled).
3. Select `Xin chào`, `Summit`, `10 TWD 20 USD`, `10-20 TWD`, an entire paragraph or a caret: SA absent.
4. Drag handles between positive/negative examples, scroll, switch tabs and navigate rapidly: no stale SA; no new glass morph just because classifier completes. Very short WebView result latency may change label order after initial pill display.
5. Repeat in Reader, editable fields (SA absent), dark/light, narrow screens and landscape. Confirm native Copy/Paste/Select All/Search and existing selection scrolling/animations. Check same-geometry selection updates and repeated provider prepare events on actual Chromium/OEM implementation.
