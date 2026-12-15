#!/usr/bin/env python3
"""Compare Summit Kotlin source dependency proxies for two Git trees."""
from collections import Counter, defaultdict
import argparse
import hashlib
from pathlib import PurePosixPath
import re
import subprocess
import sys

ROOT = 'app/src/main/java/'
FOCUS = 'MainActivity BiometricBrowserActivity TabManager BrowserTabSession TabOperationsController TabWebViewLifecycleController BrowserWebViewClient MenuController ToolbarController Store'.split()
HOSTS = 'MenuHost ToolbarHost BrowserWebViewHost BrowserChromeHost BrowserJavascriptBridgeHost PageEdgeHost TabWebViewConfigHost MenuDiagnostics MenuTabAccess WebRequestPreferences BrowserVisitHistory BrowserNavigationHost WebViewTabState'.split()
GUARDED = {
    'AnimationSystem.kt', 'AnchoredChoiceMenu.kt', 'AnchoredChoiceMenuPlacement.kt',
    'ElasticPull.kt', 'ElasticPullPhysics.kt', 'GlassMorphRenderer.kt', 'GlassSystem.kt',
    'LiquidGlassBlurView.kt', 'LiquidMotionEngine.kt', 'LiveAffineCoordinates.kt',
    'RailFusionGeometry.kt', 'RailFusionRenderer.kt', 'RailFusionShader.kt', 'SmartGripController.kt',
    'TabBackdrop.kt', 'TabDestinationPreview.kt', 'TabSwitcherController.kt',
    'ProtectedRecords.kt', 'ThumbnailStorage.kt', 'ThumbnailRepository.kt',
    'ThumbnailCipher.kt', 'TabSnapshotWriter.kt', 'TabPersistenceController.kt', 'IndexedPublicSuffixRules.kt',
    'WebViewPolicy.kt', 'PageEdgeController.kt', 'edge_script.js', 'public_suffix_list.dat',
    'BrowserJavascriptBridge.kt', 'AdBlocker.kt', 'YouTubeAdBlocker.kt', 'WebSiteIdentity.kt',
    'UrlIdentity.kt', 'LinkTrackingProtection.kt', 'PrivateProfileManager.kt', 'PopupWindowController.kt',
    'OverlayBrowserActivity.kt', 'TabSwipeController.kt', 'MenuTabSelection.kt',
    'ActionDispatcher.kt', 'AndroidManifest.xml',
}
FRAGMENTS = (
    ('Store.kt', 'tab writer and publication', '    private val thumbnails', '    private val listCache'),
    ('Store.kt', 'tab save and restore', '    private data class SavedPreview', '    /** Return a snapshot'),
    ('TabManager.kt', 'snapshot and restore', '    fun exportTabs()', '    fun addNew('),
    ('TabManager.kt', 'preview pixel capture', '    private fun captureThumbnail(', '    fun updateForWebView('),
    ('MainActivity.kt', 'private mode switch', '    private fun switchTabMode(', '    private fun incomingLink('),
)
TOKEN = re.compile(r'\b[A-Za-z_][A-Za-z_0-9]*\b')
DECLARED_TYPE = re.compile(r'^(?:(?:public|private|internal|sealed|abstract|open|data|enum|fun|annotation|value)\s+)*(?:class|interface|object|typealias)\s+(\w+)', re.M)
IGNORED = re.compile(r'"""[\s\S]*?"""|"(?:[^"\\\r\n]|\\.)*"|\'(?:[^\'\\\r\n]|\\.)\'|/\*[\s\S]*?\*/|//[^\r\n]*')
HOST = re.compile(r'^\s*(?:internal |private |public )?interface\s+(\w+)[^{\n]*\{(.*?)^\}', re.M | re.S)
MEMBER = re.compile(r'^    (?:override |suspend )?(?:val|var|fun) (\w+)', re.M)

def git(*args):
    return subprocess.check_output(['git', *args])

def sources(revision):
    records = git('ls-tree', '-r', '-z', '--name-only', revision, '--', 'app/src/main').decode().split('\0')
    paths = [p for p in records if p.startswith(ROOT) and p.endswith('.kt') or PurePosixPath(p).name in GUARDED]
    query = ''.join(f'{revision}:{p}\n' for p in paths).encode()
    data = subprocess.run(['git', 'cat-file', '--batch'], input=query, capture_output=True, check=True).stdout
    output = {}
    offset = 0
    for path in paths:
        end = data.index(b'\n', offset)
        size = int(data[offset:end].split()[-1])
        output[path] = data[end + 1:end + 1 + size]
        offset = end + 2 + size
    return output

def components(edges):
    def closure(start):
        found, pending = {start}, [start]
        while pending:
            successors = edges[pending.pop()] - found
            pending.extend(successors)
            found.update(successors)
        return found
    remaining = set(edges)
    groups = []
    while remaining:
        start = min(remaining)
        group = {node for node in closure(start) if start in closure(node)}
        groups.append(sorted(group))
        remaining -= group
    return groups

def guarded_hashes(raw):
    return {p: hashlib.sha256(b).hexdigest() for p, b in sorted(raw.items())
            if PurePosixPath(p).name in GUARDED or
            re.search(r'/(?:SmartGrip|SmartReach|LiveAffine|LiquidGlass|RailFusion|BlurSync)[^/]*\.kt$', p)}

def fragment_hashes(raw):
    digests = {}
    for file, label, start, end in FRAGMENTS:
        data = raw[f'{ROOT}com/example/webedge/{file}']
        before = data.index(start.encode())
        after = data.index(end.encode(), before)
        digests[f'{file}: {label}'] = hashlib.sha256(data[before:after]).hexdigest()
    return digests

def audit(revision):
    raw = sources(revision)
    content = {p: b.decode() for p, b in raw.items() if p.endswith('.kt')}
    code = {p: IGNORED.sub(lambda m: '\n' * m[0].count('\n') or ' ', s) for p, s in content.items()}
    declarations = defaultdict(set)
    for path, source in code.items():
        for declared in DECLARED_TYPE.findall(source):
            declarations[declared].add(path)
    owners = {name: next(iter(paths)) for name, paths in declarations.items() if len(paths) == 1}
    edges = {p: {owners[t] for t in TOKEN.findall(s) if t in owners} - {p} for p, s in code.items()}
    cyclic = [group for group in components(edges) if len(group) > 1]
    pairs = sum(p in edges[q] for p in edges for q in edges[p]) // 2
    print(f'{revision} files={len(edges)} edges={sum(map(len, edges.values()))} cyclic_components={len(cyclic)} '
          f'files_in_cycles={sum(map(len, cyclic))} largest_cycle={max(map(len, cyclic), default=0)} mutual_pairs={pairs}')
    for name in FOCUS:
        p = f'{ROOT}com/example/webedge/{name}.kt'
        print(f'{name} out={len(edges[p])} in={sum(p in targets for targets in edges.values())} '
              f'lines={len(content[p].splitlines())} mutable_field_text={len(re.findall(r"(?m)^    (?:private |internal |protected |public |override |lateinit )*var ", code[p]))} '
              f'lateinit={len(re.findall(r"\blateinit\b", code[p]))} isInitialized={len(re.findall(r"\bisInitialized\b", code[p]))}')
    for p in sorted(code):
        for name, body in HOST.findall(code[p]):
            if name in HOSTS:
                members = MEMBER.findall(body)
                caller = re.findall(r'\bhost\s*(?:::|\.)\s*(\w+)', code[p])
                print(f'{name} members={len(members)} used_here={len(set(members).intersection(caller))} ' + ' '.join(members))
    for p, digest in guarded_hashes(raw).items():
        print(f'sha256 {digest} {p}')
    for name, digest in fragment_hashes(raw).items():
        print(f'fragment {digest} {name}')
    for path, source in sorted(code.items()):
        count = TOKEN.findall(source).count('MainActivity')
        if count and PurePosixPath(path).name != 'MainActivity.kt':
            print(f'entry_reference {count} {path}')

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('revisions', nargs='*')
    parser.add_argument('--verify-protected', action='store_true', help='Check byte parity between exactly two revisions')
    options = parser.parse_args()
    if options.verify_protected:
        if len(options.revisions) != 2:
            parser.error('--verify-protected requires baseline and candidate')
        baseline_source, candidate_source = map(sources, options.revisions)
        baseline, candidate = guarded_hashes(baseline_source), guarded_hashes(candidate_source)
        changed = [p for p in sorted(baseline.keys() | candidate.keys()) if baseline.get(p) != candidate.get(p)]
        baseline_fragments, candidate_fragments = fragment_hashes(baseline_source), fragment_hashes(candidate_source)
        changed.extend(sorted(name for name in baseline_fragments if baseline_fragments[name] != candidate_fragments[name]))
        for path in changed:
            print(f'CHANGED {path}')
        if changed:
            return 1
        print(f'PASS: byte parity for {len(baseline)} guarded files and {len(baseline_fragments)} guarded source sections')
        return 0
    for ref in options.revisions or ['HEAD']:
        audit(ref)
    return 0

if __name__ == '__main__':
    sys.exit(main())
