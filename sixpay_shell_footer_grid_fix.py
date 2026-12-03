#!/usr/bin/env python3
"""SIXPAY shell footer grid fix — local only, no Git commands."""
import argparse
import difflib
from pathlib import Path

REL = Path('frontend/src/app/layout/shell/shell.component.scss')
OLD = '''.sp-shell__container {
  height: 100%;
  min-height: 0;
  background: transparent;
}'''
NEW = '''sp-header {
  grid-row: 1;
}

.sp-shell__error {
  grid-row: 2;
}

.sp-shell__container {
  grid-row: 3;
  height: 100%;
  min-height: 0;
  background: transparent;
}

sp-footer {
  grid-row: 4;
}'''


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo', type=Path, default=Path('.'), help='Repository root')
    commands = parser.add_mutually_exclusive_group(required=True)
    commands.add_argument('--dry-run', action='store_true')
    commands.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    file = args.repo.resolve() / REL
    if not file.is_file():
        parser.error(f'File not found: {file}')
    data = file.read_bytes()
    newline = '\r\n' if b'\r\n' in data else '\n'
    original = data.decode('utf-8-sig')
    normalized = original.replace('\r\n', '\n')
    if NEW in normalized:
        print('Already applied; no changes.')
        return
    if normalized.count(OLD) != 1:
        parser.error('Expected shell CSS anchor not found exactly once; refusing to modify file.')
    if normalized.count('grid-template-rows: auto auto minmax(0, 1fr) auto;') != 1:
        parser.error('Grid row model does not match the reviewed SHA; refusing to modify file.')
    updated = normalized.replace(OLD, NEW, 1)
    diff = ''.join(difflib.unified_diff(normalized.splitlines(True), updated.splitlines(True), fromfile=str(REL), tofile=str(REL)))
    print(diff or 'No diff')
    if args.apply:
        encoded = updated.replace('\n', newline).encode('utf-8')
        if data.startswith(b'\xef\xbb\xbf'):
            encoded = b'\xef\xbb\xbf' + encoded
        file.write_bytes(encoded)
        print('Applied locally:', REL)
    else:
        print('Dry-run only; no file was modified.')

if __name__ == '__main__':
    main()
