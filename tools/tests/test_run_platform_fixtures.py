import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import run_platform_fixtures as fixtures
from run_device_matrix import all_tests, required_tests


class PlatformFixturesTest(unittest.TestCase):
    def test_normal_matrix_and_fixtures_cover_every_declared_device_test(self):
        special = {fixtures.TEST_PACKAGE + test for _, test, _, _ in fixtures.STAGES}
        self.assertEqual(all_tests(), required_tests(35) | special)
        self.assertFalse(required_tests(35) & special)

    def exercise(self, *, serial='emulator-5554', qemu='1', skipped=None, failed=None,
                 restore_failure=False, artifact_mismatch=False, restored_window=None, review=None,
                 startup_windows=(), unroot_closed=False, uid_restored=True, root_closed=False, root_applied=True,
                 unchanged_pid=False, restart_drift=None):
        commands = []
        settings = {namespace + '/' + key: 'null' for namespace, key in fixtures.SETTINGS}
        persisted = settings.copy()
        overlay = False
        instrument_count = 0
        uid = '2000'
        framework_starts = 0
        pending_windows = iter(startup_windows)

        def wait(seconds):
            if seconds >= 2:
                persisted.update(settings)

        def run(command, **kwargs):
            nonlocal overlay, instrument_count, uid, framework_starts
            args = command[3:]
            commands.append(args)
            text = ''
            if args[:2] == ['shell', 'getprop']:
                text = {'ro.kernel.qemu': qemu, 'ro.build.version.sdk': '35',
                        'ro.build.fingerprint': 'test-only', 'ro.product.cpu.abi': 'x86_64',
                        'sys.boot_completed': '1'}[args[2]]
            elif args[:2] == ['shell', 'id']:
                text = uid
            elif args[0] in ('root', 'unroot'):
                is_root = args[0] == 'root'
                if (is_root and root_applied) or (not is_root and uid_restored):
                    uid = '0' if is_root else '2000'
                if (is_root and root_closed) or (not is_root and unroot_closed):
                    return subprocess.CompletedProcess(command, 1, f'adb: unable to connect for {args[0]}: closed\n')
            elif args[:2] == ['shell', 'settings']:
                identity = args[3] + '/' + args[4]
                if args[2] == 'get':
                    text = settings[identity]
                elif args[2] == 'delete':
                    if not restore_failure:
                        settings[identity] = 'null'
                else:
                    settings[identity] = args[5]
            elif args[:3] == ['shell', 'cmd', 'overlay']:
                if args[3] == 'list':
                    text = ('[x] ' if overlay else '[ ] ') + fixtures.CUTOUT
                else:
                    overlay = args[3] == 'enable'
            elif args[:3] == ['shell', 'dumpsys', 'window']:
                desktop = 'WINDOW MANAGER\nmCurrentFocus=Window{abc com.android.launcher/.Launcher}'
                text = next(pending_windows, desktop) if framework_starts == 1 else (
                    restored_window if restored_window is not None else desktop)
            elif args == ['shell', 'pidof', 'system_server']:
                text = '500' if unchanged_pid else str(500 + framework_starts)
            elif args == ['shell', 'start', 'zygote']:
                framework_starts += 1
                settings.update(persisted)
                if restart_drift == framework_starts:
                    settings['global/animator_duration_scale'] = '0' if framework_starts == 1 else '1'
                    overlay = True
            elif args[0] == 'install':
                text = 'Success'
            elif args[:3] == ['shell', 'am', 'instrument']:
                instrument_count += 1
                test = args[args.index('class') + 1]
                klass, method = test.split('#')
                code = -3 if skipped == instrument_count else -2 if failed == instrument_count else 0
                text = ('INSTRUMENTATION_STATUS: class=' + klass + '\nINSTRUMENTATION_STATUS: test=' + method +
                        '\nINSTRUMENTATION_STATUS_CODE: ' + str(code) + '\nINSTRUMENTATION_CODE: -1\n')
            return subprocess.CompletedProcess(command, 0, text)

        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder)
            (output / 'input.json').write_text(json.dumps({'commit': 'same', 'artifacts': {}}))
            with patch.object(fixtures, 'OUTPUT', output / 'fixtures'), \
                    patch.object(fixtures, 'MATRIX_OUTPUT', output), \
                    patch.object(fixtures, 'artifacts', return_value={'bad': {}} if artifact_mismatch else {}), \
                    patch.dict(fixtures.os.environ, {'GITHUB_SHA': 'same'}), \
                    patch.object(fixtures.time, 'sleep', side_effect=wait), \
                    patch.object(fixtures.subprocess, 'run', side_effect=run):
                try:
                    fixtures.run_fixtures(serial)
                except ValueError:
                    pass
                if review:
                    review(output)
            report = json.loads((output / 'fixtures/result.json').read_text())
        return report, commands, settings, overlay

    def test_offline_review_rejects_previous_test_apk_even_when_report_passed(self):
        def review(output):
            fixtures.verify_report(35)
            changed = {'tests': {'sha256': 'new'}}
            (output / 'input.json').write_text(json.dumps({'commit': 'same', 'artifacts': changed}))
            with patch.object(fixtures, 'artifacts', return_value=changed), self.assertRaisesRegex(ValueError, '摘要'):
                fixtures.verify_report(35)
        self.exercise(review=review)

    def test_offline_review_detects_disk_changes_and_inconsistent_restoration(self):
        def review(output):
            with patch.object(fixtures, 'artifacts', return_value={'changed': {}}), self.assertRaisesRegex(ValueError, '摘要'):
                fixtures.verify_report(35)
            path = output / 'fixtures/result.json'
            report = json.loads(path.read_text())
            report['restoration']['adbUid'] = '0'
            path.write_text(json.dumps(report))
            with self.assertRaisesRegex(ValueError, '恢复'):
                fixtures.verify_report(35)
        self.exercise(review=review)

    def test_offline_review_requires_both_post_restart_snapshots(self):
        def review(output):
            path = output / 'fixtures/result.json'
            original = path.read_text()
            for key in ('postRestartSettings', 'postRestartOverlays'):
                for missing in (True, False):
                    with self.subTest(key=key, missing=missing):
                        report = json.loads(original)
                        if missing:
                            del report['restoration'][key]
                        else:
                            report['restoration'][key] = {}
                        path.write_text(json.dumps(report))
                        with self.assertRaisesRegex(ValueError, '恢复'):
                            fixtures.verify_report(35)
        self.exercise(review=review)

    def test_offline_review_rejects_skipped_runner_despite_success_flag(self):
        def review(output):
            path = output / 'fixtures/compose-control-instrumentation.txt'
            path.write_text(path.read_text().replace('STATUS_CODE: 0', 'STATUS_CODE: -3'))
            with self.assertRaisesRegex(ValueError, 'compose-control'):
                fixtures.verify_report(35)
        self.exercise(review=review)

    def test_all_eight_stages_require_real_terminal_success_and_restore_original_values(self):
        report, commands, settings, overlay = self.exercise()
        self.assertTrue(report['success'])
        self.assertEqual(8, len(report['stages']))
        self.assertEqual(8, sum(command[:3] == ['shell', 'am', 'instrument'] for command in commands))
        self.assertTrue(all(value == 'null' for value in settings.values()))
        self.assertFalse(overlay)
        self.assertTrue(report['restoration']['success'])
        self.assertEqual('2000', report['restoration']['adbUid'])
        self.assertNotIn(['reboot'], commands)
        self.assertEqual(2, commands.count(['shell', 'stop', 'zygote']))
        self.assertEqual(2, commands.count(['shell', 'start', 'zygote']))
        self.assertNotIn(['shell', 'stop'], commands)
        self.assertEqual(['500', '501'], report['startup']['systemServerPids'])
        self.assertEqual(['501', '502'], report['restoredFramework']['systemServerPids'])
        self.assertEqual(['10000', '0'], list(report['stages']['noninteractive']['settings'].values()))
        self.assertEqual(['0', '10000'], list(report['stages']['interactive-button']['settings'].values()))
        self.assertEqual(['10000', '0'], list(report['stages']['system-timeout']['settings'].values()))
        self.assertEqual(['0', '10000'], list(report['stages']['compose-control']['settings'].values()))
        self.assertEqual(['0', '10000'], list(report['stages']['compose-text']['settings'].values()))
        self.assertTrue(report['stages']['cutout']['overlays'][fixtures.CUTOUT])

    def test_real_devices_and_unverified_artifacts_never_reach_mutations(self):
        for options in ({'serial': 'physical'}, {'qemu': '0'}, {'artifact_mismatch': True}):
            with self.subTest(options=options):
                report, commands, _, _ = self.exercise(**options)
                self.assertFalse(report['success'])
                self.assertFalse(any(command[0] in ('install', 'reboot', 'root', 'unroot') or
                                     command[:2] == ['shell', 'settings'] for command in commands))

    def test_skip_or_failure_collects_all_eight_stages_and_restores_settings(self):
        for options in ({'skipped': 2}, {'failed': 5}):
            with self.subTest(options=options):
                report, _, settings, _ = self.exercise(**options)
                self.assertFalse(report['success'])
                self.assertEqual(8, len(report['stages']))
                self.assertTrue(report['restoration']['success'])
                self.assertTrue(all(value == 'null' for value in settings.values()))

    def test_restoration_failure_cannot_be_reported_as_success(self):
        report, _, _, _ = self.exercise(restore_failure=True)
        self.assertFalse(report['success'])
        self.assertTrue(all(stage['success'] for stage in report['stages'].values()))
        self.assertFalse(report['restoration']['success'])
        self.assertTrue(report['restoration']['errors'])

    def test_restart_drift_preserves_both_actual_values_and_fails_after_eight_passes(self):
        report, _, _, _ = self.exercise(restart_drift=2)
        restored = report['restoration']
        self.assertEqual(8, sum(stage['success'] for stage in report['stages'].values()))
        self.assertFalse(report['success'])
        self.assertFalse(restored['success'])
        self.assertEqual('null', restored['settings']['global/animator_duration_scale'])
        self.assertEqual('1', restored['postRestartSettings']['global/animator_duration_scale'])
        self.assertTrue(restored['postRestartOverlays'][fixtures.CUTOUT])
        self.assertEqual(2, len(restored['errors']))
        self.assertIn('预期 null，实际 1', restored['errors'][0])
        self.assertEqual('2000', restored['adbUid'])

    def test_startup_drift_stops_before_instrumentation_and_still_restores(self):
        report, _, _, _ = self.exercise(restart_drift=1)
        self.assertFalse(report['success'])
        self.assertEqual({}, report['stages'])
        self.assertEqual('0', report['startup']['globalSettings']['animator_duration_scale'])
        self.assertIn('全局设置', report['error'])
        self.assertTrue(report['restoration']['success'])

    def test_root_connection_close_requires_verified_uid_before_framework_stop(self):
        for applied in (True, False):
            with self.subTest(applied=applied):
                report, commands, _, _ = self.exercise(root_closed=True, root_applied=applied)
                start = commands.index(['root'])
                self.assertEqual([['wait-for-device'], ['shell', 'id', '-u']], commands[start + 1:start + 3])
                self.assertTrue(report['rootConnectionClosed'])
                self.assertEqual(applied, report['success'])
                self.assertEqual(applied, ['shell', 'stop', 'zygote'] in commands)
                self.assertEqual(8 if applied else 0, len(report['stages']))

    def test_unroot_connection_close_requires_reconnect_and_matching_uid(self):
        for restored in (True, False):
            with self.subTest(restored=restored):
                report, commands, _, _ = self.exercise(unroot_closed=True, uid_restored=restored)
                start = commands.index(['unroot'])
                self.assertEqual([['wait-for-device'], ['shell', 'id', '-u']], commands[start + 1:start + 3])
                self.assertEqual(1, commands.count(['unroot']))
                self.assertTrue(report['restoration']['unrootConnectionClosed'])
                self.assertEqual('2000' if restored else '0', report['restoration']['adbUid'])
                self.assertEqual(restored, report['restoration']['success'])
                self.assertEqual(restored, report['success'])

    def test_restoration_does_not_require_an_activity_to_hold_focus(self):
        report, _, _, _ = self.exercise(restored_window='WINDOW MANAGER\nmCurrentFocus=null')
        self.assertTrue(report['success'])
        self.assertEqual([], report['restoredFramework']['focusedWindows'])
        self.assertTrue(report['restoration']['success'])

    def test_existing_window_service_cannot_replace_a_verified_restart(self):
        report, _, _, _ = self.exercise(unchanged_pid=True)
        self.assertFalse(report['success'])
        self.assertIn('system_server', report['error'])
        self.assertEqual({}, report['stages'])
        self.assertFalse(report['restoration']['success'])

    def test_startup_waits_for_focus_without_injecting_keys_and_dismisses_keyguard_once(self):
        unfocused = 'WINDOW MANAGER\nmCurrentFocus=null'
        locked = 'WINDOW MANAGER\nmCurrentFocus=Window{abc Keyguard}\nisKeyguardShowing=true'
        report, commands, _, _ = self.exercise(startup_windows=(unfocused, locked, locked))
        self.assertTrue(report['success'])
        self.assertFalse(any(c[:2] == ['shell', 'input'] for c in commands))
        self.assertEqual(1, commands.count(['shell', 'wm', 'dismiss-keyguard']))
        self.assertEqual(['Window{abc com.android.launcher/.Launcher}'], report['startup']['focusedWindows'])

    def test_restoration_still_requires_a_valid_window_service(self):
        report, _, _, _ = self.exercise(restored_window="Can't find service: window")
        self.assertFalse(report['success'])
        self.assertFalse(report['restoration']['success'])


if __name__ == '__main__':
    unittest.main()
