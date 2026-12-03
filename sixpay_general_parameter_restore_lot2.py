#!/usr/bin/env python3
"""SIXPAY CONNECT Lot 2: generate a guarded local RESTORE patch.

No network calls, no git invocation, no commits and no gates.
Default is --dry-run. --apply writes only the listed files after all anchors pass.
Source baseline: 563b6a76719d37472041cabdceb624ebc5cb4f59.
"""
import argparse
import difflib
import sys
from pathlib import Path

BASE = Path('backend/administration/src/main/java/com/sixpay/administration')
API = BASE / 'api'
APP = BASE / 'application'
INF = BASE / 'infrastructure/persistence'
DOMAIN = BASE / 'domain/model'
TEST = Path('backend/administration/src/test/java/com/sixpay/administration')
FRONT = Path('frontend/src/app/features/administration')

changes = {}

def change(path, old, new):
    changes.setdefault(str(path), []).append((old, new))


def create(path, value):
    changes.setdefault(str(path), []).append((None, value))

# --- Contract: preserve registry approval and code-generation governance ---
contract = Path('documentation/contracts/internal/general-parameter-management-api-v1.yaml')
change(contract,
       'description: Internal ADMIN-only CRUD-without-delete and historical query of general_parameter.',
       'description: Internal ADMIN-only create, update, historical query and audited restore of general_parameter; deletion excluded.')
change(contract,
       'limitations: [NO_DELETE, NO_AUTO_ROLLBACK, APPEND_ONLY_HISTORY, NO_SECRETS]',
       'limitations: [NO_DELETE, APPEND_ONLY_HISTORY, NO_SECRETS, ADMIN_ONLY_RESTORE]')
change(contract,
       'schema: {type: string, enum: [CREATE, UPDATE]}',
       'schema: {type: string, enum: [CREATE, UPDATE, RESTORE]}')
change(contract,
       '  /internal/api/v1/administration/general-parameters/{typeCode}/history:\n',
       '''  /internal/api/v1/administration/general-parameters/{typeCode}/restore:
    parameters:
      - {name: typeCode, in: path, required: true, schema: {type: string, maxLength: 64}}
    post:
      operationId: restoreGeneralParameter
      description: >-
        ADMIN-only audited restore of the value and description from an existing
        history event. Requires optimistic expected current state; concurrent
        modifications are rejected. No history entry is deleted or overwritten.
      requestBody:
        required: true
        content:
          application/json:
            schema: {$ref: '#/components/schemas/Restore'}
      responses:
        '200': {description: Restored parameter, or unchanged current parameter when already equal}
        '400': {description: Invalid request or missing reason}
        '401': {description: Unauthenticated}
        '403': {description: Only ADMIN may restore}
        '404': {description: Parameter or matching historical entry not found}
        '409': {description: Current value or description differs from expected state}
      x-sixpay-error-codes:
        400: [GENERAL_PARAMETER_INVALID]
        404: [GENERAL_PARAMETER_NOT_FOUND, GENERAL_PARAMETER_HISTORY_NOT_FOUND]
        409: [GENERAL_PARAMETER_STALE]
  /internal/api/v1/administration/general-parameters/{typeCode}/history:
''')
change(contract,
       '    Update:\n      type: object\n',
       '''    Restore:
      type: object
      additionalProperties: false
      required: [targetHistoryId, expectedCurrentValue, reason]
      properties:
        targetHistoryId: {type: string, format: uuid}
        expectedCurrentValue: {type: string, minLength: 1, maxLength: 256}
        expectedCurrentDescription: {type: [string, 'null'], maxLength: 512}
        reason: {type: string, minLength: 1, maxLength: 1024}
    Update:
      type: object
''')
registry = Path('documentation/contracts/CONTRACT_REGISTRY.yaml')
change(registry,
       '        - "Append actor, reason and old/new data to historical records"',
       '        - "Append actor, reason and old/new data to historical records"\n        - "Restore a historical parameter value and description with ADMIN-only authorization, actor, reason and conflict protection"')
change(registry,
       '        - "No delete or automatic rollback in MVP"',
       '        - "No delete; RESTORE is append-only and never overwrites history"')

# --- Migration ---
create(Path('backend/administration/src/main/resources/db/migration/V802__general_parameter_restore.sql'), '''-- Lot 2: RESTORE is a new audited operation. Never edit the delivered V801 migration.
ALTER TABLE general_parameter_history
    DROP CONSTRAINT ck_general_parameter_history_operation;
ALTER TABLE general_parameter_history
    ADD CONSTRAINT ck_general_parameter_history_operation
        CHECK (operation IN ('CREATE', 'UPDATE', 'RESTORE'));

-- Exact source event. Nullable to preserve pre-existing CREATE / UPDATE entries.
ALTER TABLE general_parameter_history
    ADD COLUMN restored_from_history_id UUID NULL;
ALTER TABLE general_parameter_history
    ADD CONSTRAINT fk_general_parameter_history_restore_source
        FOREIGN KEY (restored_from_history_id) REFERENCES general_parameter_history(id)
        ON DELETE RESTRICT;
ALTER TABLE general_parameter_history
    ADD CONSTRAINT ck_general_parameter_history_restore_source
        CHECK ((operation = 'RESTORE' AND restored_from_history_id IS NOT NULL)
            OR (operation <> 'RESTORE' AND restored_from_history_id IS NULL));
''')

# --- Domain model ---
change(DOMAIN/'GeneralParameterChange.java',
       'String actor, String reason, Instant changedAt\n) { }',
       '''String actor, String reason, Instant changedAt,
        UUID restoredFromHistoryId
) {
    // Preserve source compatibility for existing CREATE/UPDATE call sites.
    public GeneralParameterChange(UUID id, String typeCode, String operation,
            String oldValue, String newValue, String oldDescription, String newDescription,
            String actor, String reason, Instant changedAt) {
        this(id, typeCode, operation, oldValue, newValue, oldDescription, newDescription,
                actor, reason, changedAt, null);
    }
}''')
change(INF/'GeneralParameterHistoryJpaEntity.java',
       '    @Column(name = "changed_at", nullable = false) private Instant changedAt;',
       '    @Column(name = "changed_at", nullable = false) private Instant changedAt;\n    @Column(name = "restored_from_history_id") private UUID restoredFromHistoryId;')
change(INF/'GeneralParameterHistoryJpaEntity.java',
       '        this.changedAt = change.changedAt();',
       '        this.changedAt = change.changedAt();\n        this.restoredFromHistoryId = change.restoredFromHistoryId();')
change(INF/'GeneralParameterHistoryJpaEntity.java',
       'oldDescription, newDescription, actor, reason, changedAt);',
       'oldDescription, newDescription, actor, reason, changedAt, restoredFromHistoryId);')

# --- Application / persistence ports ---
change(APP/'port/input/GeneralParameterManagementUseCase.java',
       '    GeneralParameter update(String code, String value, String description, String reason, String actor);',
       '''    GeneralParameter update(String code, String value, String description, String reason, String actor);
    GeneralParameter restore(String code, java.util.UUID targetHistoryId,
            String expectedCurrentValue, String expectedCurrentDescription,
            String reason, String actor);''')
change(APP/'port/output/GeneralParameterManagementPort.java',
       '    void appendHistory(GeneralParameterChange change);',
       '    void appendHistory(GeneralParameterChange change);\n    Optional<GeneralParameterChange> findHistory(java.util.UUID historyId);')
change(INF/'GeneralParameterManagementAdapter.java',
       '    @Override\n    public GeneralParameterPage<GeneralParameterChange> history(String code, int page, int size) {',
       '''    @Override
    public Optional<GeneralParameterChange> findHistory(java.util.UUID historyId) {
        return history.findById(historyId).map(GeneralParameterHistoryJpaEntity::toDomain);
    }

    @Override
    public GeneralParameterPage<GeneralParameterChange> history(String code, int page, int size) {''')

service = APP/'service/GeneralParameterManagementService.java'
change(service,
       '    @Override\n    public GeneralParameterPage<GeneralParameterChange> history(String code, int page, int size) {',
       '''    @Override
    @Transactional
    public GeneralParameter restore(String code, UUID targetHistoryId,
            String expectedCurrentValue, String expectedCurrentDescription,
            String reason, String actor) {
        String key = required(code, "typeCode", 64);
        if (targetHistoryId == null) {
            throw new IllegalArgumentException("targetHistoryId is required");
        }
        String normalizedExpected = required(expectedCurrentValue, "expectedCurrentValue", 256);
        String normalizedDescription = optional(expectedCurrentDescription, 512);
        String normalizedReason = required(reason, "reason", 1024);
        String normalizedActor = required(actor, "actor", 256);

        // Acquire the same row lock used by UPDATE. Read the source in this transaction.
        GeneralParameter current = port.findForUpdate(key)
                .orElseThrow(() -> new GeneralParameterMissingException(key));
        GeneralParameterChange source = port.findHistory(targetHistoryId)
                .filter(change -> key.equals(change.typeCode()))
                .orElseThrow(() -> new GeneralParameterHistoryMissingException(targetHistoryId));
        if (!current.valeurCode().equals(normalizedExpected)
                || !Objects.equals(current.description(), normalizedDescription)) {
            throw new GeneralParameterStaleException(key);
        }
        GeneralParameter target = new GeneralParameter(key, source.newValue(), source.newDescription());
        if (current.equals(target)) {
            return current;
        }
        port.replace(target);
        port.appendHistory(new GeneralParameterChange(UUID.randomUUID(), key, "RESTORE",
                current.valeurCode(), target.valeurCode(), current.description(), target.description(),
                normalizedActor, normalizedReason, clock.now(), targetHistoryId));
        return target;
    }

    @Override
    public GeneralParameterPage<GeneralParameterChange> history(String code, int page, int size) {''')
change(service,
       '!normalizedOperation.equals("CREATE") && !normalizedOperation.equals("UPDATE")',
       '!normalizedOperation.equals("CREATE") && !normalizedOperation.equals("UPDATE") && !normalizedOperation.equals("RESTORE")')
change(service,
       '"operation must be CREATE or UPDATE"',
       '"operation must be CREATE, UPDATE or RESTORE"')
change(service,
       '    public static final class GeneralParameterMissingException extends RuntimeException {',
       '''    public static final class GeneralParameterHistoryMissingException extends RuntimeException {
        public GeneralParameterHistoryMissingException(UUID id) {
            super("General parameter historical entry not found: " + id);
        }
    }

    public static final class GeneralParameterStaleException extends RuntimeException {
        public GeneralParameterStaleException(String key) {
            super("General parameter has changed since it was loaded: " + key);
        }
    }

    public static final class GeneralParameterMissingException extends RuntimeException {''')

# --- HTTP layer ---
create(API/'dto/GeneralParameterRestoreRequest.java', '''package com.sixpay.administration.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record GeneralParameterRestoreRequest(
        @NotNull UUID targetHistoryId,
        @NotBlank @Size(max = 256) String expectedCurrentValue,
        @Size(max = 512) String expectedCurrentDescription,
        @NotBlank @Size(max = 1024) String reason
) { }
''')
change(API/'GeneralParameterManagementController.java',
       'import com.sixpay.administration.api.dto.GeneralParameterUpdateRequest;',
       'import com.sixpay.administration.api.dto.GeneralParameterUpdateRequest;\nimport com.sixpay.administration.api.dto.GeneralParameterRestoreRequest;')
change(API/'GeneralParameterManagementController.java',
       '    @GetMapping("/{typeCode:.+}/history")',
       '''    @PostMapping("/{typeCode:.+}/restore")
    public GeneralParameter restore(@PathVariable String typeCode,
                                    @Valid @RequestBody GeneralParameterRestoreRequest request) {
        return useCase.restore(typeCode, request.targetHistoryId(), request.expectedCurrentValue(),
                request.expectedCurrentDescription(), request.reason(), actor());
    }

    @GetMapping("/{typeCode:.+}/history")''')
change(API/'GeneralParameterApiExceptionHandler.java',
       'import com.sixpay.administration.application.service.GeneralParameterManagementService.GeneralParameterMissingException;',
       '''import com.sixpay.administration.application.service.GeneralParameterManagementService.GeneralParameterMissingException;
import com.sixpay.administration.application.service.GeneralParameterManagementService.GeneralParameterHistoryMissingException;
import com.sixpay.administration.application.service.GeneralParameterManagementService.GeneralParameterStaleException;''')
change(API/'GeneralParameterApiExceptionHandler.java',
       '    @ExceptionHandler({GeneralParameterConflictException.class, DataIntegrityViolationException.class})',
       '''    @ExceptionHandler(GeneralParameterHistoryMissingException.class)
    ProblemDetail historyMissing(GeneralParameterHistoryMissingException ex) {
        return detail(HttpStatus.NOT_FOUND, "GENERAL_PARAMETER_HISTORY_NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(GeneralParameterStaleException.class)
    ProblemDetail stale(GeneralParameterStaleException ex) {
        return detail(HttpStatus.CONFLICT, "GENERAL_PARAMETER_STALE", ex.getMessage());
    }

    @ExceptionHandler({GeneralParameterConflictException.class, DataIntegrityViolationException.class})''')

# --- Frontend ---
change(FRONT/'models/general-parameters.ts',
       "readonly operation: 'CREATE' | 'UPDATE';",
       "readonly operation: 'CREATE' | 'UPDATE' | 'RESTORE';")
change(FRONT/'models/general-parameters.ts',
       '  readonly changedAt: string;\n}',
       '  readonly changedAt: string;\n  readonly restoredFromHistoryId: string | null;\n}')
change(FRONT/'models/general-parameters.ts',
       'export interface GeneralParameterUpdate {',
       '''export interface GeneralParameterRestore {
  readonly targetHistoryId: string;
  readonly expectedCurrentValue: string;
  readonly expectedCurrentDescription: string | null;
  readonly reason: string;
}

export interface GeneralParameterUpdate {''')
change(FRONT/'api/general-parameters-api.client.ts',
       '  GeneralParameterUpdate,',
       '  GeneralParameterUpdate,\n  GeneralParameterRestore,')
change(FRONT/'api/general-parameters-api.client.ts',
       '  history(\n',
       '''  get(code: string): Observable<GeneralParameter> {
    return this.http.get<GeneralParameter>(`${API}/${encodeURIComponent(code)}`);
  }

  restore(code: string, body: GeneralParameterRestore): Observable<GeneralParameter> {
    return this.http.post<GeneralParameter>(`${API}/${encodeURIComponent(code)}/restore`, body);
  }

  history(
''')
comp = FRONT/'components/general-parameters-page.component.ts'
change(comp,
       '                  <option value="UPDATE">Modification</option>',
       '                  <option value="UPDATE">Modification</option>\n                  <option value="RESTORE">Restauration</option>')
change(comp,
       '                  <th>Motif</th>\n',
       '                  <th>Motif</th>\n                  <th>Actions</th>\n')
change(comp,
       '                    <td>{{ entry.reason }}</td>\n',
       '''                    <td>{{ entry.reason }}</td>
                    <td>
                      <button type="button" (click)="prepareRestore(entry)" [disabled]="restoring()">
                        Restaurer cet état
                      </button>
                    </td>
''')
change(comp,
       '<td colspan="7">Aucun historique enregistré.</td>',
       '<td colspan="8">Aucun historique enregistré.</td>')
change(comp,
       '      }\n    </section>\n  `,',
       '''      }
      @if (restoreTarget(); as target) {
        <section class="editor" aria-label="Confirmation de restauration">
          <h2>Confirmer la restauration de {{ target.typeCode }}</h2>
          @if (restoreCurrent(); as current) {
            <p>Valeur actuelle : {{ current.valeurCode }} ({{ current.description ?? '—' }})</p>
            <p>Valeur visée : {{ target.newValue }} ({{ target.newDescription ?? '—' }})</p>
            <label>Motif de restauration
              <textarea name="restore-reason" [(ngModel)]="restoreReason" maxlength="1024" required></textarea>
            </label>
            <button type="button" (click)="confirmRestore()"
              [disabled]="restoring() || !restoreReason.trim()">
              {{ restoring() ? 'Restauration…' : 'Confirmer la restauration' }}
            </button>
          } @else {
            <p>Chargement de l'état courant…</p>
          }
          <button type="button" (click)="cancelRestore()" [disabled]="restoring()">Annuler</button>
        </section>
      }
    </section>
  `,''')
change(comp,
       '  protected readonly saving = signal(false);',
       '''  protected readonly saving = signal(false);
  protected readonly restoring = signal(false);
  protected readonly restoreTarget = signal<GeneralParameterChange | null>(null);
  protected readonly restoreCurrent = signal<GeneralParameter | null>(null);
  protected restoreReason = '';''')
change(comp,
       '  protected viewHistory(code: string | null, page = 0): void {',
       '''  protected prepareRestore(entry: GeneralParameterChange): void {
    this.error.set(null);
    this.success.set(null);
    this.restoreCurrent.set(null);
    this.restoreTarget.set(entry);
    this.restoreReason = '';
    this.api.get(entry.typeCode).subscribe({
      next: (current) => {
        if (this.restoreTarget()?.id === entry.id) this.restoreCurrent.set(current);
      },
      error: (response: HttpErrorResponse) => {
        this.cancelRestore();
        this.error.set(`Impossible de charger l'état courant (${response.status}).`);
      },
    });
  }

  protected cancelRestore(): void {
    this.restoreTarget.set(null);
    this.restoreCurrent.set(null);
    this.restoreReason = '';
  }

  protected confirmRestore(): void {
    const target = this.restoreTarget();
    const current = this.restoreCurrent();
    const reason = this.restoreReason.trim();
    if (!target || !current || !reason || this.restoring()) return;
    this.restoring.set(true);
    this.error.set(null);
    this.api.restore(target.typeCode, {
      targetHistoryId: target.id,
      expectedCurrentValue: current.valeurCode,
      expectedCurrentDescription: current.description,
      reason,
    }).subscribe({
      next: () => {
        this.restoring.set(false);
        this.cancelRestore();
        this.success.set('Paramètre restauré.');
        this.load(this.parameters()?.number ?? 0);
        if (this.history() !== null) this.viewHistory(this.historyCode());
      },
      error: (response: HttpErrorResponse) => {
        this.restoring.set(false);
        this.error.set(response.status === 409
          ? 'Le paramètre a été modifié depuis la consultation. Rechargez les données avant une nouvelle tentative.'
          : `Restauration impossible (${response.status}).`);
        if (response.status === 409) this.cancelRestore();
      },
    });
  }

  protected viewHistory(code: string | null, page = 0): void {''')

# --- Tests: extend existing targeted service test / security annotation test ---
change(TEST/'application/service/GeneralParameterManagementServiceTest.java',
       '    @Test\n    void invalidInputIsRejectedBeforePersistence() {',
       '''    @Test
    void restoreCopiesHistoricalStateAndAppendsLinkedAudit() {
        var current = new GeneralParameter("TEST_KEY", "30", "Now");
        var sourceId = java.util.UUID.randomUUID();
        var source = new GeneralParameterChange(sourceId, "TEST_KEY", "UPDATE", "10", "15",
                "Old", "Then", "admin", "Past", Instant.parse("2026-11-18T12:00:00Z"));
        when(port.findForUpdate("TEST_KEY")).thenReturn(Optional.of(current));
        when(port.findHistory(sourceId)).thenReturn(Optional.of(source));
        GeneralParameter restored = service.restore("TEST_KEY", sourceId, "30", "Now", "Reason", "admin");
        assertEquals("15", restored.valeurCode());
        assertEquals("Then", restored.description());
        verify(port).replace(restored);
        ArgumentCaptor<GeneralParameterChange> change = ArgumentCaptor.forClass(GeneralParameterChange.class);
        verify(port).appendHistory(change.capture());
        assertEquals("RESTORE", change.getValue().operation());
        assertEquals(sourceId, change.getValue().restoredFromHistoryId());
        assertEquals("30", change.getValue().oldValue());
    }

    @Test
    void restoreRejectsStaleCurrentState() {
        var sourceId = java.util.UUID.randomUUID();
        when(port.findForUpdate("TEST_KEY")).thenReturn(Optional.of(new GeneralParameter("TEST_KEY", "40", null)));
        when(port.findHistory(sourceId)).thenReturn(Optional.of(new GeneralParameterChange(
                sourceId, "TEST_KEY", "CREATE", null, "10", null, null, "admin", "Created", Instant.EPOCH)));
        assertThrows(GeneralParameterManagementService.GeneralParameterStaleException.class,
                () -> service.restore("TEST_KEY", sourceId, "30", null, "Reason", "admin"));
        verify(port, never()).replace(any());
        verify(port, never()).appendHistory(any());
    }

    @Test
    void restoreRejectsHistoryFromAnotherParameter() {
        var sourceId = java.util.UUID.randomUUID();
        when(port.findForUpdate("TEST_KEY")).thenReturn(Optional.of(new GeneralParameter("TEST_KEY", "30", null)));
        when(port.findHistory(sourceId)).thenReturn(Optional.of(new GeneralParameterChange(
                sourceId, "OTHER_KEY", "CREATE", null, "10", null, null, "admin", "Created", Instant.EPOCH)));
        assertThrows(GeneralParameterManagementService.GeneralParameterHistoryMissingException.class,
                () -> service.restore("TEST_KEY", sourceId, "30", null, "Reason", "admin"));
        verify(port, never()).replace(any());
    }

    @Test
    void restoreNoopDoesNotAppendHistory() {
        var sourceId = java.util.UUID.randomUUID();
        when(port.findForUpdate("TEST_KEY")).thenReturn(Optional.of(new GeneralParameter("TEST_KEY", "10", null)));
        when(port.findHistory(sourceId)).thenReturn(Optional.of(new GeneralParameterChange(
                sourceId, "TEST_KEY", "CREATE", null, "10", null, null, "admin", "Created", Instant.EPOCH)));
        service.restore("TEST_KEY", sourceId, "10", null, "Reason", "admin");
        verify(port, never()).replace(any());
        verify(port, never()).appendHistory(any());
    }

    @Test
    void invalidInputIsRejectedBeforePersistence() {''')

change(Path('backend/administration/README.md'),
       'GET  /internal/api/v1/administration/general-parameters/{typeCode}/history',
       'GET  /internal/api/v1/administration/general-parameters/{typeCode}/history\nPOST /internal/api/v1/administration/general-parameters/{typeCode}/restore')
change(Path('backend/administration/README.md'),
       'Administration only (ADMIN); no delete or automatic rollback. Values are read through the existing',
       'Administration only (ADMIN); no delete. RESTORE creates a new audited history event (not a rewrite). Values are read through the existing')
change(Path('backend/administration/README.md'),
       'V801__general_parameter_history.sql  # additive, pending schema approval',
       'V801__general_parameter_history.sql  # delivered migration: immutable\nV802__general_parameter_restore.sql  # additive RESTORE operation and source-reference')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo', type=Path, default=Path('.'), help='Root of local SIXPAY clone')
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--dry-run', action='store_true', help='Print unified diff; default, no writes')
    mode.add_argument('--apply', action='store_true', help='Write local files after all anchors verified')
    args = parser.parse_args()
    root = args.repo.resolve()
    planned = []
    failures = []
    for name, edits in changes.items():
        file = root / name
        if any(a is None for a, _ in edits):
            if file.exists():
                failures.append(f'EXISTS: {name} (new file expected)')
                continue
            assert len(edits) == 1
            planned.append((name, '', edits[0][1], None))
            continue
        if not file.is_file():
            failures.append(f'MISSING: {name}')
            continue
        raw = file.read_bytes()
        try:
            original = raw.decode('utf-8')
        except UnicodeDecodeError:
            failures.append(f'NOT UTF-8: {name}')
            continue
        crlf = b'\r\n' in raw
        working = original.replace('\r\n', '\n')
        before = working
        for old, new in edits:
            count = working.count(old)
            if count != 1:
                failures.append(f'ANCHOR ({count} matches): {name}: {old[:85]!r}')
                break
            working = working.replace(old, new, 1)
        else:
            if working == before:
                failures.append(f'UNCHANGED: {name}')
                continue
            planned.append((name, before, working, crlf))
    if failures:
        print('PATCH BLOCKED: no files written. The local source differs from expected anchors:', file=sys.stderr)
        for failure in failures:
            print(' - '+failure, file=sys.stderr)
        return 2
    print(f'Mode: {"APPLY" if args.apply else "DRY-RUN"} | repository: {root} | files: {len(planned)}')
    for name, before, after, _ in planned:
        print(f'\n### {name}')
        if not args.apply:
            diff = difflib.unified_diff(before.splitlines(keepends=True), after.splitlines(keepends=True),
                                        fromfile=f'a/{name}', tofile=f'b/{name}')
            sys.stdout.writelines(diff)
    if args.apply:
        for name, before, after, crlf in planned:
            dest = root / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            content = after.replace('\n', '\r\n') if crlf else after
            dest.write_bytes(content.encode('utf-8'))
            print(f'WROTE {name}')
        print('Local patch applied. No git commands, gates, commits, pushes or PRs were executed.')
    else:
        print('\nDRY-RUN only: no files written. Use --apply when ready.')
    return 0


if __name__ == '__main__':
    sys.exit(run())
