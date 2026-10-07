import importlib.util
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch


spec = importlib.util.spec_from_file_location(
    'release', Path(__file__).resolve().parents[2] / 'tool/release.py')
release = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release)


class VersionTests(unittest.TestCase):
    def test_patch_with_legacy_pubspec(self):
        self.assertEqual(release.next_version('0.1.0', 'patch', None, None, []), '0.1.1+2')

    def test_remote_history_sets_version_and_build_floor(self):
        self.assertEqual(release.next_version('0.1.0', 'minor', None, None,
                                            ['0.3.5+12']), '0.4.0+13')

    def test_major_resets_minor_and_patch(self):
        self.assertEqual(release.next_version('0.3.5+12', 'major', None, None, []), '1.0.0+13')

    def test_explicit_version_and_build(self):
        self.assertEqual(release.next_version('0.1.0', 'patch', '1.0.0+20', None, []), '1.0.0+20')

    def test_rejects_reused_versions_and_builds(self):
        for version, build in [('0.1.0', None), ('0.2.0', 1), ('0.2.0+1', None),
                               ('0.2.0', 2100000001), ('0.2.0-beta', None)]:
            with self.subTest(version=version, build=build), self.assertRaises(RuntimeError):
                release.next_version('0.1.0', 'patch', version, build, [])


class PublishTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)
        (self.directory / 'app.apk').write_bytes(b'signed fixture')
        (self.directory / 'release-notes.txt').write_text('Fixture notes')
        self.state = dict(branch='main', commit='abc', tag='v0.1.1', version='0.1.1+2',
                          repo='PradyX/proxmie', assets={'app.apk': release.checksum(self.directory / 'app.apk')})
        self.calls = []
        self.existing = []
        self.upload_failure = False

    def command(self, *args, **kwargs):
        self.calls.append(args)
        if args[:3] == ('git', 'branch', '--show-current'):
            return 'main'
        if args[:2] == ('git', 'rev-parse'):
            return 'abc'
        if args[:2] == ('gh', 'api'):
            return json.dumps([self.existing])
        if args[:3] == ('gh', 'release', 'upload') and self.upload_failure:
            raise subprocess.CalledProcessError(1, args)
        return ''

    def publish(self):
        with patch.object(release, 'run', side_effect=self.command), \
                patch.object(release, 'clean'), \
                patch.object(release, 'repository', return_value='PradyX/proxmie'):
            release.publish(self.state, self.directory)

    def test_publishes_only_after_assets_upload(self):
        self.publish()
        actions = [call[2] for call in self.calls if call[:2] == ('gh', 'release')]
        self.assertEqual(actions, ['create', 'upload', 'edit', 'view'])
        push = next(call for call in self.calls if call[:2] == ('git', 'push'))
        self.assertIn('--atomic', push)
        self.assertNotIn('--force', push)

    def test_failed_upload_leaves_draft(self):
        self.upload_failure = True
        with self.assertRaises(subprocess.CalledProcessError):
            self.publish()
        self.assertFalse(any(call[:3] == ('gh', 'release', 'edit') for call in self.calls))

    def test_resume_reuses_draft(self):
        self.existing = [dict(tag_name='v0.1.1', draft=True)]
        self.publish()
        self.assertFalse(any(call[:3] == ('gh', 'release', 'create') for call in self.calls))

    def test_modified_artifact_fails_before_push(self):
        (self.directory / 'app.apk').write_bytes(b'modified')
        with self.assertRaises(RuntimeError):
            self.publish()
        self.assertFalse(any(call[:2] == ('git', 'push') for call in self.calls))

    def test_published_release_is_never_overwritten(self):
        self.existing = [dict(tag_name='v0.1.1', draft=False, assets=[])]
        with self.assertRaises(RuntimeError):
            self.publish()
        self.assertFalse(any(call[:3] == ('gh', 'release', 'upload') for call in self.calls))

    def test_resume_after_publication_verifies_existing_assets(self):
        self.existing = [dict(tag_name='v0.1.1', draft=False, html_url='https://example.invalid/release',
                             assets=[dict(name='app.apk', digest='sha256:' + self.state['assets']['app.apk'])])]
        self.publish()
        self.assertFalse(any(call[:2] == ('gh', 'release') for call in self.calls))


class IsolatedBuildTests(unittest.TestCase):
    def test_success_commits_version_and_retains_resumable_assets(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)

            def git(*args):
                return subprocess.check_output(('git', *args), cwd=root, text=True).strip()

            git('init', '-b', 'main')
            git('config', 'user.name', 'Release Test')
            git('config', 'user.email', 'release-test@example.invalid')
            (root / 'pubspec.yaml').write_text('name: fixture\nversion: 0.1.0\n')
            (root / '.gitignore').write_text('build/\n.env\nandroid/key.properties\n')
            git('add', '.')
            git('commit', '-m', 'fixture')
            (root / '.env').write_text('fixture-local-config')
            (root / 'android').mkdir()
            (root / 'android/key.properties').write_text('fixture-private-signing')
            artifacts = ('build/app/outputs/flutter-apk/app-release.apk',
                         'build/app/outputs/bundle/release/app-release.aab',
                         'build/releases/Proxmie-0.1.1+2-macos.zip')

            def command(*args, cwd=None, capture=False):
                if args[0] in ('flutter', 'bash'):
                    for name in artifacts:
                        asset = cwd / name
                        asset.parent.mkdir(parents=True, exist_ok=True)
                        asset.write_bytes(b'fixture-release-artifact')
                    return None
                result = subprocess.run(args, cwd=cwd or root, check=True, text=True,
                                        stdout=subprocess.PIPE, stderr=subprocess.PIPE)
                return result.stdout.strip() if capture else None

            with patch.object(release, 'ROOT', root), \
                    patch.object(release, 'run', side_effect=command), \
                    patch.object(release, 'verify_android'), \
                    patch.object(release, 'publish') as publish:
                release.build_release('0.1.1+2', 'main', 'PradyX/proxmie')
                publish.assert_called_once()
            self.assertEqual(release.read_version((root / 'pubspec.yaml').read_text()), '0.1.1+2')
            self.assertEqual(git('rev-parse', 'v0.1.1^{commit}'), git('rev-parse', 'HEAD'))
            state = json.loads((root / 'build/releases/v0.1.1/release-state.json').read_text())
            self.assertEqual(state['commit'], git('rev-parse', 'HEAD'))
            self.assertEqual(len(state['assets']), 4)
            self.assertNotIn('.env', git('ls-files').splitlines())
            self.assertNotIn('android/key.properties', git('ls-files').splitlines())
            self.assertEqual(git('status', '--porcelain'), '')
            self.assertEqual(len(git('worktree', 'list').splitlines()), 1)

    def test_failed_build_preserves_source_version_and_branch(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)

            def git(*args):
                return subprocess.check_output(('git', *args), cwd=root, text=True).strip()

            git('init', '-b', 'main')
            git('config', 'user.name', 'Release Test')
            git('config', 'user.email', 'release-test@example.invalid')
            (root / 'pubspec.yaml').write_text('name: fixture\nversion: 0.1.0\n')
            git('add', 'pubspec.yaml')
            git('commit', '-m', 'fixture')
            original = git('rev-parse', 'HEAD')

            def command(*args, cwd=None, capture=False):
                if args[0] == 'flutter':
                    raise subprocess.CalledProcessError(1, args)
                result = subprocess.run(args, cwd=cwd or root, check=True, text=True,
                                        stdout=subprocess.PIPE, stderr=subprocess.PIPE)
                return result.stdout.strip() if capture else None

            with patch.object(release, 'ROOT', root), \
                    patch.object(release, 'run', side_effect=command), \
                    patch.object(release, 'publish') as publish:
                with self.assertRaises(subprocess.CalledProcessError):
                    release.build_release('0.1.1+2', 'main', 'PradyX/proxmie')
                publish.assert_not_called()
            self.assertEqual(git('rev-parse', 'HEAD'), original)
            self.assertEqual(release.read_version((root / 'pubspec.yaml').read_text()), '0.1.0')
            self.assertEqual(git('tag', '--list'), '')
            self.assertEqual(len(git('worktree', 'list').splitlines()), 1)


if __name__ == '__main__':
    unittest.main()
