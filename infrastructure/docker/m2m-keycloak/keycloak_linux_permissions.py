"""Linux read-only file permission audit for external IAM deployment inputs."""
import argparse
import os
from pathlib import Path
import stat
import sys

import keycloak_ops as ops


def audit_file(value, private=False, service_key=False):
    path = ops.external_file(value)
    ops.require(Path(value) == path, 'Use a canonical absolute file path without symlinks')
    st = path.stat()
    ops.require(stat.S_ISREG(st.st_mode) and st.st_nlink == 1, 'Regular single-linked file required')
    owner = os.geteuid()
    mask = stat.S_IMODE(st.st_mode)
    if private:
        ops.require(st.st_uid == owner and mask & ~0o600 == 0,
                    'Private operator file must be owner-only, mode 0600 or stricter')
    elif service_key:
        ops.require(st.st_uid in (0, owner) and mask & ~0o640 == 0,
                    'Service key must be root/operator-owned, mode 0640 or stricter')
    else:
        ops.require(st.st_uid in (0, owner) and mask & ~0o644 == 0,
                    'Public trust file must be root/operator-owned, mode 0644 or stricter')
    ops.require(os.access(path, os.R_OK), 'Selected file is not readable by the current operator')
    return path


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--private-file', action='append', default=[], help='Operator dotenv or JSON; repeat')
    p.add_argument('--service-key', action='append', default=[], help='PEM service private key; repeat')
    p.add_argument('--public-file', action='append', default=[], help='CA or public certificate; repeat')
    p.add_argument('--backup-dir', action='append', default=[], help='Existing restricted directory; repeat')
    args = p.parse_args(argv)
    try:
        ops.require(sys.platform.startswith('linux'), 'Permission audit requires Linux')
        ops.require(any((args.private_file, args.service_key, args.public_file, args.backup_dir)),
                    'At least one explicit path required')
        for value in args.private_file:
            audit_file(value, private=True)
        for value in args.service_key:
            audit_file(value, service_key=True)
        for value in args.public_file:
            audit_file(value)
        from keycloak_installation import protected_dir
        for value in args.backup_dir:
            directory = protected_dir(value)
            ops.require(Path(value) == directory, 'Use a canonical absolute backup directory')
        print('PASS: selected Linux file ownership, modes and operator readability')
        print('NOT_RUN: actual container/Caddy identity access, ACL review and runtime TLS checks')
        return 0
    except ops.Blocked as exc:
        print('BLOCKED: ' + str(exc), file=sys.stderr)
        return 2
    except (Exception, KeyboardInterrupt):
        print('BLOCKED: permission audit failed', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
