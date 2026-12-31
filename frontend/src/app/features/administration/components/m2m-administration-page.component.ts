import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { SpButtonComponent } from '../../../shared/components/button/sp-button.component';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

import { SpCardComponent } from '../../../shared/components/card/sp-card.component';
import { SpToolbarComponent } from '../../../shared/components/toolbar/sp-toolbar.component';
import { PartnersService } from '../../partners/services/partners.service';
import { Partner, PartnerPage } from '../../partners/models/partners';
import { M2mAdministrationApiClient } from '../api/m2m-administration-api.client';
import {
  editablePolicy,
  confirmedReconciliation,
  reconciliationCommand,
  M2mReconciliationPage,
  M2mReconciliationOperation,
  M2mReconciliationDiagnostic,
  M2mReconciliationRequest,
  M2M_SCOPES,
  M2mCommand,
  M2mOperation,
  M2mPolicy,
  M2mReplaceEntitlementsRequest,
  M2mResult,
  M2mScope,
  sameScopes,
} from '../models/m2m-administration';
import { m2mLocalAvailable } from '../guards/m2m-local.guard';

interface OperationEntry {
  readonly operation: M2mOperation | 'entitlements';
  readonly command: M2mCommand;
  readonly outcome: string;
}

@Component({
  selector: 'sp-m2m-administration-page',
  imports: [
    FormsModule,
    RouterLink,
    MatFormFieldModule,
    MatInputModule,
    SpButtonComponent,
    SpCardComponent,
    SpToolbarComponent,
  ],
  templateUrl: './m2m-administration-page.component.html',
  styles: `
    :host {
      display: block;
      min-width: 0;
    }
    .sp-m2m-page {
      display: grid;
      gap: var(--sp-space-4);
      min-width: 0;
    }
    .back-link {
      justify-self: start;
    }
    .fields {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
      align-items: start;
      gap: var(--sp-space-3);
    }
    .actions,
    .pagination {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--sp-space-2);
    }
    .reconciliation-table {
      overflow-x: auto;
    }
    .reconciliation-table table {
      width: 100%;
      border-collapse: collapse;
    }
    .reconciliation-table th,
    .reconciliation-table td {
      padding: var(--sp-space-2);
      text-align: left;
      overflow-wrap: anywhere;
      border-bottom: 1px solid var(--mat-sys-outline-variant);
    }
    .pagination {
      padding-top: 0.4rem;
    }
    mat-form-field {
      width: 100%;
      min-width: 0;
    }
    .sp-message {
      padding: var(--sp-space-3);
      border-radius: var(--sp-radius-md);
      overflow-wrap: anywhere;
    }
    .sp-message--error {
      color: var(--sp-color-error-text);
      background: var(--sp-color-error-container);
    }
    .confirmation {
      margin-top: var(--sp-space-3);
      padding: var(--sp-space-3);
      border: 1px solid var(--mat-sys-outline-variant);
      border-radius: var(--sp-radius-md);
      overflow-wrap: anywhere;
    }
    .state-details {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--sp-space-2) var(--sp-space-3);
    }
    .state-details dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    .state-details dt {
      font-weight: 600;
    }
    fieldset {
      display: grid;
      gap: var(--sp-space-3);
      min-width: 0;
      margin: 0;
      padding: var(--sp-space-3);
      border: 1px solid var(--mat-sys-outline-variant);
      border-radius: var(--sp-radius-md);
    }
    .scope-option {
      display: flex;
      align-items: center;
      gap: var(--sp-space-2);
      overflow-wrap: anywhere;
    }
    .scope-option input {
      accent-color: var(--sp-color-primary);
      width: 1.125rem;
      height: 1.125rem;
      flex-shrink: 0;
    }
    li,
    p {
      overflow-wrap: anywhere;
    }
    @media (max-width: 1000px) {
      .fields {
        grid-template-columns: minmax(0, 1fr);
      }
      .pagination {
        padding-top: 0;
      }
    }
  `,
})
export class M2mAdministrationPageComponent {
  private readonly partners = inject(PartnersService);
  private readonly api = inject(M2mAdministrationApiClient);
  protected readonly page = signal<PartnerPage | null>(null);
  protected readonly partner = signal<Partner | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly result = signal<M2mResult | null>(null);
  protected readonly policy = signal<M2mPolicy | null>(null);
  protected readonly entries = signal<readonly OperationEntry[]>([]);
  protected readonly pending = signal<M2mOperation | null>(null);
  protected readonly blocked = signal(false);
  protected readonly scopes = M2M_SCOPES;
  protected readonly draft = signal<readonly M2mScope[]>([]);
  protected readonly entitlementPending = signal<M2mReplaceEntitlementsRequest | null>(null);
  protected reason = '';
  protected clientId = '';
  protected partnerId = '';

  private readonly destroyRef = inject(DestroyRef);
  protected readonly reconciliationPage = signal<M2mReconciliationPage | null>(null);
  protected readonly reconciliationSelected = signal<M2mReconciliationOperation | null>(null);
  protected readonly reconciliationDiagnostic = signal<M2mReconciliationDiagnostic | null>(null);
  protected readonly reconciliationPending = signal<M2mReconciliationRequest | null>(null);
  protected readonly reconciliationError = signal('');
  protected readonly reconciliationMessage = signal('');
  protected reconciliationClient = '';
  protected reconciliationPartner = '';
  private reconciliationFilters = { client: '', partner: '' };

  constructor() {
    this.load(0);
  }

  protected load(page: number): void {
    if (!m2mLocalAvailable() || this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.partners
      .search({ page, size: 20 })
      .pipe(finalize(() => this.busy.set(false)))
      .subscribe({
        next: (value) => this.page.set(value),
        error: () => this.error.set('Catalogue des partenaires indisponible.'),
      });
  }

  protected selectPartner(id: string): void {
    if (this.busy()) return;
    this.partnerId = id;
    this.partner.set(null);
    this.clearView();
    if (!id || !m2mLocalAvailable()) return;
    this.busy.set(true);
    this.partners
      .get(id)
      .pipe(finalize(() => this.busy.set(false)))
      .subscribe({
        next: (value) => this.partner.set(value),
        error: () => this.error.set('Détail du partenaire indisponible.'),
      });
  }

  protected clearView(): void {
    this.result.set(null);
    this.resetEntitlements();
    this.pending.set(null);
    this.error.set('');
  }

  protected validTarget(): boolean {
    const partner = this.partner();
    return (
      m2mLocalAvailable() &&
      !this.busy() &&
      !this.reconciliationPending() &&
      !!partner?.partnerIdentifier &&
      partner.partnerIdentifier.length <= 64 &&
      /^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/.test(this.clientId)
    );
  }

  protected request(operation: M2mOperation): void {
    if (!this.validTarget() || this.blocked()) return;
    this.entitlementPending.set(null);
    this.pending.set(operation);
  }

  protected confirm(): void {
    const operation = this.pending();
    const partner = this.partner();
    if (!operation || !partner || !this.validTarget() || this.blocked()) return;
    this.pending.set(null);
    const command: M2mCommand = {
      clientId: this.clientId,
      partnerIdentifier: partner.partnerIdentifier,
      correlationId: crypto.randomUUID(),
    };
    this.busy.set(true);
    this.error.set('');
    this.result.set(null);
    this.resetEntitlements();
    this.api
      .execute(operation, command)
      .pipe(finalize(() => this.busy.set(false)))
      .subscribe({
        next: (value) => {
          const enabled = operation === 'activate';
          if (
            value.clientId !== command.clientId ||
            value.partnerIdentifier !== command.partnerIdentifier ||
            value.keycloakEnabled !== enabled ||
            value.machineAssociationEnabled !== enabled
          ) {
            this.uncertain(operation, command, 'Réponse non conforme.');
            return;
          }
          this.result.set(value);
          this.record(operation, command, 'Confirmé par le backend');
        },
        error: (error: unknown) => {
          const status = error instanceof HttpErrorResponse ? error.status : 0;
          this.uncertain(operation, command, `Commande non confirmée (HTTP ${status}).`);
        },
      });
  }

  protected readPolicy(): void {
    if (!this.validTarget()) return;
    const client = this.clientId;
    const partner = this.partner()?.partnerIdentifier;
    this.busy.set(true);
    this.pending.set(null);
    this.resetEntitlements();
    this.error.set('');
    this.api
      .policy(client)
      .pipe(finalize(() => this.busy.set(false)))
      .subscribe({
        next: (value) => {
          if (value.clientId !== client || value.partnerIdentifier !== partner) {
            this.error.set('Association partenaire non conforme.');
            return;
          }
          this.policy.set(value);
          if (editablePolicy(value)) {
            this.draft.set(this.scopes.filter((scope) => value.desiredScopes.includes(scope)));
          }
        },
        error: () => this.error.set('Politique indisponible ou client inconnu.'),
      });
  }

  private resetEntitlements(): void {
    this.policy.set(null);
    this.draft.set([]);
    this.reason = '';
    this.entitlementPending.set(null);
  }

  protected canEditEntitlements(): boolean {
    const policy = this.policy();
    return (
      this.validTarget() &&
      !this.blocked() &&
      !this.pending() &&
      !this.entitlementPending() &&
      policy !== null &&
      policy.clientId === this.clientId &&
      policy.partnerIdentifier === this.partner()?.partnerIdentifier &&
      editablePolicy(policy)
    );
  }

  protected toggleScope(scope: M2mScope, checked: boolean): void {
    if (!this.canEditEntitlements()) return;
    this.draft.update((current) =>
      this.scopes.filter((item) => (item === scope ? checked : current.includes(item))),
    );
  }

  protected canSubmitEntitlements(): boolean {
    const policy = this.policy();
    return (
      this.canEditEntitlements() &&
      policy !== null &&
      !sameScopes(policy.desiredScopes, this.draft()) &&
      this.reason.trim().length > 0 &&
      this.reason.length <= 500 &&
      this.reason === this.reason.trim() &&
      !Array.from(this.reason).some((char) => {
        const code = char.charCodeAt(0);
        return code < 32 || (code >= 127 && code <= 159);
      })
    );
  }

  protected prepareEntitlements(): void {
    const policy = this.policy();
    if (!policy || !this.canSubmitEntitlements()) return;
    this.entitlementPending.set({
      partnerIdentifier: policy.partnerIdentifier,
      scopes: [...this.draft()],
      expectedVersion: policy.version,
      correlationId: crypto.randomUUID(),
      reason: this.reason,
    });
  }

  protected confirmEntitlements(): void {
    const body = this.entitlementPending();
    const policy = this.policy();
    const clientId = this.clientId;
    if (
      !body ||
      !policy ||
      !this.validTarget() ||
      this.blocked() ||
      this.pending() ||
      !editablePolicy(policy) ||
      policy.clientId !== clientId ||
      policy.partnerIdentifier !== this.partner()?.partnerIdentifier ||
      body.partnerIdentifier !== policy.partnerIdentifier ||
      body.expectedVersion !== policy.version
    ) {
      return;
    }
    const command: M2mCommand = {
      clientId,
      partnerIdentifier: body.partnerIdentifier,
      correlationId: body.correlationId,
    };
    this.busy.set(true);
    this.error.set('');
    this.resetEntitlements();
    this.api
      .replaceEntitlements(clientId, body)
      .pipe(finalize(() => this.busy.set(false)))
      .subscribe({
        next: (value) => {
          if (
            !value ||
            value.clientId !== clientId ||
            value.partnerIdentifier !== body.partnerIdentifier ||
            value.version !== body.expectedVersion + 1 ||
            !editablePolicy(value) ||
            !sameScopes(value.desiredScopes, body.scopes)
          ) {
            this.uncertain('entitlements', command, 'Réponse non conforme.');
            return;
          }
          this.policy.set(value);
          this.draft.set(this.scopes.filter((scope) => value.desiredScopes.includes(scope)));
          this.record('entitlements', command, 'Habilitations confirmées par le backend');
        },
        error: (error: unknown) => {
          const status = error instanceof HttpErrorResponse ? error.status : 0;
          if (status === 409) {
            const message = 'Conflit (HTTP 409). Relire la politique et vérifier la situation.';
            this.record('entitlements', command, message);
            this.error.set(message);
            return;
          }
          this.uncertain('entitlements', command, `Commande non confirmée (HTTP ${status}).`);
        },
      });
  }

  private record(
    operation: M2mOperation | 'entitlements',
    command: M2mCommand,
    outcome: string,
  ): void {
    this.entries.update((items) => [{ operation, command, outcome }, ...items]);
  }

  private uncertain(
    operation: M2mOperation | 'entitlements',
    command: M2mCommand,
    message: string,
  ): void {
    this.blocked.set(true);
    this.record(operation, command, message);
    this.error.set(`${message} Vérifier les preuves autoritatives avant toute nouvelle commande.`);
  }

  protected clearReconciliationSearch(): void {
    this.reconciliationPage.set(null);
    this.clearReconciliationSelection();
    this.reconciliationError.set('');
    this.reconciliationMessage.set('');
  }

  private clearReconciliationSelection(): void {
    this.reconciliationSelected.set(null);
    this.reconciliationDiagnostic.set(null);
    this.reconciliationPending.set(null);
  }

  protected searchReconciliations(): void {
    if (this.busy() || !m2mLocalAvailable()) return;
    this.reconciliationFilters = {
      client: this.reconciliationClient.trim(),
      partner: this.reconciliationPartner.trim(),
    };
    this.reconciliationMessage.set('');
    this.loadReconciliations(0);
  }

  protected loadReconciliations(page: number): void {
    if (this.busy() || !m2mLocalAvailable() || page < 0) return;
    this.clearReconciliationSelection();
    this.reconciliationPage.set(null);
    this.reconciliationError.set('');
    this.busy.set(true);
    this.api
      .listReconciliations(
        this.reconciliationFilters.client,
        this.reconciliationFilters.partner,
        page,
      )
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (value) => this.reconciliationPage.set(value),
        error: () => this.reconciliationError.set('Liste des révocations indisponible.'),
      });
  }

  protected diagnoseReconciliation(operation: M2mReconciliationOperation): void {
    if (this.busy() || !m2mLocalAvailable()) return;
    this.reconciliationSelected.set(operation);
    this.reconciliationDiagnostic.set(null);
    this.reconciliationPending.set(null);
    this.reconciliationError.set('');
    this.busy.set(true);
    this.api
      .diagnoseReconciliation(operation.operationId)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => this.busy.set(false)),
      )
      .subscribe({
        next: (value) => {
          if (
            !value?.operation ||
            value.operation.operationId !== operation.operationId ||
            value.operation.clientId !== operation.clientId ||
            value.operation.partnerIdentifier !== operation.partnerIdentifier ||
            value.operation.correlationId !== operation.correlationId
          ) {
            this.reconciliationError.set('Diagnostic non conforme. Actualiser la liste.');
            return;
          }
          this.reconciliationDiagnostic.set(value);
        },
        error: () =>
          this.reconciliationError.set('Diagnostic indisponible. Actualiser avant toute action.'),
      });
  }

  protected canReconcileSelected(): boolean {
    const selected = this.reconciliationSelected();
    const diagnostic = this.reconciliationDiagnostic();
    return (
      m2mLocalAvailable() &&
      !this.busy() &&
      !this.pending() &&
      !this.entitlementPending() &&
      !!selected &&
      !!diagnostic &&
      reconciliationCommand(selected, diagnostic) !== null
    );
  }

  protected prepareReconciliation(): void {
    const selected = this.reconciliationSelected();
    const diagnostic = this.reconciliationDiagnostic();
    if (!selected || !diagnostic || !this.canReconcileSelected()) return;
    this.reconciliationPending.set(reconciliationCommand(selected, diagnostic));
  }

  protected confirmReconciliation(): void {
    const command = this.reconciliationPending();
    const selected = this.reconciliationSelected();
    const diagnostic = this.reconciliationDiagnostic();
    if (!command || !selected || !diagnostic || !this.canReconcileSelected()) return;
    const current = reconciliationCommand(selected, diagnostic);
    if (
      !current ||
      current.clientId !== command.clientId ||
      current.partnerIdentifier !== command.partnerIdentifier ||
      current.correlationId !== command.correlationId ||
      current.expectedVersion !== command.expectedVersion
    )
      return;
    this.clearReconciliationSelection();
    this.reconciliationPage.set(null);
    this.reconciliationError.set('');
    this.reconciliationMessage.set('');
    this.busy.set(true);
    this.api
      .reconcile(command)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (value) => {
          if (confirmedReconciliation(command, value)) {
            this.reconciliationMessage.set('Réconciliation confirmée par le backend.');
          } else {
            this.blocked.set(true);
            this.reconciliationMessage.set('Réponse non conforme. Vérifier les états durables.');
          }
          this.busy.set(false);
          this.loadReconciliations(0);
        },
        error: (error: unknown) => {
          const status = error instanceof HttpErrorResponse ? error.status : 0;
          this.blocked.set(true);
          this.reconciliationMessage.set(
            status === 409
              ? 'Conflit de réconciliation. Consulter de nouveau le diagnostic.'
              : `Réconciliation non confirmée (HTTP ${status}). Vérifier les états durables.`,
          );
          this.busy.set(false);
          this.loadReconciliations(0);
        },
      });
  }
}
