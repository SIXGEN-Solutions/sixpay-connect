"""Guarded maintenance across environments. Reset stays LOCAL; no new version admitted."""
import copy
import json
from pathlib import Path
import re
import sys

import keycloak_ops as ops
import keycloak_lifecycle as life
import keycloak_installation as install
import keycloak_recovery as recovery

OPERATIONS = ('upgrade', 'rollback', 'reset')


def candidate(value, cfg=None):
    match = re.fullmatch(r'quay\.io/keycloak/keycloak:(\d+\.\d+\.\d+)@sha256:[0-9a-f]{64}', value or '')
    ops.require(match is not None, 'Explicit Keycloak version and image digest required')
    current = tuple(map(int, re.search(r':(\d+)\.(\d+)\.(\d+)', ops.keycloak_image(cfg or {})).groups()))
    target = tuple(map(int, match.group(1).split('.')))
    ops.require(target > current, 'Candidate version must be newer than the qualified reference')
    return match.group(1)


def ref(value):
    return isinstance(value, str) and re.fullmatch(r'[A-Za-z0-9_.:/-]{1,120}', value) is not None


def validate_args(args):
    """Pure guard; run before even loading target configuration."""
    ops.require(args.environment in ops.ENVIRONMENTS and args.operation in OPERATIONS,
                'Explicit maintenance operation and environment required')
    ops.require(args.operation != 'reset' or args.environment == 'local', 'Reset forbidden outside LOCAL')
    ops.validate_review({'environment': args.environment}, args)
    source = getattr(args, 'source_project', None)
    ops.require(not source or args.operation == 'rollback', 'Source project only applies to rollback')
    if args.operation == 'rollback':
        ops.require((source is None and args.environment == 'local') or
                    life.project_matches_environment(args.environment, source),
                    'Valid independent source project required for this environment')
    ops.require(args.env_file and args.backup_dir, 'External final dotenv and restricted backup directory required')
    ops.require(bool(args.native_db_config) != bool(args.postgres_container_id) and
                (not args.postgres_container_id or install.full_id(args.postgres_container_id)),
                'Choose exactly one database strategy')
    ops.require(not any((args.deploy, args.final_env_file, args.master_id, args.bootstrap_id, args.bootstrap_user)),
                'Initialization options not applicable')
    ops.require(args.backup_phase == 'operational', 'Maintenance selects its own backup phase')
    ops.require(args.dry_run or (args.confirm and args.maintenance_reviewed),
                'Explicit project confirmation and prior reviewed dry-run required')
    if args.operation == 'upgrade':
        candidate(args.candidate_image)
        ops.require(ref(args.change_ref) and ref(args.qualification_ref), 'Change and compatibility qualification references required')
        ops.require(install.full_id(args.container_id) and not any((args.archive, args.archive_sha256,
                    args.isolated_restore, args.source_pg15_confirmed, args.reset_volume, args.disposable_reset)),
                    'Upgrade requires exact Keycloak ID; restore/reset options forbidden')
        ops.require(args.dry_run or args.prepare_upgrade, 'Actual upgrade blocked: candidate version not admitted; use --prepare-upgrade for backup only')
    elif args.operation == 'rollback':
        ops.require(not args.container_id and args.archive and re.fullmatch(r'[0-9a-f]{64}', args.archive_sha256 or '')
                    and args.isolated_restore and ref(args.change_ref) and not any((args.candidate_image,
                    args.qualification_ref, args.prepare_upgrade, args.reset_volume, args.disposable_reset)),
                    'Rollback requires a pre-upgrade archive, checksum, change reference and isolated restore attestation')
    else:
        ops.require(args.operation == 'reset' and not args.native_db_config and install.full_id(args.container_id)
                    and args.disposable_reset and args.reset_volume and ref(args.change_ref)
                    and not any((args.archive, args.archive_sha256, args.isolated_restore, args.source_pg15_confirmed,
                                 args.candidate_image, args.qualification_ref, args.prepare_upgrade)),
                    'Reset requires exact Docker IDs, disposable volume and explicit disposable reset attestation')


def reset_scope(cfg, args):
    ops.require(cfg.get('environment', 'local') == 'local', 'Reset forbidden outside LOCAL')
    project = cfg['compose_project']
    ops.require(re.fullmatch(r'sixpay-keycloak-kci07-disposable-[a-z0-9][a-z0-9-]{0,28}', project),
                'Reset restricted to new explicitly disposable KCI07 projects; existing labs protected')
    ops.require(args.reset_volume == project + '-pgdata', 'Exact disposable PostgreSQL volume required')


def restore_path(cfg, args, directory):
    raw = Path(args.archive)
    ops.require(raw.is_absolute() and not raw.is_symlink() and raw.resolve().parent == directory,
                'Archive must be directly inside selected protected directory')
    path = raw.resolve(strict=True)
    data = recovery.check_manifest(path, cfg, args.archive_sha256, getattr(args, 'source_project', None))
    ops.require(data['phase'] == 'pre-upgrade', 'Rollback requires verified pre-upgrade archive')
    if cfg['environment'] != 'local':
        recovery.source_version(path, args.archive_sha256, args.source_pg15_confirmed, ops.postgres_major(cfg))
    return path


def checked_model(cfg, args, env, native):
    install.storage_guard(cfg, args, native, args.container_id)
    compose, model = life.prepare(cfg, env, native)
    ops.require(all(model['services']['keycloak']['environment'].get(k) is None for k in install.BOOTSTRAP),
                'Bootstrap-free dotenv required')
    install.readiness(cfg, compose, native)
    return compose, model


def prepare_upgrade(cfg, args, env, directory, native):
    compose, model = checked_model(cfg, args, env, native)
    # The existing backup path verifies the running container and its configuration.
    if cfg.get('environment', 'local') == 'local':
        ops.verify_docker(cfg)
    else:
        ops.verify_docker(cfg, args.container_id)
    ops.verify_http(cfg)
    # Neither pull nor start the candidate. A locally available approved current image
    # may be retrieved by the existing preparation helper if missing.
    backup_args = copy.copy(args)
    backup_args.backup_phase = 'pre-upgrade'
    recovery.backup(cfg, backup_args, compose, directory, native, model)
    print('PREPARED_UPGRADE: current runtime preserved; pre-upgrade local archive verified')
    print('NOT_RUN: candidate migration, offsite encryption, restore rehearsal, IAM continuity and production admission')
    return 0


def reset(cfg, args, env, directory):
    reset_scope(cfg, args)
    cid, pgid, volume = args.container_id, args.postgres_container_id, args.reset_volume
    # Require the operator to stop Keycloak with the existing lifecycle command first.
    # No active application writes are allowed during backup or deletion.
    ops.require(life.target(cfg, cid)[0] == 'exited', 'Stop disposable Keycloak first')
    compose, model = checked_model(cfg, args, env, None)
    install.match_runtime(cfg, cid, model, False)
    recovery.pg_version(cfg, compose)
    recovery.no_sessions(cfg, compose)
    ops.require(sys.stdin.isatty(), 'Interactive terminal required for disposable reset')
    phrase = 'DELETE ' + cfg['compose_project'] + ' ' + volume
    ops.require(input('Confirm irreversible deletion of disposable database only; type ' + phrase + ': ') == phrase,
                'Reset confirmation failed')
    # Preserve a verified archive outside Git before removing anything.
    path = install.backup(cfg, compose, directory, 'operational')
    ops.require(path.is_file() and path.with_suffix('.dump.json').is_file(), 'Verified reset backup missing')
    with path.with_suffix('.dump.json').open(encoding='utf-8') as stream:
        manifest = json.load(stream, object_pairs_hook=ops.unique_object)
    ops.require(manifest.get('project') == cfg['compose_project'] and manifest.get('phase') == 'operational'
                and manifest.get('archive_catalog') == 'verified' and manifest.get('size') == path.stat().st_size
                and manifest.get('sha256') == install.fingerprint(path), 'Reset backup integrity mismatch')
    recovery.no_sessions(cfg, compose)
    install.storage_guard(cfg, args, None, cid)
    ops.require(life.target(cfg, cid)[0] == 'exited', 'Keycloak state changed before reset')
    try:
        # Exact full IDs only; no force, compose down, prune or network deletion.
        life.run(cfg, 'reset', ['rm', cid], timeout=60)
        ops.require(not install.project_ids(cfg, 'keycloak'), 'Unexpected Keycloak container after removal')
        life.pg_guard(cfg, pgid)
        recovery.no_sessions(cfg, compose)
        life.run(cfg, 'reset', ['stop', '--time', '60', pgid], timeout=90)
        life.pg_guard(cfg, pgid, running=False)
        ops.require(ops.docker(cfg, 'inspect', '--format', '{{.State.Status}}', pgid) == 'exited',
                    'PostgreSQL not stopped')
        life.run(cfg, 'reset', ['rm', pgid], timeout=60)
        ops.require(not ops.docker(cfg, 'ps', '-a', '--no-trunc', '--filter', 'volume=' + volume, '--format', '{{.ID}}'),
                    'Database volume has another user')
        # Recheck exact volume attributes just before deletion; exclusive operator
        # window is mandatory. Docker refuses removal of volumes in use.
        info = ops.docker(cfg, 'volume', 'inspect', '--format', '{{json .Driver}}\n{{json .Options}}', volume).splitlines()
        ops.require(len(info) == 2 and json.loads(info[0]) == 'local' and not json.loads(info[1]),
                    'Volume configuration changed')
        life.run(cfg, 'reset', ['volume', 'rm', volume], timeout=60)
        volumes = ops.docker(cfg, 'volume', 'ls', '--format', '{{.Name}}').splitlines()
        ops.require(volume not in volumes, 'Disposable volume still present')
    except (Exception, KeyboardInterrupt):
        raise life.Uncertain('Reset attempted; inspect exact target and retained backup before any retry') from None
    print('RESET: disposable Keycloak and PostgreSQL containers/volume removed; networks and backups preserved')
    print('ARCHIVE: ' + path.name)
    print('NOT_RUN: rebuild and restore qualification; prepare a fresh database before install')
    return 0


def execute(cfg, args):
    validate_args(args)
    ops.require(cfg['environment'] == args.environment, 'Environment mismatch')
    life.guard(cfg)
    native = install.load_native(args.native_db_config) if args.native_db_config else None
    ops.require_native_strategy(cfg, native)
    if args.operation == 'upgrade':
        candidate(args.candidate_image, cfg)
    env = ops.external_file(args.env_file)
    directory = install.protected_dir(args.backup_dir)
    if args.operation == 'reset':
        reset_scope(cfg, args)
    elif args.operation == 'rollback':
        restore_path(cfg, args, directory)
    if args.dry_run:
        print('PLAN_ONLY: offline maintenance inputs validated; no Docker, SQL or file mutation')
        if args.operation == 'upgrade':
            print('Candidate version: ' + candidate(args.candidate_image, cfg))
            print('Actual upgrade blocked pending version-specific admission; preparation can create pre-upgrade backup')
        return 0
    ops.confirm_operation(cfg, args)
    if args.operation == 'upgrade':
        return prepare_upgrade(cfg, args, env, directory, native)
    if args.operation == 'reset':
        return reset(cfg, args, env, directory)
    # Reuse the isolated, transactional recovery operation. Never change an image
    # against migrated data or restore over the source project.
    restore_args = copy.copy(args)
    restore_args.operation = 'restore'
    restore_args.required_archive_phase = 'pre-upgrade'
    result = recovery.execute(cfg, restore_args)
    if result == 0:
        print('ROLLBACK_SQL: keep restored target offline pending reconciliation and functional recovery approval')
    return result
