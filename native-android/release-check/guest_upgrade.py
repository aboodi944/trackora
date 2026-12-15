"""Use the installed app UI on a fresh, offline Actions emulator only."""
import os
import re
import subprocess
import time
from xml.etree import ElementTree as ET

PKG = 'com.trackora.itassets'


def shell(*args):
    return subprocess.check_output(['adb', 'shell', *args], timeout=16, text=True)


def inspect_ui(label, tap=False):
    deadline = time.monotonic() + 25
    visible = []
    while time.monotonic() < deadline:
        try:
            shell('uiautomator', 'dump', '/sdcard/trackora-check.xml')
            tree = ET.fromstring(shell('cat', '/sdcard/trackora-check.xml'))
        except (ET.ParseError, subprocess.SubprocessError):
            time.sleep(1)
            continue
        visible = []
        for node in reversed(list(tree.iter('node'))):
            if node.get('package') != PKG:
                continue
            text = node.get('text', '')
            if text:
                visible.append(text)
            if label not in text or (tap and label != text):
                continue
            if tap:
                left, top, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
                if right <= left or bottom <= top:
                    continue
                shell('input', 'tap', str((left + right)//2), str((top + bottom)//2))
            print('Verified', label, flush=True)
            return
        time.sleep(0.5)
    # Disposable inventory only. Limit error reporting to known status messages.
    print('Visible import messages:', [v[:100] for v in visible if v.startswith(
        ('No assets imported', 'The workspace', 'Records differ', 'Could not verify', 'Imported ', 'Checking guest'))])
    raise AssertionError('Timed out waiting for ' + label)


def launch():
    shell('am', 'start', '-W', '-n', PKG + '/com.example.MainActivity')


if __name__ == '__main__':
    assert os.environ.get('GITHUB_ACTIONS') == 'true'
    assert shell('getprop', 'ro.kernel.qemu').strip() == '1'
    assert shell('getprop', 'ro.build.version.sdk').strip() == '35'
    launch()
    inspect_ui('Settings', tap=True)
    inspect_ui('Import guest assets', tap=True)
    inspect_ui('Imported 2 assets. 0 were already present.')
    inspect_ui('Import guest assets', tap=True)
    inspect_ui('Imported 0 assets. 2 were already present.')
    shell('am', 'force-stop', PKG)
    launch()
    inspect_ui('Assets', tap=True)
    for expected in ('TR-043', '000043', 'جهاز-٤٣', '000044', 'مختبر'):
        inspect_ui(expected)
    print('PASS: non-debug UI imported both guest records once and retained them after restart')
