import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it } from 'vitest';

import { AuthenticationService } from '../../../core/auth/authentication.service';
import { AccountingApiClient } from '../api/accounting-api.client';
import { AccountingService } from '../services/accounting.service';
import { AccountingOverviewPageComponent } from './accounting-overview-page.component';
import { AccountingT1OperationalPageComponent } from './accounting-t1-operational-page.component';
import { AccountingTfjOperationalPageComponent } from './accounting-tfj-operational-page.component';

describe('Accounting operational navigation', () => {
  let roles: Set<string>;
  let canRead: boolean;

  beforeEach(() => {
    roles = new Set();
    canRead = false;

    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        {
          provide: AuthenticationService,
          useValue: {
            hasAnyRole: (expected: readonly string[]) => expected.some((role) => roles.has(role)),
            hasPermission: (permission: string) => permission === 'accounting.read' && canRead,
          },
        },
        { provide: AccountingService, useValue: { search: () => of([]) } },
        { provide: AccountingApiClient, useValue: {} },
      ],
    });
  });

  async function renderOverview(): Promise<HTMLElement> {
    const fixture = TestBed.createComponent(AccountingOverviewPageComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  it.each(['ADMIN', 'MANAGER', 'AUDITOR'])(
    'shows both operational links for %s with read access',
    async (role) => {
      roles.add(role);
      canRead = true;

      const element = await renderOverview();

      expect(element.querySelector('a[href="/accounting/t1-operations"]')).not.toBeNull();
      expect(element.querySelector('a[href="/accounting/tfj-operations"]')).not.toBeNull();
    },
  );

  it('hides both links without accounting.read', async () => {
    roles.add('ADMIN');

    const element = await renderOverview();

    expect(element.querySelector('a[href="/accounting/t1-operations"]')).toBeNull();
    expect(element.querySelector('a[href="/accounting/tfj-operations"]')).toBeNull();
  });

  it('hides both links without an accounting role', async () => {
    canRead = true;

    const element = await renderOverview();

    expect(element.querySelector('a[href="/accounting/t1-operations"]')).toBeNull();
    expect(element.querySelector('a[href="/accounting/tfj-operations"]')).toBeNull();
  });

  it('provides a return link from T1', async () => {
    const fixture = TestBed.createComponent(AccountingT1OperationalPageComponent);
    fixture.detectChanges();
    await fixture.whenStable();

    expect(
      (fixture.nativeElement as HTMLElement).querySelector('a[href="/accounting"]'),
    ).not.toBeNull();
  });

  it('provides a return link from TFJ', async () => {
    const fixture = TestBed.createComponent(AccountingTfjOperationalPageComponent);
    fixture.detectChanges();
    await fixture.whenStable();

    expect(
      (fixture.nativeElement as HTMLElement).querySelector('a[href="/accounting"]'),
    ).not.toBeNull();
  });
});
