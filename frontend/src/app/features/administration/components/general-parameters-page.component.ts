import { CommonModule } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { HttpErrorResponse } from '@angular/common/http';
import { GeneralParametersApiClient } from '../api/general-parameters-api.client';
import {
  GeneralParameter,
  GeneralParameterChange,
  GeneralParameterPage,
} from '../models/general-parameters';

@Component({
  selector: 'sp-general-parameters-page',
  imports: [CommonModule, FormsModule, RouterLink],
  template: `
    <section class="sp-general-parameters">
      <a routerLink="/administration">← Retour à l'administration</a>
      <h1>Paramètres généraux</h1>
      <p>Gestion des valeurs courantes et consultation de l'historique — accès administrateur.</p>
      @if (error()) {
        <p role="alert" class="error">{{ error() }}</p>
      }
      @if (success()) {
        <p role="status">{{ success() }}</p>
      }
      <div class="toolbar">
        <label
          >Rechercher <input [(ngModel)]="filter" (keyup.enter)="load(0)" name="filter"
        /></label>
        <button type="button" (click)="load(0)">Rechercher</button>
        <button type="button" (click)="startCreate()">Ajouter un paramètre</button>
        <button type="button" (click)="viewHistory(null)">Historique global</button>
      </div>
      @if (loading()) {
        <p>Chargement…</p>
      }
      @if (parameters(); as results) {
        <div class="table-wrap">
          <table>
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
                  <td>{{ parameter.typeCode }}</td>
                  <td>{{ parameter.valeurCode }}</td>
                  <td>{{ parameter.description || '—' }}</td>
                  <td>
                    <button type="button" (click)="startEdit(parameter)">Modifier</button>
                    <button type="button" (click)="viewHistory(parameter.typeCode)">
                      Historique
                    </button>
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
        <div class="pagination">
          <button
            type="button"
            (click)="load(results.number - 1)"
            [disabled]="results.number === 0"
          >
            Précédent
          </button>
          <span
            >Page {{ results.number + 1 }} / {{ results.totalPages || 1 }} ({{
              results.totalElements
            }}
            éléments)</span
          >
          <button
            type="button"
            (click)="load(results.number + 1)"
            [disabled]="results.number + 1 >= results.totalPages"
          >
            Suivant
          </button>
        </div>
      }
      @if (editorMode() !== null) {
        <form (ngSubmit)="save()" class="editor">
          <h2>
            {{ editorMode() === 'create' ? 'Ajouter un paramètre' : 'Modifier un paramètre' }}
          </h2>
          <label
            >Code
            <input
              [(ngModel)]="draftCode"
              name="code"
              maxlength="64"
              required
              [readOnly]="editorMode() === 'edit'"
              pattern="[A-Za-z0-9_.-]+"
            />
          </label>
          <label
            >Valeur
            <input [(ngModel)]="draftValue" name="value" maxlength="256" required />
          </label>
          <label
            >Description
            <textarea [(ngModel)]="draftDescription" name="description" maxlength="512"></textarea>
          </label>
          <label
            >Motif de la modification
            <textarea [(ngModel)]="draftReason" name="reason" maxlength="1024" required></textarea>
          </label>
          <div>
            <button
              type="submit"
              [disabled]="
                saving() || !draftCode.trim() || !draftValue.trim() || !draftReason.trim()
              "
            >
              {{ saving() ? 'Enregistrement…' : 'Enregistrer' }}
            </button>
            <button type="button" (click)="editorMode.set(null)" [disabled]="saving()">
              Annuler
            </button>
          </div>
        </form>
      }
      @if (history(); as changes) {
        <section class="history">
          @if (historyCode() === null) {
            <div class="toolbar">
              <label>Code <input [(ngModel)]="historyFilterCode" name="history-code" /></label>
              <label>Auteur <input [(ngModel)]="historyFilterActor" name="history-actor" /></label>
              <label
                >Opération
                <select [(ngModel)]="historyFilterOperation" name="history-operation">
                  <option value="">Toutes</option>
                  <option value="CREATE">Création</option>
                  <option value="UPDATE">Modification</option>
                  <option value="RESTORE">Restauration</option>
                </select>
              </label>
              <label
                >Du
                <input type="datetime-local" [(ngModel)]="historyFilterFrom" name="history-from"
              /></label>
              <label
                >Au <input type="datetime-local" [(ngModel)]="historyFilterTo" name="history-to"
              /></label>
              <button type="button" (click)="viewHistory(null)">Filtrer</button>
            </div>
          }
          <h2>Historique — {{ historyCode() ?? 'tous les paramètres' }}</h2>
          <button type="button" (click)="history.set(null)">Fermer</button>
          <div class="table-wrap">
            <table>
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
                      <button type="button" (click)="prepareRestore(entry)" [disabled]="restoring()">
                        Restaurer cet état
                      </button>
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
          <div class="pagination">
            <button
              type="button"
              (click)="viewHistory(historyCode(), changes.number - 1)"
              [disabled]="changes.number === 0"
            >
              Précédent
            </button>
            <span>Page {{ changes.number + 1 }} / {{ changes.totalPages || 1 }}</span>
            <button
              type="button"
              (click)="viewHistory(historyCode(), changes.number + 1)"
              [disabled]="changes.number + 1 >= changes.totalPages"
            >
              Suivant
            </button>
          </div>
        </section>
      }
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
  `,
  styles: `
    .sp-general-parameters {
      display: grid;
      gap: 1rem;
    }
    .toolbar,
    .pagination {
      display: flex;
      gap: 0.75rem;
      align-items: center;
      flex-wrap: wrap;
    }
    .table-wrap {
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 0.7rem;
      text-align: left;
      border-bottom: 1px solid var(--mat-sys-outline-variant);
    }
    .editor {
      display: grid;
      gap: 0.75rem;
      max-width: 46rem;
      padding: 1rem;
      border: 1px solid var(--mat-sys-outline-variant);
    }
    .editor label {
      display: grid;
      gap: 0.25rem;
    }
    .editor input,
    .editor textarea {
      width: 100%;
      box-sizing: border-box;
    }
    .history {
      display: grid;
      gap: 0.75rem;
    }
    .error {
      color: var(--mat-sys-error);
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
