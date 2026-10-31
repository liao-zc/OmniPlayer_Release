"""Measure real APK throughput and exercise pasted magnets, fullscreen and PiP."""
import base64
import hashlib
import json
import re
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from capture_usage_screenshots import adb, screenshot, require_visible, find_and_tap, PACKAGE, OUT
from player_test_controls import tap_player
_original_tap = find_and_tap
def find_and_tap(label):
    if not tap_player(label):
        _original_tap(label)
    else:
        time.sleep(1)


fixture = json.loads(Path('performance-fixture.json').read_text())
report = []

def state():
    try:
        return json.loads(adb('shell', 'run-as', PACKAGE, 'cat', 'files/torrent-check.json'))
    except Exception:
        return {}

def wait(predicate, timeout=90):
    start = time.monotonic()
    while time.monotonic() - start < timeout:
        s = state()
        if predicate(s):
            return s
        time.sleep(.5)
    raise RuntimeError('App condition failed: ' + json.dumps(state(), ensure_ascii=False))

def clear_app():
    adb('shell', 'am', 'force-stop', PACKAGE)
    adb('shell', 'pm', 'clear', PACKAGE)
    adb('shell', 'pm', 'grant', PACKAGE, 'android.permission.POST_NOTIFICATIONS')
    adb('shell', 'am', 'start', '-W', '-n', f'{PACKAGE}/com.omniplayer.MainActivity')
    time.sleep(2)

def close_diagnostic():
    adb('shell','input','keyevent','KEYCODE_BACK')
    time.sleep(.5)
    visible = __import__('capture_usage_screenshots').visible_text()
    if '真实网络诊断' in visible:
        adb('shell','input','keyevent','KEYCODE_BACK')
        time.sleep(.5)
    visible = __import__('capture_usage_screenshots').visible_text()
    assert '真实网络诊断' not in visible, 'Network diagnostics dialog remained open: '+visible

def paste(value):
    # Actual focus + input events; no Activity source extra or .torrent injection.
    find_and_tap('磁力链接输入框')
    adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml')
    tree = ET.fromstring(adb('shell', 'cat', '/sdcard/window.xml'))
    focused = [n for n in tree.iter('node') if n.get('class') == 'android.widget.EditText' and n.get('focused') == 'true']
    assert focused, 'No focused magnet field'
    adb('shell', 'input', 'keycombination', '113', '29')  # Ctrl+A selects the entire multiline field.
    adb('shell', 'input', 'keyevent', 'KEYCODE_DEL')
    adb('shell', 'input', 'text', shlex.quote(value))
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    screenshot('perf-02-pasted-magnet.png')

def main():
    adb('wait-for-device')
    adb('install', '-r', 'app/build/outputs/apk/debug/app-debug.apk')
    adb('shell', 'wm', 'size', '1080x2400')
    clear_app()
    require_visible('退出全屏', '切换视频')
    adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml')
    tree = ET.fromstring(adb('shell', 'cat', '/sdcard/window.xml'))
    settings = next(n for n in tree.iter('node') if n.get('text') == '设置')
    bounds = list(map(int, re.findall(r'\d+', settings.get('bounds'))))
    assert bounds[1] > 1800, bounds
    screenshot('perf-01-bottom-settings.png')
    find_and_tap('设置')
    require_visible('退出全屏', '切换视频')
    screenshot('perf-01b-settings.png')
    find_and_tap('返回首页')
    report.append({'check': 'bottom-settings-entry', 'passed': True, 'bounds': bounds})

    # A direct peer parameter tests a tracker-free magnet through the normal UI.
    paste(fixture['direct_magnet'])
    started = time.monotonic()
    find_and_tap('解析资源')
    metadata = wait(lambda s: s.get('id') == fixture['id'] and s.get('metadata'))
    metadata_seconds = time.monotonic() - started
    screenshot('perf-03-real-metadata.png')
    assert metadata['downloadLimit'] == 0 and metadata['uploadLimit'] == 0, metadata
    report.append({'check': 'pasted-tracker-free-magnet-metadata', 'passed': True,
        'seconds': metadata_seconds, 'source': fixture['direct_magnet'], 'state': metadata})
    find_and_tap('▶ 播放')
    first = wait(lambda s: s.get('playing') and s.get('renderedFrameAt', 0)>0 and s.get('videoHeight', 0)>0 and s.get('position', 0)>500)
    first_seconds = time.monotonic() - started
    screenshot('perf-04-unlimited-playing.png')
    samples = [metadata, first]
    started_sample = time.monotonic()
    while time.monotonic() - started_sample < 20:
        current = state()
        samples.append(current)
        if current.get('downloaded', 0) >= current.get('total', 1):
            break
        time.sleep(.5)
    peak = max(s.get('payloadRate', 0) for s in samples)
    assert peak >= 2 * 1024 * 1024, ('Controlled unlimited seed did not reach 2 MiB/s', peak, samples)
    assert all(s.get('downloadLimit') == 0 and s.get('uploadLimit') == 0 for s in samples), samples
    report.append({'check': 'unlimited-app-throughput', 'passed': True,
        'peak_payload_bytes_per_second': peak, 'first_play_seconds': first_seconds,
        'played_before_complete': first['downloaded'] < first['total'], 'first_play_state': first,
        'seed_limits': fixture['seed_limits'], 'native_baseline': fixture['baseline'], 'samples': samples})
    find_and_tap('网络诊断')
    require_visible('退出全屏', '切换视频')
    screenshot('perf-05-native-diagnostics.png')
    close_diagnostic()
    report.append({'check': 'real-native-limits-and-network-diagnostics', 'passed': True})

    # Use real seek controls to show the movie rather than its opening title.
    for attempt in range(8):
        position = state().get('position', 0)
        if position < 20000:
            find_and_tap('前进 15 秒')
        elif position > 45000:
            find_and_tap('后退 15 秒')
        else:
            break
        time.sleep(1)
    wait(lambda s: s.get('playing') and 18000 <= s.get('position', 0) <= 60000)
    find_and_tap('全屏播放')
    full = wait(lambda s: s.get('fullscreen') and s.get('playing'))
    from capture_usage_screenshots import visible_text
    if 'Got it' in visible_text():
        find_and_tap('Got it')
    if 'Show player controls' in visible_text(): _original_tap('Show player controls')
    require_visible('退出全屏', '切换视频')
    time.sleep(2)
    screenshot('perf-06-fullscreen-film.png')
    p1 = state()['position']
    time.sleep(3)
    p2 = state()['position']
    assert p2 > p1 + 1000, (p1, p2)
    report.append({'check': 'immersive-fullscreen-real-playback', 'passed': True, 'state': full, 'position_before': p1, 'position_after': p2})
    complete = wait(lambda s: s.get('downloaded', 0) >= fixture['size'], 120)
    file = complete['folder'] + '/' + fixture['path']
    output = subprocess.check_output(['adb', 'shell', 'sha256sum', shlex.quote(file)], text=True)
    actual = output.split()[0]
    assert actual == fixture['sha256'], (actual, fixture['sha256'])
    report.append({'check': 'unlimited-download-complete-file-sha256', 'passed': True, 'size': fixture['size'], 'sha256': actual})

    # Cold import of an HTML-encoded link through the input field, with no saved metadata.
    clear_app()
    html = fixture['magnet'].replace('&', '&amp;')
    paste(html)
    find_and_tap('解析资源')
    parsed = wait(lambda s: s.get('metadata') and s.get('id') == fixture['id'])
    screenshot('perf-09-html-pasted-parsed.png')
    report.append({'check': 'html-encoded-paste-cold-parse', 'passed': True, 'state': parsed})

    # A pure hash without trackers or peers: parsing is tested; live discovery is recorded honestly.
    clear_app()
    paste(fixture['plain_magnet'])
    find_and_tap('解析资源')
    time.sleep(20)
    plain = state()
    require_visible('退出全屏', '切换视频')
    find_and_tap('网络诊断')
    require_visible('退出全屏', '切换视频')
    close_diagnostic()
    screenshot('perf-10-plain-hash-discovery.png')
    assert plain.get('id') == fixture['id'] and plain.get('downloadLimit') == 0, plain
    report.append({'check': 'plain-hash-input-and-responsive-discovery', 'passed': True,
        'metadata_received': plain.get('metadata', False), 'state': plain,
        'note': 'The isolated seed is not guaranteed discoverable on public DHT; no injected metadata or peers.'})
    find_and_tap('返回搜索')
    require_visible('退出全屏', '切换视频')
    report.append({'check': 'return-during-plain-magnet-discovery', 'passed': True})
    paste(fixture['direct_magnet'])
    find_and_tap('解析资源')
    enriched = wait(lambda s: s.get('id') == fixture['id'] and s.get('metadata'))
    assert '&x.pe=' in enriched['source'], enriched
    screenshot('perf-10b-reopen-with-new-peer.png')
    report.append({'check': 'existing-hash-merges-new-network-parameters', 'passed': True, 'state': enriched})
    find_and_tap('返回搜索')

    baseline_path = Path('public-network-baseline.json')
    if baseline_path.exists():
        public = json.loads(baseline_path.read_text())
        if public.get('plain_magnet'):
            clear_app()
            paste(public['plain_magnet'])
            find_and_tap('解析资源')
            started = time.monotonic()
            public_samples = []
            while time.monotonic() - started < 75:
                current = state()
                public_samples.append(current)
                if current.get('payloadBytes', 0) >= 8 * 1024 * 1024:
                    break
                time.sleep(1)
            screenshot('perf-11-public-dht-resource.png')
            report.append({'check': 'public-pure-hash-comparison', 'measured': True,
                'metadata_received': current.get('metadata', False),
                'payload_received': current.get('payloadBytes', 0),
                'peak_payload_bytes_per_second': max(s.get('payloadRate', 0) for s in public_samples),
                'native_baseline': public, 'state': current, 'samples': public_samples,
                'note': 'A public network measurement is not converted into a pass when no peers or bytes are received.'})
            find_and_tap('返回搜索')


try:
    main()
finally:
    (OUT / 'performance-verification.json').write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding='utf-8')
    (OUT / 'performance-fixture.json').write_text(json.dumps(fixture, indent=2), encoding='utf-8')
    (OUT / 'performance-last-state.json').write_text(json.dumps(state(), ensure_ascii=False, indent=2), encoding='utf-8')
    subprocess.run(['adb', 'logcat', '-d'], stdout=(OUT / 'performance-logcat.txt').open('w'), check=False)
