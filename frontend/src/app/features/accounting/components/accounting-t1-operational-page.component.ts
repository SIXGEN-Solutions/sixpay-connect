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
  AccountingT1OperationalCandidateStatus,
  AccountingT1OperationalResponse,
} from '../models/accounting-t1-operational';

@Component({
  selector: 'sp-accounting-t1-operational-page',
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
        title="Suivi opérationnel T1"
        description="Consultation en lecture seule des candidats Accounting du traitement T1."
      >
        <a mat-stroked-button routerLink="/accounting">Retour à la comptabilisation</a>
      </sp-toolbar>

      <sp-card title="Filtres">
        <form class="sp-filter-grid" (ngSubmit)="search()" #filterForm="ngForm">
          <mat-form-field appearance="outline">
            <mat-label>Date comptable</mat-label>
            <input matInput type="date" name="businessDate" [(ngModel)]="businessDate" />
          </mat-form-field>

          <mat-form-field appearance="outline">
            <mat-label>Statut</mat-label>
            <mat-select name="status" [(ngModel)]="status">
              <mat-option value="">Tous</mat-option>
              @for (value of statuses; track value) {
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

          <div class="sp-actions">
            <sp-button type="submit" icon="search" [disabled]="loading()">Rechercher</sp-button>
          </div>
        </form>
      </sp-card>

      <sp-card title="Candidats T1">
        @if (error()) {
          <p class="sp-error" role="alert">{{ error() }}</p>
        }
        @if (loading()) {
          <p role="status">Chargement...</p>
        }

        @if (!loading() && items().length > 0) {
          <div class="sp-table-scroll" role="region" aria-label="Candidats T1" tabindex="0">
            <table class="sp-table">
              <thead>
                <tr>
                  <th scope="col">Référence paiement</th>
                  <th scope="col">Date comptable</th>
                  <th scope="col">Statut</th>
                  <th scope="col">TRESOR PAY</th>
                  <th scope="col">Motif</th>
                  <th scope="col">Incident technique</th>
                  <th scope="col">Batch</th>
                </tr>
              </thead>
              <tbody>
                @for (item of items(); track item.publicPaymentReference) {
                  <tr>
                    <td>{{ item.publicPaymentReference }}</td>
                    <td>{{ item.accountingBusinessDate }}</td>
                    <td>{{ item.status }}</td>
                    <td>{{ item.tresorPayProviderStatus || '—' }}</td>
                    <td>{{ item.eligibilityReason }}</td>
                    <td>{{ item.technicalIssue }}</td>
                    <td>{{ item.batchId || '—' }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        }

        @if (!loading() && !error() && items().length === 0) {
          <p class="sp-empty">Aucun candidat opérationnel T1.</p>
        }

        @if (totalElements() > 0) {
          <footer class="sp-results-count" aria-live="polite">{{ totalElements() }} résultat(s)</footer>
        }
      </sp-card>
    </section>
  `,
})
export class AccountingT1OperationalPageComponent {
  private readonly api = inject(AccountingApiClient);

  readonly statuses: AccountingT1OperationalCandidateStatus[] = [
    'AWAITING_TRESORPAY_VERIFICATION',
    'ELIGIBLE_FOR_BATCH',
    'INELIGIBLE_FOR_CURRENT_SELECTION',
    'ASSIGNED_TO_BATCH',
  ];

  readonly items = signal<AccountingT1OperationalResponse[]>([]);
  readonly totalElements = signal(0);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);

  businessDate = '';
  status: AccountingT1OperationalCandidateStatus | '' = '';
  paymentReference = '';

  search(): void {
    this.loading.set(true);
    this.error.set(null);

    const query = {
      page: 0,
      size: 20,
      ...(this.businessDate ? { businessDate: this.businessDate } : {}),
      ...(this.status ? { status: this.status } : {}),
      ...(this.paymentReference.trim() ? { paymentReference: this.paymentReference.trim() } : {}),
    };

    this.api
      .searchT1Operations(query)
      .pipe(finalize(() => this.loading.set(false)))
      .subscribe({
        next: (response) => {
          this.items.set(response.content);
          this.totalElements.set(response.totalElements);
        },
        error: () => {
          this.items.set([]);
          this.totalElements.set(0);
          this.error.set('Impossible de charger le suivi opérationnel T1.');
        },
      });
  }
}
