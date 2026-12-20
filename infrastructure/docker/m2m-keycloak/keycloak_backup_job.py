"""Linux scheduled backup adapter; delegates exclusively to the existing backup CLI."""
import argparse
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import sys

import keycloak_ops as ops
import keycloak_installation as ind
import keycloak_lifecycle as life
from keycloak_linux_permissions import audit_file

FIELDS = {'environment', 'ops_config', 'env_file', 'backup_dir', 'container_id',
          'postgres_container_id', 'native_db_config', 'approval_ref', 'reviewed_plan_sha256'}


def restricted_file(value):
    return audit_file(value, private=True)


def trusted_ca(value):
    return audit_file(value)


def read_job(value):
    path = restricted_file(value)
    ops.require(path.stat().st_size <= 65536, 'Job configuration too large')
    with path.open(encoding='utf-8') as stream:
        job = json.load(stream, object_pairs_hook=ops.unique_object)
    ops.require(isinstance(job, dict) and set(job) == FIELDS, 'Invalid backup job fields')
    ops.require(job['environment'] in ops.ENVIRONMENTS and ind.full_id(job['container_id']),
                'Explicit deployment environment and full Keycloak container ID required')
    ops.require(bool(job['native_db_config']) != bool(job['postgres_container_id']) and
                (job['native_db_config'] is None or isinstance(job['native_db_config'], str)) and
                (job['postgres_container_id'] is None or ind.full_id(job['postgres_container_id'])),
                'Exactly one approved database strategy required')
    ops.require(isinstance(job['approval_ref'], str) and
                re.fullmatch(r'[A-Za-z0-9_.:/-]{1,120}', job['approval_ref']),
                'Recorded schedule approval reference required')
    reviewed = job['reviewed_plan_sha256']
    ops.require(reviewed is None or isinstance(reviewed, str) and re.fullmatch(r'[a-f0-9]{64}', reviewed),
                'Invalid reviewed plan digest')
    return job


def plan(value):
    job = read_job(value)
    cfg_path = restricted_file(job['ops_config'])
    env_path = restricted_file(job['env_file'])
    directory = ind.protected_dir(job['backup_dir'])
    ops.require(Path(job['backup_dir']) == directory, 'Use an absolute canonical backup directory')
    cfg = ops.load_config(str(cfg_path), job['environment'])
    life.guard(cfg)
    ops.require(job['environment'] == 'local' or job['approval_ref'] == cfg['approval_ref'],
                'Schedule approval must match the non-LOCAL target approval')
    ca = trusted_ca(cfg['ca_file'])
    ops.require_native_strategy(cfg, job['native_db_config'])
    # Bind the review to exact input bytes and selected target. Never print individual
    # file digests or configuration values; the plan digest is private evidence.
    inputs = {'config': ind.fingerprint(cfg_path), 'dotenv': ind.fingerprint(env_path),
              'ca': ind.fingerprint(ca)}
    db_args = ['--postgres-container-id', job['postgres_container_id']]
    if job['native_db_config'] is not None:
        native_path = restricted_file(job['native_db_config'])
        native = ind.load_native(str(native_path))
        inputs['native'] = ind.fingerprint(native_path)
        inputs['native_ca'] = ind.fingerprint(trusted_ca(native['ca_file']))
        db_args = ['--native-db-config', str(native_path)]
    # Re-review after changes to the operational implementation, Compose model or job
    # parameters. Include the native overlay even for Docker strategy conservatively.
    files = set(life.FILES) | {'docker-compose.native-postgres.yml', 'keycloak_backup_job.py',
                               'keycloak_ops.py', 'keycloak_installation.py', 'keycloak_lifecycle.py',
                               'keycloak_recovery.py', 'iam_target.py', 'keycloak_linux_permissions.py'}
    if ops.native_profile(cfg):
        files.add('docker-compose.native-profile.yml')
    inputs['implementation'] = {name: ind.fingerprint(ops.ROOT / name) for name in sorted(files)}
    payload = {'job': {k: v for k, v in job.items() if k != 'reviewed_plan_sha256'},
               'inputs': inputs, 'project': cfg['compose_project']}
    digest = hashlib.sha256(json.dumps(payload, sort_keys=True, separators=(',', ':')).encode()).hexdigest()
    command = ['backup', '--environment', job['environment'], '--config', str(cfg_path),
               '--env-file', str(env_path), '--backup-dir', str(directory),
               '--container-id', job['container_id'], *db_args, '--backup-phase', 'operational']
    return job, cfg, directory, digest, command


@contextmanager
def exclusive_job(directory):
    import fcntl
    path = directory / '.sixpay-iam-backup.lock'
    # Keep the inode for the lifetime of the directory; never unlink a held lock.
    fd = os.open(path, os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW | os.O_CLOEXEC | os.O_NONBLOCK, 0o600)
    try:
        st = os.fstat(fd)
        ops.require(stat.S_ISREG(st.st_mode) and st.st_uid == os.geteuid() and st.st_nlink == 1 and
                    st.st_mode & 0o077 == 0, 'Restricted backup lock required')
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise ops.Blocked('Another scheduled backup holds the lock') from None
        yield
    finally:
        os.close(fd)


def execute(value, dry_run):
    ops.require(sys.platform.startswith('linux'), 'Scheduled backup kit requires Linux')
    job, cfg, directory, digest, command = plan(value)
    if dry_run:
        result = ops.main(command + ['--dry-run'])
        if result == 0:
            print('PLAN_SHA256: ' + digest)
            print('REVIEW_REQUIRED: record this digest in the protected job file after independent approval')
        return result
    ops.require(job['reviewed_plan_sha256'] == digest, 'No matching reviewed backup plan; run dry-run and obtain approval')
    with exclusive_job(directory):
        # Repeat the inputs and authorization check under the lock before invoking CLI.
        current, selected, selected_dir, current_digest, current_command = plan(value)
        ops.require(current == job and selected == cfg and selected_dir == directory and
                    current_digest == digest and current_command == command, 'Backup plan changed before execution')
        result = ops.main(command + ['--dry-run'])
        if result != 0:
            return result
        current, selected, selected_dir, current_digest, current_command = plan(value)
        ops.require(current == job and selected == cfg and selected_dir == directory and
                    current_digest == digest and current_command == command, 'Backup plan changed during dry-run')
        # The scheduled invocation uses the already recorded human review. The
        # successful offline dry-run alone is not authorization for this invocation.
        result = ops.main(command + ['--confirm', cfg['compose_project']] +
                          (['--dry-run-confirmed'] if job['environment'] != 'local' else []))
        if result == 0:
            print('SCHEDULED_BACKUP_COMPLETE: operational archive only')
        return result


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--job', required=True, help='Absolute protected external job JSON')
    mode = p.add_mutually_exclusive_group(required=True)
    mode.add_argument('--dry-run', action='store_true')
    mode.add_argument('--run', action='store_true')
    args = p.parse_args(argv)
    try:
        return execute(args.job, args.dry_run)
    except ops.Blocked as exc:
        print('BLOCKED: ' + str(exc), file=sys.stderr)
        return 2
    except (Exception, KeyboardInterrupt):
        # Paths, configuration, secret values and raw subprocess output are private.
        print('BLOCKED: scheduled backup configuration or lock failure', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
