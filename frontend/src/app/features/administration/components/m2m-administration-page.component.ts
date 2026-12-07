import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';

import { SpCardComponent } from '../../../shared/components/card/sp-card.component';
import { SpToolbarComponent } from '../../../shared/components/toolbar/sp-toolbar.component';
import { PartnersService } from '../../partners/services/partners.service';
import { Partner, PartnerPage } from '../../partners/models/partners';
import { M2mAdministrationApiClient } from '../api/m2m-administration-api.client';
import { M2mCommand, M2mOperation, M2mPolicy, M2mResult } from '../models/m2m-administration';
import { m2mLocalAvailable } from '../guards/m2m-local.guard';

interface OperationEntry {
  readonly operation: M2mOperation;
  readonly command: M2mCommand;
  readonly outcome: string;
}

@Component({
  selector: 'sp-m2m-administration-page',
  imports: [FormsModule, RouterLink, SpCardComponent, SpToolbarComponent],
  templateUrl: './m2m-administration-page.component.html',
  styles: `
    :host,
    section {
      display: grid;
      gap: var(--sp-space-4);
    }
    .fields,
    .actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--sp-space-3);
    }
    label {
      display: grid;
      gap: var(--sp-space-2);
    }
    input,
    select,
    button {
      font: inherit;
      padding: 0.5rem;
    }
    dd {
      overflow-wrap: anywhere;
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
  protected clientId = '';
  protected partnerId = '';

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
    this.policy.set(null);
    this.pending.set(null);
    this.error.set('');
  }

  protected validTarget(): boolean {
    const partner = this.partner();
    return (
      m2mLocalAvailable() &&
      !this.busy() &&
      !!partner?.partnerIdentifier &&
      partner.partnerIdentifier.length <= 64 &&
      /^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/.test(this.clientId)
    );
  }

  protected request(operation: M2mOperation): void {
    if (!this.validTarget() || this.blocked()) return;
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
    this.policy.set(null);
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
    this.policy.set(null);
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
        },
        error: () => this.error.set('Politique indisponible ou client inconnu.'),
      });
  }

  private record(operation: M2mOperation, command: M2mCommand, outcome: string): void {
    this.entries.update((items) => [{ operation, command, outcome }, ...items]);
  }

  private uncertain(operation: M2mOperation, command: M2mCommand, message: string): void {
    this.blocked.set(true);
    this.record(operation, command, message);
    this.error.set(`${message} Vérifier les preuves autoritatives avant toute nouvelle commande.`);
  }
}
