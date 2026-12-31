import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';

import { SpButtonComponent } from '../../../shared/components/button/sp-button.component';
import { SpCardComponent } from '../../../shared/components/card/sp-card.component';
import { SpToolbarComponent } from '../../../shared/components/toolbar/sp-toolbar.component';

import { AccountingApiClient } from '../api/accounting-api.client';
import {
  TfjOperationalCategory,
  TfjOperationalResponse,
} from '../models/accounting-tfj-operational';

@Component({
  selector: 'sp-accounting-tfj-operational-page',
  standalone: true,
  imports: [
    FormsModule,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    RouterLink,
    SpButtonComponent,
    SpCardComponent,
    SpToolbarComponent,
  ],
  styleUrl: './accounting-operational-page.scss',
  template: `
    <section class="sp-page">
      <sp-toolbar
        title="Suivi TFJ / Réconciliation"
        description="Consultation en lecture seule des confirmations TFJ et de leur état de réconciliation."
      >
        <a mat-stroked-button routerLink="/accounting">Retour à la comptabilisation</a>
      </sp-toolbar>

      <sp-card title="Filtres">
        <form class="sp-filter-grid" (ngSubmit)="search()">
          <mat-form-field appearance="outline">
            <mat-label>Date comptable</mat-label>
            <input matInput type="date" name="businessDate" [(ngModel)]="businessDate" />
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Catégorie</mat-label>
            <mat-select name="category" [(ngModel)]="category">
              <mat-option value="">Toutes</mat-option>
              @for (value of categories; track value) {
                <mat-option [value]="value">{{ value }}</mat-option>
              }
            </mat-select>
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Référence paiement</mat-label>
            <input
              matInput
              name="paymentReference"
              [(ngModel)]="paymentReference"
              placeholder="PAY-..."
            />
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Référence bancaire</mat-label>
            <input
              matInput
              name="bankPostingReference"
              [(ngModel)]="bankPostingReference"
              placeholder="Référence Core Banking"
            />
          </mat-form-field>

          <div class="sp-actions">
            <sp-button type="submit" icon="search" [disabled]="loading()">Rechercher</sp-button>
          </div>
        </form>
      </sp-card>

      <sp-card title="Confirmations TFJ">
        @if (error()) {
          <p class="sp-error" role="alert">{{ error() }}</p>
        }
        @if (loading()) {
          <p role="status">Chargement...</p>
        }

        @if (!loading() && items().length > 0) {
          <div class="sp-table-scroll" role="region" aria-label="Confirmations TFJ" tabindex="0">
            <table class="sp-table">
              <thead>
                <tr>
                  <th scope="col">Date comptable</th>
                  <th scope="col">Référence paiement</th>
                  <th scope="col">Référence bancaire</th>
                  <th scope="col">Statut TFJ</th>
                  <th scope="col">Matching</th>
                  <th scope="col">Catégorie</th>
                  <th scope="col">Détail</th>
                </tr>
              </thead>
              <tbody>
                @for (item of items(); track item.confirmationId) {
                  <tr>
                    <td>{{ item.businessDate }}</td>
                    <td>{{ item.paymentReference }}</td>
                    <td>{{ item.bankPostingReference }}</td>
                    <td>{{ item.tfjStatus }}</td>
                    <td>{{ item.matchStatus }}</td>
                    <td>{{ item.category }}</td>
                    <td>
                      <sp-button
                        type="button"
                        variant="secondary"
                        (buttonClick)="loadDetail(item.confirmationId)"
                      >
                        Consulter
                      </sp-button>
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }

        @if (!loading() && !error() && items().length === 0) {
          <p class="sp-empty">Aucune confirmation TFJ à afficher.</p>
        }

        @if (totalElements() > 0) {
          <footer class="sp-results-count" aria-live="polite">{{ totalElements() }} résultat(s)</footer>
        }
      </sp-card>

      @if (detail(); as selected) {
        <sp-card title="Détail de la confirmation">
          <dl class="sp-detail-grid">
            <dt>Confirmation</dt>
            <dd>{{ selected.confirmationId }}</dd>

            <dt>Institution financière</dt>
            <dd>{{ selected.financialInstitutionCode }}</dd>

            <dt>Date comptable</dt>
            <dd>{{ selected.businessDate }}</dd>

            <dt>Référence paiement</dt>
            <dd>{{ selected.paymentReference }}</dd>

            <dt>Référence bancaire</dt>
            <dd>{{ selected.bankPostingReference }}</dd>

            <dt>Batch TFJ</dt>
            <dd>{{ selected.tfjBatchReference || '—' }}</dd>

            <dt>Statut TFJ</dt>
            <dd>{{ selected.tfjStatus }}</dd>

            <dt>Canal d'observation</dt>
            <dd>{{ selected.observationChannel }}</dd>

            <dt>Matching</dt>
            <dd>{{ selected.matchStatus }}</dd>

            <dt>Payment associé</dt>
            <dd>{{ selected.matchedPaymentId || '—' }}</dd>

            <dt>Finalité publiée le</dt>
            <dd>{{ selected.finalityPublishedAt || '—' }}</dd>

            <dt>Code d'échec</dt>
            <dd>{{ selected.failureCode || '—' }}</dd>

            <dt>Action de récupération déclarée</dt>
            <dd>{{ selected.recoveryAction || '—' }}</dd>

            <dt>Catégorie opérateur</dt>
            <dd>{{ selected.category }}</dd>

            <dt>Corrélation</dt>
            <dd>{{ selected.correlationId }}</dd>
          </dl>
        </sp-card>
      }
    </section>
  `,
})
export class AccountingTfjOperationalPageComponent {
  private readonly api = inject(AccountingApiClient);

  readonly categories: TfjOperationalCategory[] = [
    'MATCHED',
    'QUARANTINED_UNMATCHED',
    'QUARANTINED_AMBIGUOUS',
    'FAILED',
    'FINALITY_PUBLICATION_PENDING',
    'COMPLETED',
  ];

  readonly items = signal<TfjOperationalResponse[]>([]);
  readonly detail = signal<TfjOperationalResponse | null>(null);
  readonly totalElements = signal(0);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);

  businessDate = '';
  category: TfjOperationalCategory | '' = '';
  paymentReference = '';
  bankPostingReference = '';

  search(): void {
    this.loading.set(true);
    this.error.set(null);
    this.detail.set(null);

    const query = {
      page: 0,
      size: 20,
      ...(this.businessDate ? { businessDate: this.businessDate } : {}),
      ...(this.category ? { category: this.category } : {}),
      ...(this.paymentReference.trim() ? { paymentReference: this.paymentReference.trim() } : {}),
      ...(this.bankPostingReference.trim()
        ? { bankPostingReference: this.bankPostingReference.trim() }
        : {}),
    };

    this.api
      .searchTfjOperations(query)
      .pipe(finalize(() => this.loading.set(false)))
      .subscribe({
        next: (response) => {
          this.items.set(response.content);
          this.totalElements.set(response.totalElements);
        },
        error: () => {
          this.items.set([]);
          this.totalElements.set(0);
          this.error.set('Impossible de charger le suivi TFJ / Réconciliation.');
        },
      });
  }

  loadDetail(confirmationId: string): void {
    this.error.set(null);

    this.api.getTfjOperation(confirmationId).subscribe({
      next: (response) => this.detail.set(response),
      error: () => {
        this.detail.set(null);
        this.error.set('Impossible de charger le détail de la confirmation TFJ.');
      },
    });
  }
}
