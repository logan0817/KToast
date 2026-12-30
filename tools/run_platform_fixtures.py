"""在独立云端模拟器分阶段执行平台专项，并核验设置恢复。"""

import argparse
import json
import os
import subprocess
import time

from run_device_matrix import (ROOT, OUTPUT as MATRIX_OUTPUT, FILES, TEST_PACKAGE,
                               artifacts, instrumentation_result, save_json,
                               startup_window_state)


OUTPUT = ROOT / 'build/reports/platform-fixtures'
TIMEOUTS = ('accessibility_non_interactive_ui_timeout_ms', 'accessibility_interactive_ui_timeout_ms')
GLOBAL_SETTINGS = {'enable_freeform_support': '1', 'force_resizable_activities': '1',
                   'window_animation_scale': '0', 'transition_animation_scale': '0', 'animator_duration_scale': '1'}
SETTINGS = [('secure', key) for key in TIMEOUTS] + [('global', key) for key in GLOBAL_SETTINGS]
CUTOUT = 'com.android.internal.display.cutout.emulation.tall'
# Android 15 SettingsState.MAX_WRITE_SETTINGS_DELAY_MILLIS。服务回读可早于异步写盘。
SETTINGS_WRITE_WINDOW_SECONDS = 2
STAGES = (
    ('noninteractive', 'KToastPlatformTest#recommendedTimeoutKeepsScopeVisibleBeyondLegacyShortDuration',
     'accessibilityTimeoutFixture', (10000, 0)),
    ('system-timeout', 'KToastPlatformTest#extendedSystemToastRemainsCancelableUntilPlatformDismissal',
     'accessibilityTimeoutFixture', (10000, 0)),
    ('interactive-button', 'KToastPlatformTest#customButtonUsesInteractiveRecommendedTimeout_withoutBubbleCancel',
     'interactiveTimeoutFixture', (0, 10000)),
    ('interactive-text', 'KToastPlatformTest#customPlainTextDoesNotUseInteractiveTimeout',
     'interactiveTimeoutFixture', (0, 10000)),
    ('compose-control', 'KToastComposeAccessibilityTest#declaredComposeControlUsesInteractiveTimeoutAndReleasesComposition',
     'interactiveTimeoutFixture', (0, 10000)),
    ('compose-text', 'KToastComposeAccessibilityTest#plainComposeTextDoesNotUseInteractiveTimeout',
     'interactiveTimeoutFixture', (0, 10000)),
    ('cutout', 'KToastWindowTest#cutoutFixtureKeepsEntireContentInsideSafeArea', 'displayCutoutFixture', (0, 0)),
    ('freeform', 'KToastMultiWindowTest#freeformFixtureUsesHostBounds_andHandlesTaskResize',
     'multiWindowFixture', (0, 0)),
)


def run_fixtures(serial, api=35):
    OUTPUT.mkdir(parents=True, exist_ok=True)
    report = {'commit': os.environ.get('GITHUB_SHA'), 'serial': serial, 'success': False, 'stages': {}}
    original = {}
    overlays = {}
    original_uid = None

    def adb(*args, timeout=60):
        process = subprocess.run(['adb', '-s', serial, *args], text=True, stdout=subprocess.PIPE,
                                 stderr=subprocess.STDOUT, timeout=timeout)
        if process.returncode:
            raise ValueError('adb 失败：' + process.stdout)
        return process.stdout

    def read_settings():
        return {namespace + '/' + key: adb('shell', 'settings', 'get', namespace, key).strip()
                for namespace, key in SETTINGS}

    def setting(namespace, key, value):
        adb('shell', 'settings', 'delete' if value == 'null' else 'put', namespace, key,
            *([] if value == 'null' else [str(value)]))
        actual = adb('shell', 'settings', 'get', namespace, key).strip()
        if actual != str(value):
            raise ValueError('设置回读不一致：' + key + '=' + actual)
        return actual

    def overlay_states():
        return {line[4:].strip(): line[:3] == '[x]' for line in
                adb('shell', 'cmd', 'overlay', 'list', '--user', '0').splitlines()
                if line.startswith(('[x] ', '[ ] ')) and '.display.cutout.emulation.' in line}

    def overlay(package, enabled):
        adb('shell', 'cmd', 'overlay', 'enable' if enabled else 'disable', '--user', '0', package)
        if overlay_states().get(package) != enabled:
            raise ValueError('缺口 overlay 回读不一致：' + package)

    def ready(require_focus=True):
        adb('wait-for-device', timeout=120)
        deadline = time.monotonic() + 120
        state = {}
        dismiss_requested = False
        while time.monotonic() < deadline:
            boot = adb('shell', 'getprop', 'sys.boot_completed').strip()
            if boot == '1':
                window = adb('shell', 'dumpsys', 'window')
                (OUTPUT / ('startup-window.txt' if require_focus else 'restored-window.txt')).write_text(window, encoding='utf-8')
                state = startup_window_state(window)
                # 用例启动要求可交互窗口；恢复只要求框架已启动且窗口服务可读取，随后逐项核验设置。
                if not require_focus or (state['focusedWindows'] and not state['anrFocused'] and not state['keyguardShowing']):
                    report['startup' if require_focus else 'restoredFramework'] = {'bootCompleted': boot, **state}
                    return
                # 桌面尚未取得焦点时注入按键可能触发输入分发超时。只在锁屏时请求一次解锁，再回读验证。
                if state['keyguardShowing'] and not state['anrFocused'] and not dismiss_requested:
                    adb('shell', 'wm', 'dismiss-keyguard')
                    dismiss_requested = True
            time.sleep(1)
        raise ValueError('专项模拟器启动检查超时：' + json.dumps({'bootCompleted': boot, **state}))

    def switch_adb_identity(action, expected_uid, evidence):
        # adbd 可能先于命令响应重启。只接受对应的断连错误，重连后必须验证实际身份。
        try:
            adb(action)
        except ValueError as error:
            if f'unable to connect for {action}: closed' not in str(error):
                raise
            evidence[action + 'ConnectionClosed'] = True
        adb('wait-for-device', timeout=60)
        actual = adb('shell', 'id', '-u').strip()
        evidence['adbUid'] = actual
        if actual != expected_uid:
            raise ValueError(f'adb {action} 后身份不一致，预期 {expected_uid}，实际 {actual}')

    def restart_framework(require_focus=True):
        # 窗口配置由 system_server 启动时读取。只重建其所属的 zygote，保留图形合成服务。
        if adb('shell', 'id', '-u').strip() != '0':
            switch_adb_identity('root', '0', report)
        # 停止 zygote 会连同 SettingsProvider 一起终止。等待调度窗口后仍须对新进程回读。
        time.sleep(SETTINGS_WRITE_WINDOW_SECONDS)
        before = adb('shell', 'pidof', 'system_server').strip()
        adb('shell', 'stop', 'zygote')
        try:
            adb('shell', 'setprop', 'sys.boot_completed', '0')
        finally:
            adb('shell', 'start', 'zygote')
        ready(require_focus)
        after = adb('shell', 'pidof', 'system_server').strip()
        if not before.isdigit() or not after.isdigit() or before == after:
            raise ValueError('未确认 system_server 已重建')
        report['startup' if require_focus else 'restoredFramework']['systemServerPids'] = [before, after]

    def diagnostics(folder):
        folder.mkdir(parents=True, exist_ok=True)
        for name, args in [('logcat', ('logcat', '-d', '-v', 'threadtime'))] + [
                (name, ('shell', 'dumpsys', name)) for name in ('window', 'activity', 'accessibility', 'display')]:
            try:
                (folder / (name + '.txt')).write_text(adb(*args, timeout=15), encoding='utf-8')
            except Exception as error:
                (folder / (name + '-error.txt')).write_text(str(error), encoding='utf-8')

    try:
        if not serial.startswith('emulator-') or adb('shell', 'getprop', 'ro.kernel.qemu').strip() != '1':
            raise ValueError('仅允许显式指定的专用模拟器')
        report['api'] = int(adb('shell', 'getprop', 'ro.build.version.sdk').strip())
        if report['api'] != api or api < 30:
            raise ValueError('实际设备 API 与专项要求不一致')
        report['fingerprint'] = adb('shell', 'getprop', 'ro.build.fingerprint').strip()
        report['abi'] = adb('shell', 'getprop', 'ro.product.cpu.abi').strip()
        actual = artifacts()
        expected = json.loads((MATRIX_OUTPUT / 'input.json').read_text(encoding='utf-8'))
        if actual != expected['artifacts'] or (report['commit'] and report['commit'] != expected['commit']):
            raise ValueError('专项产物摘要或构建提交不一致')
        report.update(artifacts=actual, buildCommit=expected['commit'])
        original_uid = adb('shell', 'id', '-u').strip()
        report['originalAdbUid'] = original_uid
        original = read_settings()
        overlays = overlay_states()
        report['originalSettings'] = dict(original)
        report['originalOverlays'] = dict(overlays)
        save_json(OUTPUT / 'result.json', report)
        if CUTOUT not in overlays:
            raise ValueError('专项模拟器不提供 tall 显示缺口')
        for key, value in GLOBAL_SETTINGS.items():
            setting('global', key, value)
        # 自由窗口支持在窗口服务启动时读取，不能仅以数据库回读证明能力已生效。
        try:
            restart_framework()
            applied = {key: adb('shell', 'settings', 'get', 'global', key).strip() for key in GLOBAL_SETTINGS}
            report['startup']['globalSettings'] = applied
            if applied != GLOBAL_SETTINGS:
                raise ValueError(f'专项重启后全局设置不一致，预期 {GLOBAL_SETTINGS}，实际 {applied}')
        except Exception:
            # 恢复会再次重启框架，须在此之前保存启动超时的现场。
            diagnostics(OUTPUT / 'startup-failure')
            raise
        for name in ('demo', 'tests'):
            result = adb('install', '-r', str(ROOT / FILES[name]), timeout=120)
            (OUTPUT / (name + '-install.txt')).write_text(result, encoding='utf-8')
            if 'Success' not in result:
                raise ValueError('专项 APK 安装失败：' + name)
        for name, test, flag, timeouts in STAGES:
            stage = {'test': TEST_PACKAGE + test, 'success': False}
            report['stages'][name] = stage
            try:
                for key, value in zip(TIMEOUTS, timeouts):
                    setting('secure', key, value)
                for package in overlays:
                    overlay(package, name == 'cutout' and package == CUTOUT)
                stage['settings'] = {key: adb('shell', 'settings', 'get', 'secure', key).strip() for key in TIMEOUTS}
                stage['overlays'] = overlay_states()
                raw = adb('shell', 'am', 'instrument', '-w', '-r', '-e', 'class', stage['test'],
                          '-e', flag, 'true', 'com.logan.ktoastapp.test/androidx.test.runner.AndroidJUnitRunner',
                          timeout=180)
                (OUTPUT / (name + '-instrumentation.txt')).write_text(raw, encoding='utf-8')
                stage['instrumentation'] = instrumentation_result(raw, {stage['test']})
                stage['success'] = stage['instrumentation']['success'] and not stage['instrumentation']['skipped']
                if not stage['success']:
                    raise ValueError('专项用例未通过：' + test)
            except Exception as error:
                stage['error'] = str(error)
                if isinstance(error, subprocess.TimeoutExpired) and error.stdout:
                    partial = error.stdout.decode(errors='replace') if isinstance(error.stdout, bytes) else error.stdout
                    (OUTPUT / (name + '-instrumentation.txt')).write_text(partial, encoding='utf-8')
                diagnostics(OUTPUT / name)
                adb('shell', 'am', 'force-stop', 'com.logan.ktoastapp')
            finally:
                save_json(OUTPUT / 'result.json', report)
    except Exception as error:
        report['error'] = str(error)
    finally:
        restoration = {'success': True, 'settings': {}, 'overlays': {}, 'errors': []}
        for namespace, key in SETTINGS:
            identity = namespace + '/' + key
            if identity in original:
                try:
                    restoration['settings'][identity] = setting(namespace, key, original[identity])
                except Exception as error:
                    restoration['errors'].append(str(error))
        # 先关后开，避免同类 overlay 互相替换，最终整组回读核验。
        for enabled in (False, True):
            for package, state in overlays.items():
                if state == enabled:
                    try:
                        overlay(package, state)
                    except Exception as error:
                        restoration['errors'].append(str(error))
        if overlays:
            try:
                restoration['overlays'] = overlay_states()
                if restoration['overlays'] != overlays:
                    raise ValueError('缺口 overlay 整组恢复不一致')
                restart_framework(require_focus=False)
                restoration['postRestartSettings'] = read_settings()
                for identity, actual in restoration['postRestartSettings'].items():
                    if actual != original[identity]:
                        restoration['errors'].append(
                            f'重启后设置恢复不一致：{identity}，预期 {original[identity]}，实际 {actual}')
                restoration['postRestartOverlays'] = overlay_states()
                if restoration['postRestartOverlays'] != overlays:
                    restoration['errors'].append('重启后缺口 overlay 恢复不一致')
            except Exception as error:
                restoration['errors'].append(str(error))
        if original_uid is not None:
            try:
                if original_uid != '0':
                    switch_adb_identity('unroot', original_uid, restoration)
                else:
                    restoration['adbUid'] = adb('shell', 'id', '-u').strip()
                    if restoration['adbUid'] != original_uid:
                        raise ValueError('adb 身份恢复不一致')
            except Exception as error:
                restoration['errors'].append(str(error))
        restoration['success'] = not restoration['errors']
        if restoration['errors']:
            diagnostics(OUTPUT / 'restoration-failure')
        report['restoration'] = restoration
        report['success'] = (not report.get('error') and restoration['success'] and
                             len(report['stages']) == len(STAGES) and
                             all(stage['success'] for stage in report['stages'].values()))
        save_json(OUTPUT / 'result.json', report)
    if not report['success']:
        raise ValueError('平台专项未全部通过，参见 ' + str(OUTPUT / 'result.json'))


def verify_report(api):
    """离线复核已有证据。后续重新构建或 prepare 后不能沿用旧的通过标记。"""
    expected = json.loads((MATRIX_OUTPUT / 'input.json').read_text(encoding='utf-8'))
    report = json.loads((OUTPUT / 'result.json').read_text(encoding='utf-8'))
    if api < 30 or report.get('api') != api or report.get('success') is not True or report.get('error'):
        raise ValueError('专项报告未通过或平台不一致')
    commit = expected['commit']
    if (report['commit'] != commit or report['buildCommit'] != commit or
            (os.environ.get('GITHUB_SHA') and os.environ['GITHUB_SHA'] != commit)):
        raise ValueError('专项报告与构建提交不一致')
    if report['artifacts'] != expected['artifacts'] or report['artifacts'] != artifacts():
        raise ValueError('专项报告、矩阵输入或当前产物摘要不一致，请使用同批产物重新运行专项')
    restored = report['restoration']
    if report.get('startup', {}).get('globalSettings') != GLOBAL_SETTINGS:
        raise ValueError('专项重启后全局设置记录缺失或不一致')
    if (restored['success'] is not True or restored['errors'] or not report['originalAdbUid'] or
            restored['adbUid'] != report['originalAdbUid'] or CUTOUT not in report['originalOverlays'] or
            restored['overlays'] != report['originalOverlays'] or
            restored.get('postRestartOverlays') != report['originalOverlays'] or
            restored.get('postRestartSettings') != report['originalSettings'] or
            set(report['originalSettings']) != {ns + '/' + key for ns, key in SETTINGS} or
            restored['settings'] != report['originalSettings']):
        raise ValueError('专项恢复记录不完整或与初始状态不一致')
    if set(report['stages']) != {name for name, *_ in STAGES}:
        raise ValueError('专项阶段集合不一致')
    for name, test, _, timeouts in STAGES:
        stage = report['stages'][name]
        method = TEST_PACKAGE + test
        raw = (OUTPUT / (name + '-instrumentation.txt')).read_text(encoding='utf-8')
        result = instrumentation_result(raw, {method})
        if (stage['test'] != method or stage['success'] is not True or stage.get('error') or
                not result['success'] or result['passed'] != [method] or result['skipped'] or
                result != stage['instrumentation'] or
                stage['settings'] != dict(zip(TIMEOUTS, map(str, timeouts))) or
                stage['overlays'] != {key: name == 'cutout' and key == CUTOUT for key in report['originalOverlays']}):
            raise ValueError('专项原始记录或测试条件不一致：' + name)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument('--serial')
    action.add_argument('--verify-only', action='store_true', help='只读核对当前产物与专项报告，不连接设备')
    parser.add_argument('--api', type=int, default=35)
    options = parser.parse_args()
    if not options.verify_only:
        run_fixtures(options.serial, options.api)
    try:
        verify_report(options.api)
    except (OSError, ValueError, KeyError, TypeError) as error:
        parser.error('专项证据复核失败：' + str(error))
    print('平台专项复核通过，API', options.api, '共', len(STAGES), '项')
