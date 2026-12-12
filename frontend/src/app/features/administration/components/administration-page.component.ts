import { Component, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';

import { SpCardComponent } from '../../../shared/components/card/sp-card.component';
import { SpToolbarComponent } from '../../../shared/components/toolbar/sp-toolbar.component';
import { AdministrationOverview } from '../models/administration';
import { AdministrationService } from '../services/administration.service';
import { m2mLocalAvailable } from '../guards/m2m-local.guard';

@Component({
  selector: 'sp-administration-page',
  imports: [DatePipe, RouterLink, SpCardComponent, SpToolbarComponent],
  template: `
    <section class="sp-page">
      <sp-toolbar
        title="Administration"
        description="Configuration, utilisateurs et sécurité opérationnelle SIXPAY."
      />

      @if (m2mAvailable()) {
        <sp-card title="Applications techniques M2M" subtitle="Laboratoire local">
          <a spCardActions routerLink="m2m"> Ouvrir </a>
        </sp-card>
      }

      @if (overview(); as data) {
        <div class="sp-kpis">
          <sp-card title="Zone cutoff comptable">
            <strong>
              {{ data.settings.accountingCutoffZone }}
            </strong>
          </sp-card>

          <sp-card title="Heure cutoff comptable">
            <strong>
              {{ data.settings.accountingCutoffTime }}
            </strong>
          </sp-card>

          <sp-card title="Observation">
            <strong class="sp-date">
              {{ data.observedAt | date: 'dd/MM/yyyy HH:mm:ss' }}
            </strong>
          </sp-card>
        </div>

        <div class="sp-grid">
          <sp-card title="Utilisateurs & sécurité" subtitle="Identités, méthodes et autorisations">
            <p>Administrer Local, SSO, linking OIDC, statut utilisateur et audit.</p>
            <a spCardActions routerLink="users"> Ouvrir </a>
          </sp-card>

          <sp-card title="Paramètres généraux" subtitle="Projection historique en lecture seule">
            <p>
              Consulter les paramètres opérationnels exposés par le contrat Administration
              historique.
            </p>
            <a spCardActions routerLink="settings"> Ouvrir </a>
          </sp-card>

          <sp-card title="Gestion des paramètres généraux" subtitle="Valeurs en base et historique">
            <p>Créer et modifier les paramètres de general_parameter, consulter l'historique.</p>
            <a spCardActions routerLink="general-parameters"> Ouvrir </a>
          </sp-card>

          <sp-card title="Paramètres dynamiques" subtitle="Configuration opérationnelle modifiable">
            <p>Consulter, modifier et restaurer les paramètres DYNAMIC_OPERATIONAL autorisés.</p>
            <a spCardActions routerLink="dynamic-settings"> Ouvrir </a>
          </sp-card>

          <sp-card title="Intégrations" subtitle="État des dépendances">
            <p>
              {{ degradedCount() }} intégration(s) non disponible(s) ou dégradée(s) sur
              {{ data.integrations.length }}.
            </p>
            <a spCardActions routerLink="integrations"> Ouvrir </a>
          </sp-card>
        </div>
      }
    </section>
  `,
  styles: `
    :host,
    .sp-page {
      display: grid;
      gap: var(--sp-space-4);
    }

    .sp-kpis {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: var(--sp-space-3);
    }

    .sp-kpis strong {
      font-size: 2rem;
    }

    .sp-kpis .sp-date {
      font-size: 1rem;
    }

    .sp-grid {
      display: grid;
      grid-template-columns: repeat(3, minmax(0, 1fr));
      gap: var(--sp-space-3);
    }

    @media (max-width: 900px) {
      .sp-kpis,
      .sp-grid {
        grid-template-columns: 1fr;
      }
    }
  `,
})
export class AdministrationPageComponent {
  private readonly service = inject(AdministrationService);

  protected readonly m2mAvailable = m2mLocalAvailable;

  protected readonly overview = signal<AdministrationOverview | null>(null);

  constructor() {
    this.service.overview().subscribe((overview) => this.overview.set(overview));
  }

  protected degradedCount(): number {
    return (
      this.overview()?.integrations.filter((integration) => integration.health !== 'AVAILABLE')
        .length ?? 0
    );
  }
}
