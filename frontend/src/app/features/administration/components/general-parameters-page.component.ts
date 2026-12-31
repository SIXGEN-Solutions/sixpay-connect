import { CommonModule } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { SpButtonComponent } from '../../../shared/components/button/sp-button.component';
import { SpCardComponent } from '../../../shared/components/card/sp-card.component';
import { SpToolbarComponent } from '../../../shared/components/toolbar/sp-toolbar.component';
import { HttpErrorResponse } from '@angular/common/http';
import { GeneralParametersApiClient } from '../api/general-parameters-api.client';
import {
  GeneralParameter,
  GeneralParameterChange,
  GeneralParameterPage,
} from '../models/general-parameters';

@Component({
  selector: 'sp-general-parameters-page',
  imports: [
    CommonModule,
    FormsModule,
    RouterLink,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    SpButtonComponent,
    SpCardComponent,
    SpToolbarComponent,
  ],
  template: `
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
            <sp-button
              type="button"
              variant="secondary"
              icon="history"
              (buttonClick)="viewHistory(null)"
            >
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
                <tr>
                  <th>Code</th>
                  <th>Valeur</th>
                  <th>Description</th>
                  <th>Actions</th>
                </tr>
              </thead>
              <tbody>
                @for (parameter of results.content; track parameter.typeCode) {
                  <tr>
                    <td>
                      <strong>{{ parameter.typeCode }}</strong>
                    </td>
                    <td>{{ parameter.valeurCode }}</td>
                    <td>{{ parameter.description || '—' }}</td>
                    <td>
                      <div class="sp-row-actions">
                        <sp-button
                          type="button"
                          variant="secondary"
                          (buttonClick)="startEdit(parameter)"
                          >Modifier</sp-button
                        >
                        <sp-button
                          type="button"
                          variant="secondary"
                          (buttonClick)="viewHistory(parameter.typeCode)"
                          >Historique</sp-button
                        >
                      </div>
                    </td>
                  </tr>
                } @empty {
                  <tr>
                    <td colspan="4">Aucun paramètre trouvé.</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          <div class="sp-pagination">
            <span
              >Page {{ results.number + 1 }} / {{ results.totalPages || 1 }} —
              {{ results.totalElements }} élément(s)</span
            >
            <div class="sp-actions">
              <sp-button
                type="button"
                variant="secondary"
                icon="chevron_left"
                (buttonClick)="load(results.number - 1)"
                [disabled]="results.number === 0"
                >Précédent</sp-button
              >
              <sp-button
                type="button"
                variant="secondary"
                icon="chevron_right"
                (buttonClick)="load(results.number + 1)"
                [disabled]="results.number + 1 >= results.totalPages"
                >Suivant</sp-button
              >
            </div>
          </div>
        }
      </sp-card>

      @if (editorMode() !== null) {
        <sp-card
          [title]="editorMode() === 'create' ? 'Ajouter un paramètre' : 'Modifier un paramètre'"
        >
          <form (ngSubmit)="save()" class="sp-editor">
            <mat-form-field appearance="outline">
              <mat-label>Code</mat-label>
              <input
                matInput
                [(ngModel)]="draftCode"
                name="code"
                maxlength="64"
                required
                [readonly]="editorMode() === 'edit'"
                pattern="[A-Za-z0-9_.-]+"
              />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Valeur</mat-label>
              <input matInput [(ngModel)]="draftValue" name="value" maxlength="256" required />
            </mat-form-field>
            <mat-form-field appearance="outline" class="sp-full-row">
              <mat-label>Description</mat-label>
              <textarea
                matInput
                [(ngModel)]="draftDescription"
                name="description"
                maxlength="512"
                rows="2"
              ></textarea>
            </mat-form-field>
            <mat-form-field appearance="outline" class="sp-full-row">
              <mat-label>Motif de la modification</mat-label>
              <textarea
                matInput
                [(ngModel)]="draftReason"
                name="reason"
                maxlength="1024"
                rows="2"
                required
              ></textarea>
            </mat-form-field>
            <div class="sp-actions sp-full-row">
              <sp-button
                type="submit"
                icon="save"
                [disabled]="
                  saving() || !draftCode.trim() || !draftValue.trim() || !draftReason.trim()
                "
              >
                {{ saving() ? 'Enregistrement…' : 'Enregistrer' }}
              </sp-button>
              <sp-button
                type="button"
                variant="secondary"
                (buttonClick)="editorMode.set(null)"
                [disabled]="saving()"
                >Annuler</sp-button
              >
            </div>
          </form>
        </sp-card>
      }

      @if (history(); as changes) {
        <sp-card
          [title]="historyCode() === null ? 'Historique global' : 'Historique — ' + historyCode()"
        >
          @if (historyCode() === null) {
            <div class="sp-history-filters">
              <mat-form-field appearance="outline"
                ><mat-label>Code</mat-label
                ><input matInput [(ngModel)]="historyFilterCode" name="history-code"
              /></mat-form-field>
              <mat-form-field appearance="outline"
                ><mat-label>Auteur</mat-label
                ><input matInput [(ngModel)]="historyFilterActor" name="history-actor"
              /></mat-form-field>
              <mat-form-field appearance="outline">
                <mat-label>Opération</mat-label>
                <mat-select [(ngModel)]="historyFilterOperation" name="history-operation">
                  <mat-option value="">Toutes</mat-option>
                  <mat-option value="CREATE">Création</mat-option>
                  <mat-option value="UPDATE">Modification</mat-option>
                  <mat-option value="RESTORE">Restauration</mat-option>
                </mat-select>
              </mat-form-field>
              <mat-form-field appearance="outline"
                ><mat-label>Du</mat-label
                ><input
                  matInput
                  type="datetime-local"
                  [(ngModel)]="historyFilterFrom"
                  name="history-from"
              /></mat-form-field>
              <mat-form-field appearance="outline"
                ><mat-label>Au</mat-label
                ><input
                  matInput
                  type="datetime-local"
                  [(ngModel)]="historyFilterTo"
                  name="history-to"
              /></mat-form-field>
              <div class="sp-actions">
                <sp-button type="button" icon="filter_alt" (buttonClick)="viewHistory(null)"
                  >Filtrer</sp-button
                >
              </div>
            </div>
          }
          <div class="sp-actions sp-history-heading-actions">
            <sp-button
              type="button"
              variant="secondary"
              icon="close"
              (buttonClick)="history.set(null)"
              >Fermer</sp-button
            >
          </div>
          <div class="sp-table-scroll">
            <table class="sp-table">
              <thead>
                <tr>
                  <th>Date UTC</th>
                  <th>Code</th>
                  <th>Opération</th>
                  <th>Ancienne valeur</th>
                  <th>Nouvelle valeur</th>
                  <th>Auteur</th>
                  <th>Motif</th>
                  <th>Actions</th>
                </tr>
              </thead>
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
                      <sp-button
                        type="button"
                        variant="secondary"
                        icon="restore"
                        [disabled]="restoring()"
                        (buttonClick)="prepareRestore(entry)"
                        >Restaurer cet état</sp-button
                      >
                    </td>
                  </tr>
                } @empty {
                  <tr>
                    <td colspan="8">Aucun historique enregistré.</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          <div class="sp-pagination">
            <span>Page {{ changes.number + 1 }} / {{ changes.totalPages || 1 }}</span>
            <div class="sp-actions">
              <sp-button
                type="button"
                variant="secondary"
                icon="chevron_left"
                (buttonClick)="viewHistory(historyCode(), changes.number - 1)"
                [disabled]="changes.number === 0"
                >Précédent</sp-button
              >
              <sp-button
                type="button"
                variant="secondary"
                icon="chevron_right"
                (buttonClick)="viewHistory(historyCode(), changes.number + 1)"
                [disabled]="changes.number + 1 >= changes.totalPages"
                >Suivant</sp-button
              >
            </div>
          </div>
        </sp-card>
      }

      @if (restoreTarget(); as target) {
        <sp-card [title]="'Confirmer la restauration de ' + target.typeCode">
          @if (restoreCurrent(); as current) {
            <div class="sp-restore-summary">
              <p>
                <strong>Valeur actuelle :</strong> {{ current.valeurCode }} ({{
                  current.description ?? '—'
                }})
              </p>
              <p>
                <strong>Valeur visée :</strong> {{ target.newValue }} ({{
                  target.newDescription ?? '—'
                }})
              </p>
            </div>
            <mat-form-field appearance="outline" class="sp-restore-reason">
              <mat-label>Motif de restauration</mat-label>
              <textarea
                matInput
                name="restore-reason"
                [(ngModel)]="restoreReason"
                maxlength="1024"
                rows="2"
                required
              ></textarea>
            </mat-form-field>
            <div class="sp-actions">
              <sp-button
                type="button"
                icon="restore"
                (buttonClick)="confirmRestore()"
                [disabled]="restoring() || !restoreReason.trim()"
              >
                {{ restoring() ? 'Restauration…' : 'Confirmer la restauration' }}
              </sp-button>
              <sp-button
                type="button"
                variant="secondary"
                (buttonClick)="cancelRestore()"
                [disabled]="restoring()"
                >Annuler</sp-button
              >
            </div>
          } @else {
            <p>Chargement de l'état courant…</p>
            <sp-button type="button" variant="secondary" (buttonClick)="cancelRestore()"
              >Annuler</sp-button
            >
          }
        </sp-card>
      }
    </section>
  `,
  styles: `
    :host {
      display: block;
    }
    .sp-general-parameters {
      display: grid;
      gap: var(--sp-space-4);
      min-width: 0;
    }
    .back-link {
      justify-self: start;
    }
    .sp-filters {
      display: grid;
      grid-template-columns: minmax(16rem, 1fr) auto;
      gap: var(--sp-space-3);
      align-items: start;
    }
    .sp-actions,
    .sp-row-actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--sp-space-2);
    }
    .sp-filters .sp-actions {
      padding-top: 0.4rem;
    }
    .sp-editor {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--sp-space-3);
    }
    .sp-full-row {
      grid-column: 1 / -1;
    }
    .sp-history-filters {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: var(--sp-space-3);
      align-items: start;
    }
    .sp-history-heading-actions {
      justify-content: flex-end;
      margin-bottom: var(--sp-space-3);
    }
    .sp-table-scroll {
      overflow-x: auto;
      max-width: 100%;
    }
    .sp-table {
      width: 100%;
      border-collapse: collapse;
    }
    .sp-table th,
    .sp-table td {
      text-align: left;
      padding: var(--sp-space-2);
      border-bottom: 1px solid var(--mat-sys-outline-variant);
      vertical-align: middle;
    }
    .sp-table th {
      white-space: nowrap;
    }
    .sp-table td:last-child {
      min-width: 11rem;
    }
    .sp-pagination {
      display: flex;
      justify-content: space-between;
      align-items: center;
      flex-wrap: wrap;
      gap: var(--sp-space-3);
      margin-top: var(--sp-space-3);
    }
    .sp-message {
      padding: var(--sp-space-3);
      border-radius: var(--sp-radius-md);
    }
    .sp-message--error {
      color: var(--sp-color-error-text);
      background: var(--sp-color-error-container);
    }
    .sp-message--success {
      color: var(--sp-color-text);
      background: var(--sp-color-primary-container);
    }
    .sp-restore-summary {
      margin-bottom: var(--sp-space-3);
    }
    .sp-restore-reason {
      width: 100%;
    }
    @media (max-width: 1000px) {
      .sp-filters,
      .sp-history-filters {
        grid-template-columns: repeat(2, minmax(0, 1fr));
      }
      .sp-filters .sp-actions {
        grid-column: 1 / -1;
      }
    }
    @media (max-width: 650px) {
      .sp-filters,
      .sp-history-filters,
      .sp-editor {
        grid-template-columns: 1fr;
      }
      .sp-full-row {
        grid-column: auto;
      }
    }
  `,
})
export class GeneralParametersPageComponent {
  private readonly api = inject(GeneralParametersApiClient);
  protected readonly loading = signal(false);
  protected readonly saving = signal(false);
  protected readonly restoring = signal(false);
  protected readonly restoreTarget = signal<GeneralParameterChange | null>(null);
  protected readonly restoreCurrent = signal<GeneralParameter | null>(null);
  protected restoreReason = '';
  protected readonly parameters = signal<GeneralParameterPage<GeneralParameter> | null>(null);
  protected readonly history = signal<GeneralParameterPage<GeneralParameterChange> | null>(null);
  protected readonly historyCode = signal<string | null>(null);
  protected readonly editorMode = signal<'create' | 'edit' | null>(null);
  protected readonly error = signal<string | null>(null);
  protected readonly success = signal<string | null>(null);
  protected filter = '';
  protected draftCode = '';
  protected draftValue = '';
  protected draftDescription = '';
  protected draftReason = '';
  protected historyFilterCode = '';
  protected historyFilterActor = '';
  protected historyFilterOperation = '';
  protected historyFilterFrom = '';
  protected historyFilterTo = '';

  constructor() {
    this.load(0);
  }

  protected load(page: number): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.search(this.filter, page).subscribe({
      next: (response) => {
        this.parameters.set(response);
        this.loading.set(false);
      },
      error: (response: HttpErrorResponse) => {
        this.loading.set(false);
        this.error.set(`Impossible de charger les paramètres (${response.status}).`);
      },
    });
  }

  protected startCreate(): void {
    this.editorMode.set('create');
    this.draftCode = '';
    this.draftValue = '';
    this.draftDescription = '';
    this.draftReason = '';
    this.success.set(null);
  }

  protected startEdit(value: GeneralParameter): void {
    this.editorMode.set('edit');
    this.draftCode = value.typeCode;
    this.draftValue = value.valeurCode;
    this.draftDescription = value.description ?? '';
    this.draftReason = '';
    this.success.set(null);
  }

  protected save(): void {
    const code = this.draftCode.trim();
    const body = {
      valeurCode: this.draftValue.trim(),
      description: this.draftDescription.trim() || null,
      reason: this.draftReason.trim(),
    };
    if (!code || !body.valeurCode || !body.reason || this.saving()) return;
    this.saving.set(true);
    this.error.set(null);
    const operation =
      this.editorMode() === 'create'
        ? this.api.create({ typeCode: code, ...body })
        : this.api.update(code, body);
    operation.subscribe({
      next: () => {
        this.saving.set(false);
        this.editorMode.set(null);
        this.success.set('Paramètre enregistré.');
        this.load(this.parameters()?.number ?? 0);
        if (this.history() !== null) this.viewHistory(this.historyCode());
      },
      error: (response: HttpErrorResponse) => {
        this.saving.set(false);
        this.error.set(`Enregistrement impossible (${response.status}).`);
      },
    });
  }

  protected prepareRestore(entry: GeneralParameterChange): void {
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
    this.api
      .restore(target.typeCode, {
        targetHistoryId: target.id,
        expectedCurrentValue: current.valeurCode,
        expectedCurrentDescription: current.description,
        reason,
      })
      .subscribe({
        next: () => {
          this.restoring.set(false);
          this.cancelRestore();
          this.success.set('Paramètre restauré.');
          this.load(this.parameters()?.number ?? 0);
          if (this.history() !== null) this.viewHistory(this.historyCode());
        },
        error: (response: HttpErrorResponse) => {
          this.restoring.set(false);
          this.error.set(
            response.status === 409
              ? 'Le paramètre a été modifié depuis la consultation. Rechargez les données avant une nouvelle tentative.'
              : `Restauration impossible (${response.status}).`,
          );
          if (response.status === 409) this.cancelRestore();
        },
      });
  }

  protected viewHistory(code: string | null, page = 0): void {
    this.error.set(null);
    this.api
      .history(code, page, 20, {
        code: this.historyFilterCode,
        actor: this.historyFilterActor,
        operation: this.historyFilterOperation,
        from: this.historyFilterFrom,
        to: this.historyFilterTo,
      })
      .subscribe({
        next: (response) => {
          this.historyCode.set(code);
          this.history.set(response);
        },
        error: (response: HttpErrorResponse) => {
          this.error.set(`Impossible de charger l'historique (${response.status}).`);
        },
      });
  }
}
