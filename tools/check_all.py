#!/usr/bin/env python3
"""Run Summit's local suites independently, preserving every failure."""
import argparse
import importlib.util
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SRC = Path("app/src/main/java/com/example/webedge")
PYTHON = sys.executable


def tool(name):
    return shutil.which(name)


def can_import_node(node, name, directory=ROOT):
    return bool(node) and subprocess.run(
        [node, "-p", f"require.resolve('{name}')"], cwd=directory,
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
    ).returncode == 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host-only", action="store_true", help="Skip APK, Gradle JUnit and device checks")
    parser.add_argument("--skip-browser", action="store_true", help="Skip Chromium suites explicitly")
    parser.add_argument("--log-dir", type=Path, default=Path("build/check-all"))
    options = parser.parse_args()
    logs = options.log_dir.resolve()
    logs.mkdir(parents=True, exist_ok=True)
    results = []
    env = os.environ.copy()
    env["PATH"] = str(Path(PYTHON).parent) + os.pathsep + env.get("PATH", "")
    node, java, javac, bash, kotlinc, npm = map(tool, ("node", "java", "javac", "bash", "kotlinc", "npm"))
    env.setdefault("EVAL_CHROMIUM", tool("chromium") or tool("chromium-browser") or "")

    def check(name, *commands, unavailable=None, timeout=240):
        if unavailable:
            status = "SKIPPED"
            detail = unavailable
        else:
            log = logs / f"{name.replace('/', '_').replace(':', '-')}.log"
            status = "PASS"
            detail = str(log)
            with log.open("w", encoding="utf-8") as output:
                for cmd in commands:
                    try:
                        completed = subprocess.run(cmd, cwd=ROOT, env=env, stdout=output,
                                                   stderr=subprocess.STDOUT, timeout=timeout)
                        if completed.returncode:
                            status = "FAIL"
                            break
                    except (OSError, subprocess.TimeoutExpired) as error:
                        output.write(f"\n{error}\n")
                        status = "FAIL"
                        break
        results.append(status)
        print(f"{status:7} {name} ({detail})", flush=True)
        return status == "PASS"

    browser_python = {"tools/page-translate/test_dom.py", "tools/selection-precision/dom_simulation.py",
                      "tools/adaptive-viewport/check.py"}
    for path in sorted((ROOT / "security-eval").glob("*Test.py")) + sorted((ROOT / "tools").rglob("*.py")):
        name = path.relative_to(ROOT).as_posix()
        if path == Path(__file__).resolve():
            continue
        if not (path.parent.name == "security-eval" or path.name.startswith(("check", "test")) or
                path.name == "dom_simulation.py"):
            continue
        reason = None
        if name in browser_python:
            if options.skip_browser:
                reason = "Chromium checks disabled by --skip-browser"
            elif not Path("/usr/bin/chromium").exists():
                reason = "legacy fixture requires /usr/bin/chromium"
            elif importlib.util.find_spec("playwright") is None:
                reason = "Python Playwright is unavailable"
        check(name, [PYTHON, str(path)], unavailable=reason)

    browser_node = {"eval/run.js", "tools/check_edge_layout.cjs", "tools/dyn_cases.cjs"}
    js_checks = browser_node | {
        "tools/notify-me-ai/auth-test.mjs", "tools/notify-me-ai/extractor-test.mjs",
        "tools/notify-me-ai/organizer-test.mjs", "tools/notify-me-ai/test.mjs",
        "tools/notify-me-ai/workerd-test.mjs", "tools/notify-me-local/read-test.mjs",
        "tools/segmented-control/HomeSegmentedControlTest.mjs",
        "tools/selection-precision/edge_boost_test.cjs", "tools/selection-precision/speed_lab_test.cjs",
    }
    for name in sorted(js_checks):
        reason = None if node else "Node.js is unavailable"
        if name in browser_node:
            if options.skip_browser:
                reason = "Chromium checks disabled by --skip-browser"
            elif not can_import_node(node, "playwright", ROOT / "eval"):
                reason = "Node Playwright is unavailable"
        if name.endswith("workerd-test.mjs") and not can_import_node(node, "miniflare", ROOT / Path(name).parent):
            reason = "Miniflare is unavailable"
        args = [str(ROOT)] if name == "tools/dyn_cases.cjs" else []
        check(name, [node, name, *args], unavailable=reason)

    with tempfile.TemporaryDirectory(prefix="summit-checks-") as temp:
        check("security-eval/JVM",
              [javac, "--release", "17", "-d", temp, str(SRC / "WebOrigin.java"), str(SRC / "BridgeTouch.java"),
               "security-eval/WebOriginTest.java", "security-eval/BridgeTouchTest.java"],
              [java, "-cp", temp, "com.example.webedge.WebOriginTest"],
              [java, "-cp", temp, "com.example.webedge.BridgeTouchTest"],
              unavailable=None if javac and java else "JDK is unavailable")
        for sources, fixture in [
            (["RecordCipher.kt"], "tools/check_record_cipher.kt"),
            (["SecurityEnvelope.kt"], "tools/check_security_envelope.kt"),
            (["GlassTonePalette.kt"], "tools/check_glass_tone.kt"),
            (["LiveViewportState.kt"], "tools/screen-translate/LiveViewportStateTest.kt"),
            (["ReaderSpeechQueue.kt"], "tools/reader-speech/QueueTest.kt"),
            (["ReaderSpeechTimeline.kt", "ReaderSpeechQueue.kt"], "tools/reader-speech/TimelineTest.kt"),
            (["ReaderSpeechWave.kt"], "tools/reader-speech/WaveTest.kt"),
            (["NotifyMeDrafts.kt"], "tools/notify-me-ui/DraftTest.kt"),
            (["TabSnapshotWriter.kt"], "tools/thumbnail-persistence/Benchmark.kt"),
            (["TabSnapshotWriter.kt"], "tools/thumbnail-persistence/WriterFailureTest.kt"),
        ]:
            jar = str(Path(temp) / (Path(fixture).stem + ".jar"))
            check(fixture, [kotlinc, *[str(SRC / p) for p in sources], fixture, "-include-runtime", "-d", jar],
                  [java, "-jar", jar], unavailable=None if kotlinc and java else "kotlinc and JDK are required")

    for script in ("security-eval/run-phase2b-jvm.sh", "security-eval/run-phase2b-host.sh",
                   "security-eval/run-recovery.sh", "security-eval/run-recovery-r2.sh",
                   "tools/address-ime/run-state-test.sh", "tools/adaptive-viewport/run-state-test.sh",
                   "tools/sync-eval/run.sh"):
        check(script, [bash, script],
              unavailable=None if bash and java and kotlinc else "Bash, JDK and kotlinc are required")

    sdk_hint = env.get("ANDROID_HOME") or env.get("ANDROID_SDK_ROOT")
    sdk_local = ROOT / "local.properties"
    sdk_configured = bool(sdk_hint or (sdk_local.exists() and "sdk.dir=" in sdk_local.read_text(errors="replace")))
    platform_reason = "host-only requested" if options.host_only else (
        "Android SDK is not configured" if not sdk_configured else "JDK is unavailable" if not java else None)
    wrapper = [java, "-classpath", "gradle/wrapper/gradle-wrapper.jar",
               "org.gradle.wrapper.GradleWrapperMain", "--console=plain"]
    for task in ("assembleDebug", "testDebugUnitTest", "assembleDebugAndroidTest", "assembleRelease", "lintRelease"):
        reason = platform_reason
        if not reason and task in {"assembleRelease", "lintRelease"} and not (node and npm):
            reason = "Node.js and npm are required by release edge assets"
        check(f"Android/{task}", [*wrapper, f":app:{task}"], unavailable=reason, timeout=1200)

    check("Android/RobolectricFixtures",
          [*wrapper, "-I", "tools/notify-local-first/test-android.init.gradle",
           ":app:testDebugUnitTest", "--tests", "com.example.webedge.NotifyLocalFirstTest",
           "--tests", "com.example.webedge.ElasticTouchTest", "--tests", "com.example.webedge.PrivacyDashboardTest",
           "--tests", "com.example.webedge.SegmentedControlTest"],
          unavailable=platform_reason, timeout=1200)

    adb = tool("adb")
    if adb is None and sdk_hint:
        candidate = Path(sdk_hint) / "platform-tools" / ("adb.exe" if os.name == "nt" else "adb")
        if candidate.is_file():
            adb = str(candidate)
    device_reason = platform_reason or ("adb is unavailable" if not adb else None)
    if not device_reason:
        try:
            connected = subprocess.run([adb, "devices"], capture_output=True, text=True, timeout=20, check=True)
            if not any(line.endswith("\tdevice") for line in connected.stdout.splitlines()):
                device_reason = "no authorized Android device connected"
        except (OSError, subprocess.SubprocessError) as error:
            device_reason = f"adb unavailable: {error}"
    check("Android/connectedDebugAndroidTest", [*wrapper, ":app:connectedDebugAndroidTest"],
          unavailable=device_reason, timeout=1200)
    print(" | ".join(f"{status} {results.count(status)}" for status in ("PASS", "FAIL", "SKIPPED")))
    return int("FAIL" in results)


if __name__ == "__main__":
    sys.exit(main())
