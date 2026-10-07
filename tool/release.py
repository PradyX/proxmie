#!/usr/bin/env python3
"""Build and publish the supported Android/macOS targets from a clean checkout."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import tempfile


ROOT = Path(__file__).resolve().parent.parent
VERSION = re.compile(r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:\+([1-9]\d*))?$")


def run(*args, cwd=ROOT, capture=False):
    result = subprocess.run(args, cwd=cwd, check=True, text=True,
                            stdout=subprocess.PIPE if capture else None)
    return result.stdout.strip() if capture else None


def fail(message):
    raise RuntimeError(message)


def read_version(text):
    match = re.search(r"^version:\s*['\"]?([^\s'\"#]+)", text, re.MULTILINE)
    if not match or not VERSION.fullmatch(match[1]):
        fail("pubspec.yaml must use a stable version such as 0.1.0+1.")
    return match[1]


def parts(value):
    match = VERSION.fullmatch(value)
    if not match:
        fail("Use a stable version such as 0.1.1 or 0.1.1+2.")
    return tuple(int(match[i]) for i in (1, 2, 3)), int(match[4] or 1)


def next_version(current, bump, explicit, build_number, previous):
    base, build = parts(current)
    versions = [parts(value) for value in previous] + [(base, build)]
    latest = max(item[0] for item in versions)
    if explicit:
        name, explicit_build = parts(explicit)
        if '+' in explicit:
            if build_number is not None:
                fail("Use either --version X.Y.Z+N or --build-number, not both.")
            build_number = explicit_build
    else:
        name = list(latest)
        index = {"major": 0, "minor": 1, "patch": 2}[bump]
        name[index] += 1
        name[index + 1:] = [0] * (2 - index)
        name = tuple(name)
    if name <= latest:
        fail("The release version must exceed all existing release versions.")
    maximum = max(item[1] for item in versions)
    number = maximum + 1 if build_number is None else build_number
    if number <= maximum or number > 2100000000:
        fail("The build number must increase and be at most 2100000000.")
    return '.'.join(map(str, name)) + f"+{number}"


def clean():
    if run("git", "status", "--porcelain", capture=True):
        fail("Commit or stash your working-tree changes before releasing.")


def repository():
    remote = run("git", "remote", "get-url", "origin", capture=True)
    match = re.fullmatch(r"(?:git@github.com:|https://github.com/|ssh://git@github.com/)([\w.-]+/[\w.-]+?)(?:\.git)?", remote)
    if not match:
        fail("origin must point to a GitHub repository.")
    return match[1]


def history():
    previous = []
    for tag in run("git", "tag", "--list", "v*", capture=True).splitlines():
        if VERSION.fullmatch(tag[1:]):
            text = run("git", "show", f"{tag}:pubspec.yaml", capture=True)
            previous.extend([tag[1:], read_version(text)])
    return previous


def checksum(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def verify_android(checkout):
    properties = checkout / 'android/local.properties'
    sdk = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    if properties.exists():
        match = re.search(r'^sdk.dir=(.+)$', properties.read_text(), re.MULTILINE)
        if match:
            sdk = match[1].strip().replace('\\:', ':').replace('\\ ', ' ')
    if not sdk:
        fail("Set ANDROID_HOME or sdk.dir in android/local.properties for APK verification.")
    signers = list((Path(sdk) / 'build-tools').glob('*/apksigner'))
    if not signers:
        fail("Install Android SDK build-tools for APK signature verification.")
    signer = max(signers, key=lambda path: tuple(
        int(value) for value in re.findall(r'\d+', path.parent.name)))
    run(str(signer), 'verify', str(checkout / 'build/app/outputs/flutter-apk/app-release.apk'))
    output = run('jarsigner', '-J-Duser.language=en', '-J-Duser.country=US', '-verify',
                 str(checkout / 'build/app/outputs/bundle/release/app-release.aab'), capture=True)
    if 'jar verified.' not in output:
        fail("The Android app bundle signature did not verify.")


def publish(state, directory):
    clean()
    if run("git", "branch", "--show-current", capture=True) != state['branch']:
        fail(f"Switch to {state['branch']} before resuming.")
    if run("git", "rev-parse", "HEAD", capture=True) != state['commit']:
        fail("HEAD has changed since the release build; do not publish different source.")
    if run("git", "rev-parse", f"{state['tag']}^{{commit}}", capture=True) != state['commit']:
        fail("The release tag does not match the built commit.")
    repo = repository()
    if repo != state['repo']:
        fail("origin has changed since the release build.")
    for name, expected in state['assets'].items():
        asset = directory / name
        if not asset.is_file() or checksum(asset) != expected:
            fail(f"Release asset missing or modified: {name}")
    # An atomic, non-forced push either publishes both refs or neither.
    run("git", "push", "--atomic", "origin",
        f"{state['commit']}:refs/heads/{state['branch']}", f"refs/tags/{state['tag']}")
    releases = json.loads(run("gh", "api", "--paginate", "--slurp",
                             f"repos/{repo}/releases", capture=True))
    existing = next((release for page in releases for release in page
                     if release['tag_name'] == state['tag']), None)
    if existing and not existing['draft']:
        remote_assets = {asset['name']: asset for asset in existing['assets']}
        for name, digest in state['assets'].items():
            asset = remote_assets.get(name)
            if not asset or asset.get('digest') != f"sha256:{digest}":
                fail("A published release already exists with different or unverifiable assets.")
        print(existing['html_url'])
        return
    if not existing:
        run("gh", "release", "create", state['tag'], "--repo", repo,
            "--verify-tag", "--draft", "--title", f"Proxmie {state['version']}",
            "--notes-file", str(directory / 'release-notes.txt'))
    run("gh", "release", "upload", state['tag'], "--repo", repo, "--clobber",
        *(str(directory / name) for name in state['assets']))
    run("gh", "release", "edit", state['tag'], "--repo", repo, "--draft=false", "--latest")
    print(run("gh", "release", "view", state['tag'], "--repo", repo,
              "--json", "url", "--jq", ".url", capture=True))


def build_release(version, branch, repo):
    tag = 'v' + version.split('+')[0]
    directory = ROOT / 'build' / 'releases' / tag
    if directory.exists():
        fail(f"{directory} already exists. Use --resume {tag} if it is a completed build.")
    source = run("git", "rev-parse", "HEAD", capture=True)
    with tempfile.TemporaryDirectory(prefix='proxmie-release-') as temporary:
        checkout = Path(temporary) / 'source'
        run("git", "worktree", "add", "--detach", str(checkout), source)
        try:
            # Copy ignored build inputs; signing properties are never uploaded.
            for name in ('.env', 'android/key.properties', 'android/local.properties'):
                original = ROOT / name
                if original.is_file():
                    target = checkout / name
                    target.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copyfile(original, target)
                    target.chmod(0o600)
            pubspec = checkout / 'pubspec.yaml'
            pubspec.write_text(re.sub(r'^version:.*$', f'version: {version}',
                                      pubspec.read_text(), count=1, flags=re.MULTILINE))
            run("git", "add", "pubspec.yaml", cwd=checkout)
            run("git", "commit", "-m", f"chore: release {version}", cwd=checkout)
            commit = run("git", "rev-parse", "HEAD", cwd=checkout, capture=True)
            run("flutter", "pub", "get", "--enforce-lockfile", cwd=checkout)
            run("flutter", "analyze", cwd=checkout)
            run("flutter", "test", cwd=checkout)
            run("flutter", "build", "apk", "--release", cwd=checkout)
            run("flutter", "build", "appbundle", "--release", cwd=checkout)
            verify_android(checkout)
            run("flutter", "build", "macos", "--release", cwd=checkout)
            run("bash", "tool/package_macos_release.sh", version, cwd=checkout)
            # Protect changes made by the user while the long builds were running.
            clean()
            if run("git", "rev-parse", "HEAD", capture=True) != source or run(
                    "git", "branch", "--show-current", capture=True) != branch:
                fail("The source branch changed while building; no release was published.")
            directory.mkdir(parents=True)
            artifacts = {
                f'Proxmie-{version}-android.apk': 'build/app/outputs/flutter-apk/app-release.apk',
                f'Proxmie-{version}-android.aab': 'build/app/outputs/bundle/release/app-release.aab',
                f'Proxmie-{version}-macos.zip': f'build/releases/Proxmie-{version}-macos.zip',
            }
            for name, origin in artifacts.items():
                shutil.copyfile(checkout / origin, directory / name)
            sums = {name: checksum(directory / name) for name in artifacts}
            (directory / 'SHA256SUMS').write_text(''.join(f'{digest}  {name}\n' for name, digest in sums.items()))
            sums['SHA256SUMS'] = checksum(directory / 'SHA256SUMS')
            (directory / 'release-notes.txt').write_text(
                f'Proxmie {version}\n\nAndroid: APK for installation; AAB for Google Play upload.\n'
                'macOS: ad-hoc signed ZIP (not notarized).\n'
                'Supported connection platforms: Android and macOS.\n'
                f'\nSource commit: {commit}\nSHA256SUMS contains asset checksums.\n')
            run("git", "merge", "--ff-only", commit)
            run("git", "tag", "-a", tag, "-m", f"Proxmie {version}")
            state = dict(version=version, tag=tag, branch=branch, repo=repo,
                         commit=commit, assets=sums)
            (directory / 'release-state.json').write_text(json.dumps(state, indent=2) + '\n')
        finally:
            run("git", "worktree", "remove", "--force", str(checkout))
    print(f"Build complete. If publication fails, run: ./tool/release.sh --resume {tag}", flush=True)
    publish(state, directory)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--bump', choices=['patch', 'minor', 'major'], default='patch')
    parser.add_argument('--version', help='Explicit next stable version, optionally with +build')
    parser.add_argument('--build-number', type=int, help='Explicit increasing build number')
    parser.add_argument('--dry-run', action='store_true', help='Print the plan without builds, commits, or network calls')
    parser.add_argument('--resume', metavar='TAG', help='Resume publishing an already built release, e.g. v0.1.1')
    args = parser.parse_args()
    for tool in ('git', 'gh', 'flutter'):
        if not shutil.which(tool):
            fail(f"Install {tool} and put it on PATH before running this script.")
    if args.resume:
        if args.dry_run or args.version or args.build_number is not None or args.bump != 'patch':
            fail("--resume cannot be combined with version or dry-run options.")
        if not re.fullmatch(r'v\d+\.\d+\.\d+', args.resume):
            fail("Use a release tag such as v0.1.1.")
        run("gh", "auth", "status")
        directory = ROOT / 'build' / 'releases' / args.resume
        state = json.loads((directory / 'release-state.json').read_text())
        if state['tag'] != args.resume:
            fail("Release state does not match the requested tag.")
        publish(state, directory)
        return
    repo = repository()
    if not args.dry_run:
        if platform.system() != 'Darwin':
            fail("Run on macOS with Xcode and the Android SDK to build both supported platforms.")
        clean()
        if not (ROOT / 'android/key.properties').is_file():
            fail("Configure android/key.properties with the existing release keystore first.")
        signing = (ROOT / 'android/key.properties').read_text()
        key = re.search(r'^storeFile\s*=\s*(.+)$', signing, re.MULTILINE)
        if not key or not Path(key[1].strip()).is_absolute() or not Path(key[1].strip()).is_file():
            fail("Use an existing absolute storeFile path in android/key.properties for isolated builds.")
        if not (ROOT / '.env').is_file():
            fail("The Flutter .env asset is missing. Restore your local non-secret configuration.")
        run("gh", "auth", "status")
        run("git", "fetch", "origin", "--tags")
    version = next_version(read_version((ROOT / 'pubspec.yaml').read_text()),
                           args.bump, args.version, args.build_number, history())
    branch = run("git", "branch", "--show-current", capture=True)
    if not branch:
        fail("Check out a branch before releasing.")
    if not args.dry_run:
        remote_branch = f'refs/remotes/origin/{branch}'
        exists = subprocess.run(('git', 'show-ref', '--verify', '--quiet', remote_branch), cwd=ROOT)
        if exists.returncode == 0:
            ancestor = subprocess.run(('git', 'merge-base', '--is-ancestor', remote_branch, 'HEAD'), cwd=ROOT)
            if ancestor.returncode != 0:
                fail("The remote branch has commits missing locally. Integrate them before releasing.")
    print(f"Release {version} → {repo} from {branch}\n"
          "Check analysis/tests; build signed Android APK/AAB and macOS ZIP; write SHA256SUMS;\n"
          "commit pubspec version, tag, push branch/tag, upload a draft, then publish.", flush=True)
    if args.dry_run:
        print("Dry run: no changes. Version is based on locally available tags.\n"
              "A real release requires a clean tree, Android signing, and macOS/Xcode.")
        return
    build_release(version, branch, repo)


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, subprocess.CalledProcessError, OSError, ValueError) as error:
        print(f"Release stopped: {error}", file=sys.stderr)
        sys.exit(1)
