"""Generate a trial Worker from the verified, signed Summit APK. Never read a keystore."""
import argparse
from pathlib import Path
import re
import subprocess

parser = argparse.ArgumentParser()
parser.add_argument('apk', type=Path)
parser.add_argument('--build-tools', required=True, type=Path)
parser.add_argument('--allow-debug-trial', action='store_true')
args = parser.parse_args()

def run(name, *options):
    return subprocess.check_output([args.build_tools / name, *options, args.apk], text=True)

if not run('aapt2', 'dump', 'badging').startswith("package: name='com.example.webedge' "):
    parser.error('Unexpected application ID')
cert = run('apksigner', 'verify', '--print-certs')
if 'android debug' in cert.lower() and not args.allow_debug_trial:
    parser.error('Debug signer. Only use --allow-debug-trial with disposable test data.')
signers = re.findall(r'certificate SHA-256 digest: ([0-9a-fA-F]{64})$', cert, re.M)
if len(signers) != 1:
    parser.error('Expected exactly one signer')
digest = ':'.join(re.findall('..', signers[0].upper()))
print(Path(__file__).with_name('worker.js.in').read_text().replace('__CERT_SHA256__', digest))
