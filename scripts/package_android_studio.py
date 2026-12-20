#!/usr/bin/env python3
"""Package only committed project sources and documentation from HEAD, excluding local files and secrets."""
from pathlib import Path
from security_check import check, git

ROOT = Path(__file__).resolve().parents[1]
DIST = ROOT / 'dist' / 'publication'

def main():
    if not check() or not check(history=True):
        raise SystemExit('Publication blocked by security check.')
    dirty = git('status', '--porcelain', '--untracked-files=normal').strip()
    if dirty:
        raise SystemExit('Publication blocked: commit or clean working tree changes before packaging HEAD.')
    for entry in git('ls-tree', '-r', 'HEAD').splitlines():
        if entry.startswith(b'120000 '):
            raise SystemExit('Publication blocked: symlink entry found in HEAD.')
    DIST.mkdir(parents=True, exist_ok=True)
    dest = DIST / 'VistulaChecker-AndroidStudio.zip'
    git('archive', '--format=zip', '--prefix=VistulaChecker/', '-o', str(dest), 'HEAD')
    print('Created dist/publication/VistulaChecker-AndroidStudio.zip (sources only; no APK/AAB/mapping).')

if __name__ == '__main__':
    main()
