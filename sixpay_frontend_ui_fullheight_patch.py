#!/usr/bin/env python3
"""SIXPAY frontend visual harmonization and full-height shell patch.

No Git commands, remote operations, dependencies or tests run by this script.
Usage (repository root):
 py sixpay_frontend_ui_fullheight_patch.py --repo . --dry-run
 py sixpay_frontend_ui_fullheight_patch.py --repo . --apply
"""
from __future__ import annotations
import argparse
import difflib
from pathlib import Path
import sys

COMPONENT = 'frontend/src/app/features/administration/components/general-parameters-page.component.ts'
SHELL = 'frontend/src/app/layout/shell/shell.component.scss'

TEMPLATE = r'''  template: `
    <section class="sp-general-parameters sp-page">
      <a class="back-link" routerLink="/administration">← Retour à l'administration</a>
      <sp-toolbar
        title="Paramètres généraux"
        description="Gestion des valeurs courantes et consultation de l'historique — accès administrateur."
      />

      @if (error()) {
        <p role="alert" class="sp-message sp-message--error">{{ error() }}</p>
      }
      @if (success()) {
        <p role="status" class="sp-message sp-message--success">{{ success() }}</p>
      }

      <sp-card title="Recherche des paramètres">
        <div class="sp-filters">
          <mat-form-field appearance="outline">
            <mat-label>Code ou description</mat-label>
            <input matInput [(ngModel)]="filter" name="filter" (keyup.enter)="load(0)" />
          </mat-form-field>
          <div class="sp-actions">
            <sp-button type="button" icon="search" (buttonClick)="load(0)">Rechercher</sp-button>
            <sp-button type="button" variant="secondary" icon="add" (buttonClick)="startCreate()">
              Ajouter un paramètre
            </sp-button>
            <sp-button type="button" variant="secondary" icon="history" (buttonClick)="viewHistory(null)">
              Historique global
            </sp-button>
          </div>
        </div>
      </sp-card>

      <sp-card title="Paramètres enregistrés">
        @if (loading()) {
          <p>Chargement des paramètres…</p>
        }
        @if (parameters(); as results) {
          <div class="sp-table-scroll">
            <table class="sp-table">
              <thead>
                <tr><th>Code</th><th>Valeur</th><th>Description</th><th>Actions</th></tr>
              </thead>
              <tbody>
                @for (parameter of results.content; track parameter.typeCode) {
                  <tr>
                    <td><strong>{{ parameter.typeCode }}</strong></td>
                    <td>{{ parameter.valeurCode }}</td>
                    <td>{{ parameter.description || '—' }}</td>
                    <td>
                      <div class="sp-row-actions">
                        <sp-button type="button" variant="secondary" (buttonClick)="startEdit(parameter)">Modifier</sp-button>
                        <sp-button type="button" variant="secondary" (buttonClick)="viewHistory(parameter.typeCode)">Historique</sp-button>
                      </div>
                    </td>
                  </tr>
                } @empty {
                  <tr><td colspan="4">Aucun paramètre trouvé.</td></tr>
                }
              </tbody>
            </table>
          </div>
          <div class="sp-pagination">
            <span>Page {{ results.number + 1 }} / {{ results.totalPages || 1 }} — {{ results.totalElements }} élément(s)</span>
            <div class="sp-actions">
              <sp-button type="button" variant="secondary" icon="chevron_left" (buttonClick)="load(results.number - 1)" [disabled]="results.number === 0">Précédent</sp-button>
              <sp-button type="button" variant="secondary" icon="chevron_right" (buttonClick)="load(results.number + 1)" [disabled]="results.number + 1 >= results.totalPages">Suivant</sp-button>
            </div>
          </div>
        }
      </sp-card>

      @if (editorMode() !== null) {
        <sp-card [title]="editorMode() === 'create' ? 'Ajouter un paramètre' : 'Modifier un paramètre'">
          <form (ngSubmit)="save()" class="sp-editor">
            <mat-form-field appearance="outline">
              <mat-label>Code</mat-label>
              <input matInput [(ngModel)]="draftCode" name="code" maxlength="64" required
                [readonly]="editorMode() === 'edit'" pattern="[A-Za-z0-9_.-]+" />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Valeur</mat-label>
              <input matInput [(ngModel)]="draftValue" name="value" maxlength="256" required />
            </mat-form-field>
            <mat-form-field appearance="outline" class="sp-full-row">
              <mat-label>Description</mat-label>
              <textarea matInput [(ngModel)]="draftDescription" name="description" maxlength="512" rows="2"></textarea>
            </mat-form-field>
            <mat-form-field appearance="outline" class="sp-full-row">
              <mat-label>Motif de la modification</mat-label>
              <textarea matInput [(ngModel)]="draftReason" name="reason" maxlength="1024" rows="2" required></textarea>
            </mat-form-field>
            <div class="sp-actions sp-full-row">
              <sp-button type="submit" icon="save" [disabled]="saving() || !draftCode.trim() || !draftValue.trim() || !draftReason.trim()">
                {{ saving() ? 'Enregistrement…' : 'Enregistrer' }}
              </sp-button>
              <sp-button type="button" variant="secondary" (buttonClick)="editorMode.set(null)" [disabled]="saving()">Annuler</sp-button>
            </div>
          </form>
        </sp-card>
      }

      @if (history(); as changes) {
        <sp-card [title]="historyCode() === null ? 'Historique global' : 'Historique — ' + historyCode()">
          @if (historyCode() === null) {
            <div class="sp-history-filters">
              <mat-form-field appearance="outline"><mat-label>Code</mat-label><input matInput [(ngModel)]="historyFilterCode" name="history-code" /></mat-form-field>
              <mat-form-field appearance="outline"><mat-label>Auteur</mat-label><input matInput [(ngModel)]="historyFilterActor" name="history-actor" /></mat-form-field>
              <mat-form-field appearance="outline">
                <mat-label>Opération</mat-label>
                <mat-select [(ngModel)]="historyFilterOperation" name="history-operation">
                  <mat-option value="">Toutes</mat-option>
                  <mat-option value="CREATE">Création</mat-option>
                  <mat-option value="UPDATE">Modification</mat-option>
                  <mat-option value="RESTORE">Restauration</mat-option>
                </mat-select>
              </mat-form-field>
              <mat-form-field appearance="outline"><mat-label>Du</mat-label><input matInput type="datetime-local" [(ngModel)]="historyFilterFrom" name="history-from" /></mat-form-field>
              <mat-form-field appearance="outline"><mat-label>Au</mat-label><input matInput type="datetime-local" [(ngModel)]="historyFilterTo" name="history-to" /></mat-form-field>
              <div class="sp-actions">
                <sp-button type="button" icon="filter_alt" (buttonClick)="viewHistory(null)">Filtrer</sp-button>
              </div>
            </div>
          }
          <div class="sp-actions sp-history-heading-actions">
            <sp-button type="button" variant="secondary" icon="close" (buttonClick)="history.set(null)">Fermer</sp-button>
          </div>
          <div class="sp-table-scroll">
            <table class="sp-table">
              <thead><tr><th>Date UTC</th><th>Code</th><th>Opération</th><th>Ancienne valeur</th><th>Nouvelle valeur</th><th>Auteur</th><th>Motif</th><th>Actions</th></tr></thead>
              <tbody>
                @for (entry of changes.content; track entry.id) {
                  <tr>
                    <td>{{ entry.changedAt | date: 'yyyy-MM-dd HH:mm:ss' : 'UTC' }}</td>
                    <td>{{ entry.typeCode }}</td>
                    <td>{{ entry.operation }}</td>
                    <td>{{ entry.oldValue ?? '—' }}</td>
                    <td>{{ entry.newValue }}</td>
                    <td>{{ entry.actor }}</td>
                    <td>{{ entry.reason }}</td>
                    <td>
                      <sp-button type="button" variant="secondary" icon="restore" [disabled]="restoring()" (buttonClick)="prepareRestore(entry)">Restaurer cet état</sp-button>
                    </td>
                  </tr>
                } @empty {
                  <tr><td colspan="8">Aucun historique enregistré.</td></tr>
                }
              </tbody>
            </table>
          </div>
          <div class="sp-pagination">
            <span>Page {{ changes.number + 1 }} / {{ changes.totalPages || 1 }}</span>
            <div class="sp-actions">
              <sp-button type="button" variant="secondary" icon="chevron_left" (buttonClick)="viewHistory(historyCode(), changes.number - 1)" [disabled]="changes.number === 0">Précédent</sp-button>
              <sp-button type="button" variant="secondary" icon="chevron_right" (buttonClick)="viewHistory(historyCode(), changes.number + 1)" [disabled]="changes.number + 1 >= changes.totalPages">Suivant</sp-button>
            </div>
          </div>
        </sp-card>
      }

      @if (restoreTarget(); as target) {
        <sp-card [title]="'Confirmer la restauration de ' + target.typeCode">
          @if (restoreCurrent(); as current) {
            <div class="sp-restore-summary">
              <p><strong>Valeur actuelle :</strong> {{ current.valeurCode }} ({{ current.description ?? '—' }})</p>
              <p><strong>Valeur visée :</strong> {{ target.newValue }} ({{ target.newDescription ?? '—' }})</p>
            </div>
            <mat-form-field appearance="outline" class="sp-restore-reason">
              <mat-label>Motif de restauration</mat-label>
              <textarea matInput name="restore-reason" [(ngModel)]="restoreReason" maxlength="1024" rows="2" required></textarea>
            </mat-form-field>
            <div class="sp-actions">
              <sp-button type="button" icon="restore" (buttonClick)="confirmRestore()" [disabled]="restoring() || !restoreReason.trim()">
                {{ restoring() ? 'Restauration…' : 'Confirmer la restauration' }}
              </sp-button>
              <sp-button type="button" variant="secondary" (buttonClick)="cancelRestore()" [disabled]="restoring()">Annuler</sp-button>
            </div>
          } @else {
            <p>Chargement de l'état courant…</p>
            <sp-button type="button" variant="secondary" (buttonClick)="cancelRestore()">Annuler</sp-button>
          }
        </sp-card>
      }
    </section>
  `,
  styles: `
    :host { display: block; }
    .sp-general-parameters { display: grid; gap: var(--sp-space-4); min-width: 0; }
    .back-link { justify-self: start; }
    .sp-filters { display: grid; grid-template-columns: minmax(16rem, 1fr) auto; gap: var(--sp-space-3); align-items: start; }
    .sp-actions, .sp-row-actions { display: flex; flex-wrap: wrap; align-items: center; gap: var(--sp-space-2); }
    .sp-filters .sp-actions { padding-top: .4rem; }
    .sp-editor { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--sp-space-3); }
    .sp-full-row { grid-column: 1 / -1; }
    .sp-history-filters { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--sp-space-3); align-items: start; }
    .sp-history-heading-actions { justify-content: flex-end; margin-bottom: var(--sp-space-3); }
    .sp-table-scroll { overflow-x: auto; max-width: 100%; }
    .sp-table { width: 100%; border-collapse: collapse; }
    .sp-table th, .sp-table td { text-align: left; padding: var(--sp-space-2); border-bottom: 1px solid var(--mat-sys-outline-variant); vertical-align: middle; }
    .sp-table th { white-space: nowrap; }
    .sp-table td:last-child { min-width: 11rem; }
    .sp-pagination { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: var(--sp-space-3); margin-top: var(--sp-space-3); }
    .sp-message { padding: var(--sp-space-3); border-radius: var(--sp-radius-md); }
    .sp-message--error { color: var(--sp-color-error-text); background: var(--sp-color-error-container); }
    .sp-message--success { color: var(--sp-color-text); background: var(--sp-color-primary-container); }
    .sp-restore-summary { margin-bottom: var(--sp-space-3); }
    .sp-restore-reason { width: 100%; }
    @media (max-width: 1000px) { .sp-filters, .sp-history-filters { grid-template-columns: repeat(2, minmax(0, 1fr)); } .sp-filters .sp-actions { grid-column: 1 / -1; } }
    @media (max-width: 650px) { .sp-filters, .sp-history-filters, .sp-editor { grid-template-columns: 1fr; } .sp-full-row { grid-column: auto; } }
  `,
'''

def replace_once(src: str, old: str, new: str, label: str) -> str:
    count = src.count(old)
    if count != 1:
        raise RuntimeError(f'{label}: expected one matching anchor, found {count}. The local version may differ from reference SHA.')
    return src.replace(old, new, 1)

def update_component(src: str) -> str:
    expected = "  selector: 'sp-general-parameters-page',\n  imports: [CommonModule, FormsModule, RouterLink],\n"
    imports = "  selector: 'sp-general-parameters-page',\n  imports: [CommonModule, FormsModule, RouterLink, MatFormFieldModule, MatInputModule, MatSelectModule, SpButtonComponent, SpCardComponent, SpToolbarComponent],\n"
    src = replace_once(src, expected, imports, 'component imports')
    old = "import { RouterLink } from '@angular/router';\n"
    new = """import { RouterLink } from '@angular/router';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { SpButtonComponent } from '../../../shared/components/button/sp-button.component';
import { SpCardComponent } from '../../../shared/components/card/sp-card.component';
import { SpToolbarComponent } from '../../../shared/components/toolbar/sp-toolbar.component';
"""
    src = replace_once(src, old, new, 'angular imports')
    start = src.index('  template: `')
    end = src.index('\n})\nexport class GeneralParametersPageComponent', start)
    block = src[start:end]
    if 'prepareRestore(entry)' not in block or 'historyFilterOperation' not in block:
        raise RuntimeError('Expected RESTORE and history controls missing; patch is not compatible')
    return src[:start] + TEMPLATE.rstrip('\n') + src[end:]

def update_shell(src: str) -> str:
    src = replace_once(src, '  min-height: 100dvh;\n  grid-template-rows: auto auto 1fr auto;',
                       '  height: 100dvh;\n  min-height: 100dvh;\n  overflow: hidden;\n  grid-template-rows: auto auto minmax(0, 1fr) auto;', 'shell height')
    src = replace_once(src, '.sp-shell__container {\n  min-height: 0;', '.sp-shell__container {\n  height: 100%;\n  min-height: 0;', 'sidenav container')
    src = replace_once(src, 'mat-sidenav-content {\n  background: transparent;', 'mat-sidenav-content {\n  height: 100%;\n  overflow: auto;\n  background: transparent;', 'scroll area')
    return src

def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo', type=Path, default=Path('.'))
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument('--dry-run', action='store_true')
    group.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    root = args.repo.resolve()
    if not (root / 'AGENTS.md').is_file():
        parser.error('--repo must point to the SIXPAY CONNECT repository root (AGENTS.md not found)')
    changes = []
    try:
        for name, transform in [(COMPONENT, update_component), (SHELL, update_shell)]:
            path = root / name
            raw = path.read_bytes()
            text = raw.decode('utf-8-sig').replace('\r\n', '\n')
            next_text = transform(text)
            eol = '\r\n' if b'\r\n' in raw else '\n'
            encoded = next_text.replace('\n', eol).encode('utf-8')
            if raw.startswith(b'\xef\xbb\xbf'):
                encoded = b'\xef\xbb\xbf' + encoded
            changes.append((name, path, text, next_text, raw, encoded))
    except (FileNotFoundError, UnicodeError, RuntimeError, ValueError) as exc:
        print('PATCH ABORTED:', exc, file=sys.stderr)
        return 2
    for name, path, before, after, oldbytes, newbytes in changes:
        print(('CHANGE ' if oldbytes != newbytes else 'UNCHANGED ') + name)
        if args.dry_run:
            print(''.join(difflib.unified_diff(before.splitlines(keepends=True), after.splitlines(keepends=True), fromfile='a/'+name,tofile='b/'+name)), end='')
    if args.apply:
        for name, path, before, after, oldbytes, newbytes in changes:
            if oldbytes != newbytes:
                path.write_bytes(newbytes)
                print('APPLIED '+name)
    print('No Git commands or validation gates were run.')
    return 0

if __name__ == '__main__':
    raise SystemExit(main())
