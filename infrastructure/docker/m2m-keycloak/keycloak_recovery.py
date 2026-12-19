"""LOCAL backup and isolated SQL restore; no service start or data deletion."""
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


def check_manifest(path, cfg, expected):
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
                data.get('image') == ops.IMAGE and data.get('database') == 'keycloakdb' and
                data.get('phase') in PHASES and data.get('archive_catalog') == 'verified' and
                isinstance(data.get('project'), str) and
                re.fullmatch(r'sixpay-keycloak-kci07-[a-z0-9][a-z0-9-]{0,39}', data['project']) and
                data['project'] != cfg['compose_project'], 'Archive provenance or compatibility mismatch')
    ops.require(type(data.get('size')) is int and data['size'] == path.stat().st_size > 0 and
                isinstance(expected, str) and re.fullmatch(r'[a-f0-9]{64}', expected) and
                data.get('sha256') == expected and install.fingerprint(path) == expected,
                'Archive checksum or size mismatch')
    return data


def pg_version(cfg, compose):
    version = install.read(cfg, install.pg_command(compose, 'psql', '-X', '-w', '-Atq', '-v',
                                                  'ON_ERROR_STOP=1', '-c', 'SHOW server_version_num'))
    ops.require(re.fullmatch(r'15[0-9]{4}', version), 'PostgreSQL 15 required')
    return int(version)


def catalog(cfg, archive):
    result = install.docker_call(cfg, ['run', '--rm', '-i', '--pull', 'never', '--network', 'none',
                                      '--entrypoint', 'pg_restore', 'postgres:15', '--list'],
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
    data = check_manifest(path, cfg, args.archive_sha256)
    version = pg_version(cfg, compose)
    evidence = path.with_suffix('.dump.evidence.json')
    if evidence.exists():
        ops.require(not evidence.is_symlink() and evidence.stat().st_size <= 65536, 'Invalid version evidence')
        with evidence.open(encoding='utf-8') as stream:
            ev = json.load(stream, object_pairs_hook=ops.unique_object)
        ops.require(ev.get('sha256') == args.archive_sha256 and type(ev.get('postgres_version_num')) is int
                    and 150000 <= ev['postgres_version_num'] <= version, 'PostgreSQL version evidence mismatch')
    else:
        # KCI07-03 post-initialization archives did not record server version.
        ops.require(args.source_pg15_confirmed, 'Confirm source PostgreSQL 15 compatibility from independent evidence')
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
                                         '--exit-on-error', '--no-owner', '--no-privileges', '-w', '-d', 'keycloakdb'),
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


def execute(cfg, args):
    ops.require(cfg['environment'] == 'local', 'Recovery only supported in LOCAL')
    life.guard(cfg)
    native = install.load_native(args.native_db_config) if args.native_db_config else None
    ops.require(bool(native) != bool(args.postgres_container_id) and
                (native or install.full_id(args.postgres_container_id)), 'Choose exactly one database strategy')
    ops.require(not any((args.deploy, args.final_env_file, args.master_id, args.bootstrap_id, args.bootstrap_user)),
                'Initialization options not applicable')
    ops.require(args.env_file and args.backup_dir, 'External final dotenv and restricted backup directory required')
    env = ops.external_file(args.env_file)
    directory = install.protected_dir(args.backup_dir)
    if args.operation == 'backup':
        ops.require(install.full_id(args.container_id) and not any((args.archive, args.archive_sha256,
                    args.source_pg15_confirmed, args.isolated_restore)), 'Backup requires exact Keycloak ID; restore options forbidden')
    else:
        ops.require(not args.container_id and args.archive and args.archive_sha256 and args.isolated_restore and
                    args.backup_phase == 'operational', 'Restore requires archive, SHA256 and explicit isolated restore attestation')
        raw = Path(args.archive)
        ops.require(raw.is_absolute() and not raw.is_symlink() and raw.resolve().parent == directory,
                    'Archive must be directly inside selected protected directory')
        path = raw.resolve(strict=True)
        check_manifest(path, cfg, args.archive_sha256)
    if args.dry_run:
        print('PLAN_ONLY: offline inputs validated; no database or Docker operation')
        return 0
    ops.require(args.confirm == cfg['compose_project'], 'Explicit project confirmation required')
    install.storage_guard(cfg, args, native, args.container_id)
    compose, model = life.prepare(cfg, env, native)
    ops.require(all(model['services']['keycloak']['environment'].get(k) is None for k in install.BOOTSTRAP),
                'Bootstrap-free dotenv required')
    install.readiness(cfg, compose, native)
    if args.operation == 'backup':
        return backup(cfg, args, compose, directory, native, model)
    return restore(cfg, args, compose, path, native)
