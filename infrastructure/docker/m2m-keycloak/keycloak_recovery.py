"""Environment-aware backup and isolated SQL restore; no service start or data deletion."""
import datetime
import json
import os
from pathlib import Path
import re
import subprocess
import time

import keycloak_ops as ops
import keycloak_lifecycle as life
import keycloak_installation as install


PHASES = {'operational', 'pre-upgrade', 'post-initialization'}


def check_manifest(path, cfg, expected, source_project=None, required_phase=None):
    manifest = path.with_suffix('.dump.json')
    ops.require(path.suffix == '.dump' and path.is_file() and not path.is_symlink(), 'Regular dump required')
    ops.require(manifest.is_file() and not manifest.is_symlink() and manifest.stat().st_size <= 65536,
                'Valid backup manifest required')
    if os.name != 'nt':
        for item in (path, manifest):
            st = item.stat()
            ops.require(st.st_uid == os.geteuid() and st.st_mode & 0o077 == 0, 'Restricted archive and manifest required')
    with manifest.open(encoding='utf-8') as stream:
        data = json.load(stream, object_pairs_hook=ops.unique_object)
    ops.require(isinstance(data, dict) and data.get('environment') == cfg['environment'] and
                data.get('image') == ops.keycloak_image(cfg) and data.get('database') == ops.database(cfg) and
                data.get('phase') in PHASES and data.get('archive_catalog') == 'verified' and
                life.project_matches_environment(cfg['environment'], data.get('project')) and
                data['project'] != cfg['compose_project'], 'Archive provenance or compatibility mismatch')
    ops.require(cfg['environment'] == 'local' or source_project is not None,
                'Independent source project required for non-LOCAL restore')
    ops.require(source_project is None or source_project == data['project'], 'Archive source project mismatch')
    ops.require(required_phase is None or data['phase'] == required_phase, 'Archive phase mismatch')
    ops.require(type(data.get('size')) is int and data['size'] == path.stat().st_size > 0 and
                isinstance(expected, str) and re.fullmatch(r'[a-f0-9]{64}', expected) and
                data.get('sha256') == expected and install.fingerprint(path) == expected,
                'Archive checksum or size mismatch')
    return data


def source_version(path, expected, confirmed, major=15):
    evidence = path.with_suffix('.dump.evidence.json')
    if evidence.exists() or evidence.is_symlink():
        ops.require(evidence.is_file() and not evidence.is_symlink() and evidence.stat().st_size <= 65536,
                    'Invalid version evidence')
        if os.name != 'nt':
            st = evidence.stat()
            ops.require(st.st_uid == os.geteuid() and st.st_mode & 0o077 == 0,
                        'Restricted version evidence required')
        with evidence.open(encoding='utf-8') as stream:
            ev = json.load(stream, object_pairs_hook=ops.unique_object)
        ops.require(isinstance(ev, dict) and ev.get('sha256') == expected and
                    type(ev.get('postgres_version_num')) is int and
                    major * 10000 <= ev['postgres_version_num'] < (major + 1) * 10000, 'PostgreSQL version evidence mismatch')
        return ev['postgres_version_num']
    ops.require(major == 15 and confirmed, 'Independent PostgreSQL version evidence required; legacy attestation is PG15 only')
    return None


def pg_version(cfg, compose):
    version = install.read(cfg, install.pg_command(compose, 'psql', '-X', '-w', '-Atq', '-v',
                                                  'ON_ERROR_STOP=1', '-c', 'SHOW server_version_num'))
    ops.require(re.fullmatch(str(ops.postgres_major(cfg)) + r'[0-9]{4}', version), 'PostgreSQL major differs from explicit profile')
    return int(version)


def catalog(cfg, archive):
    result = install.docker_call(cfg, ['run', '--rm', '-i', '--pull', 'never', '--network', 'none',
                                      '--entrypoint', 'pg_restore', ops.pg_image(cfg), '--list'],
                                 timeout=120, stdin=archive, stdout=subprocess.DEVNULL)
    ops.require(result.returncode == 0, 'Archive catalog check failed')
    archive.seek(0)


def no_sessions(cfg, compose):
    sql = 'SELECT NOT EXISTS (SELECT 1 FROM pg_stat_activity WHERE datname=current_database() AND pid<>pg_backend_pid())'
    ops.require(install.read(cfg, install.pg_command(compose, 'psql', '-X', '-w', '-Atq', '-v',
                                                    'ON_ERROR_STOP=1', '-c', sql)) == 't',
                'Other database sessions present; exclusive restore window required')


def backup(cfg, args, compose, directory, native, model):
    cid = args.container_id
    ops.check(life.target(cfg, cid, native=native) == ('running', 'healthy'), 'Healthy initialized Keycloak required')
    install.match_runtime(cfg, cid, model, False)
    version = pg_version(cfg, compose)
    started = time.monotonic()
    path = install.backup(cfg, compose, directory, args.backup_phase)
    # Existing common backup writes the base manifest; publish supplementary evidence
    # separately so initialization manifests and existing tests remain compatible.
    with install.exclusive_file(path.with_suffix('.dump.evidence.json')) as out:
        out.write((json.dumps({'sha256': install.fingerprint(path), 'postgres_version_num': version,
                               'duration_seconds': round(time.monotonic() - started, 3),
                               'utc': datetime.datetime.now(datetime.timezone.utc).isoformat(),
                               'status': 'LOCAL_ARCHIVE_VERIFIED', 'offsite': 'NOT_RUN'}, indent=2) + '\n').encode())
        out.flush(); os.fsync(out.fileno())
    print('ARCHIVE: ' + path.name)
    print('NOT_RUN: encrypted offsite copy, retention, restore test')
    return 0


def restore(cfg, args, compose, path, native):
    ops.require(not install.project_ids(cfg, 'keycloak'), 'Restore target must have no Keycloak container')
    data = check_manifest(path, cfg, args.archive_sha256, getattr(args, 'source_project', None),
                          getattr(args, 'required_archive_phase', None))
    version = pg_version(cfg, compose)
    source = source_version(path, args.archive_sha256, args.source_pg15_confirmed, ops.postgres_major(cfg))
    ops.require(source is None or source <= version, 'PostgreSQL version evidence mismatch')
    install.require_empty_db(cfg, compose)
    no_sessions(cfg, compose)
    with path.open('rb') as archive:
        catalog(cfg, archive)
        # Check bytes on the same handle used for restore.
        import hashlib
        digest = hashlib.sha256()
        for block in iter(lambda: archive.read(1024 * 1024), b''):
            digest.update(block)
        ops.require(digest.hexdigest() == args.archive_sha256, 'Archive changed after validation')
        archive.seek(0)
        install.storage_guard(cfg, args, native)
        ops.require(not install.project_ids(cfg, 'keycloak'), 'Keycloak appeared on restore target')
        install.require_empty_db(cfg, compose)
        no_sessions(cfg, compose)
        try:
            result = install.docker_call(cfg, install.pg_command(compose, 'pg_restore', '--single-transaction',
                                         '--exit-on-error', '--no-owner', '--no-privileges', '-w', '-d', ops.database(cfg)),
                                         timeout=900, stdin=archive, stdout=subprocess.DEVNULL)
            ops.require(result.returncode == 0, 'Restore failed')
            sql = "SELECT count(*) FROM public.realm WHERE name IN ('master','sixpay-m2m')"
            ops.check(install.read(cfg, install.pg_command(compose, 'psql', '-X', '-w', '-Atq', '-v',
                                                          'ON_ERROR_STOP=1', '-c', sql)) == '2', 'Restored realm readback failed')
        except (Exception, KeyboardInterrupt):
            raise life.Uncertain('Restore attempted; inspect isolated database before retry; do not start Keycloak') from None
    print('RESTORED_SQL: isolated database; source project=' + data['project'])
    print('NOT_RUN: IAM identity/credential continuity, revoked identity reconciliation, runtime startup, RTO acceptance')
    print('STOP: keep target offline until independent recovery approval; never run duplicate active signing identities')
    return 0


def validate_args(args):
    ops.require(getattr(args, 'operation', None) in ('backup', 'restore'), 'Recovery operation required')
    ops.require(args.environment in ops.ENVIRONMENTS, 'Explicit environment required')
    ops.validate_review({'environment': args.environment}, args)
    ops.require(args.env_file and args.backup_dir, 'External dotenv and restricted backup directory required')
    ops.require(bool(args.native_db_config) != bool(args.postgres_container_id) and
                (args.native_db_config or install.full_id(args.postgres_container_id)),
                'Choose exactly one database strategy')
    ops.require(not any((args.deploy, args.final_env_file, args.master_id, args.bootstrap_id, args.bootstrap_user,
                         getattr(args, 'resume_permanent_admin_id', None))), 'Initialization options not applicable')
    ops.require(args.dry_run or args.confirm, 'Explicit project confirmation required')
    source = getattr(args, 'source_project', None)
    if args.operation == 'backup':
        ops.require(install.full_id(args.container_id) and not any((args.archive, args.archive_sha256,
                    args.source_pg15_confirmed, args.isolated_restore, source)) and
                    args.backup_phase in ('operational', 'pre-upgrade'),
                    'Backup requires exact Keycloak ID; restore options forbidden')
    else:
        ops.require(not args.container_id and args.archive and re.fullmatch(r'[a-f0-9]{64}', args.archive_sha256 or '')
                    and args.isolated_restore and args.backup_phase == 'operational',
                    'Restore requires archive, SHA256 and explicit isolated restore attestation')
        ops.require((source is None and args.environment == 'local') or
                    life.project_matches_environment(args.environment, source),
                    'Valid independent source project required for this environment')


def execute(cfg, args):
    validate_args(args)
    ops.require(cfg['environment'] == args.environment, 'Environment mismatch')
    life.guard(cfg)
    ops.validate_review(cfg, args)
    native = install.load_native(args.native_db_config) if args.native_db_config else None
    ops.require_native_strategy(cfg, native)
    env = ops.external_file(args.env_file)
    directory = install.protected_dir(args.backup_dir)
    if args.operation == 'restore':
        raw = Path(args.archive)
        ops.require(raw.is_absolute() and not raw.is_symlink() and raw.resolve().parent == directory,
                    'Archive must be directly inside selected protected directory')
        path = raw.resolve(strict=True)
        check_manifest(path, cfg, args.archive_sha256, getattr(args, 'source_project', None),
                       getattr(args, 'required_archive_phase', None))
        if cfg['environment'] != 'local':
            source_version(path, args.archive_sha256, args.source_pg15_confirmed, ops.postgres_major(cfg))
    if args.dry_run:
        print('PLAN_ONLY: offline inputs validated; no database or Docker operation')
        return 0
    ops.confirm_operation(cfg, args)
    install.storage_guard(cfg, args, native, args.container_id)
    compose, model = life.prepare(cfg, env, native)
    ops.require(all(model['services']['keycloak']['environment'].get(k) is None for k in install.BOOTSTRAP),
                'Bootstrap-free dotenv required')
    install.readiness(cfg, compose, native)
    if args.operation == 'backup':
        return backup(cfg, args, compose, directory, native, model)
    return restore(cfg, args, compose, path, native)
