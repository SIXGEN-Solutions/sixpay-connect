import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, provideRouter, Router } from '@angular/router';
import { firstValueFrom, isObservable, of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { authorizationGuard } from '../../../core/auth/authorization.guard';
import { AuthenticationService } from '../../../core/auth/authentication.service';
import { ErrorService } from '../../../core/errors/error.service';
import { REPORTING_ROUTES } from '../../reporting/reporting.routes';
import { PaymentDetail } from '../models/payments';
import { PaymentsService } from '../services/payments.service';
import { PaymentDetailPageComponent } from './payment-detail-page.component';

describe('Payment detail audit navigation', () => {
  const payment: PaymentDetail = {
    paymentId: 'payment-1',
    paymentReference: 'PAY-001',
    tresorPayRequestId: 'request-1',
    observedCustomerId: null,
    financialInstitutionCode: 'REGIONAL',
    debtorAccount: null,
    amount: { amount: 1000, currency: 'XAF' },
    status: 'POSTED_PENDING_TFJ',
    reasonCode: null,
    createdAt: new Date('2026-12-27T00:00:00Z'),
    updatedAt: new Date('2026-12-27T00:00:00Z'),
    finalizedAt: null,
    correlationId: 'corr-1',
    aggregateVersion: 1,
    bankingVerification: null,
    posting: null,
    tfj: null,
    notifications: [],
    reversal: null,
  };

  let roles: Set<string>;
  let permissions: Set<string>;
  let standalone: boolean;

  beforeEach(() => {
    roles = new Set();
    permissions = new Set();
    standalone = false;

    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: PaymentsService, useValue: { get: () => of(payment) } },
        { provide: ErrorService, useValue: { currentError: signal(null), clear: vi.fn() } },
        {
          provide: AuthenticationService,
          useValue: {
            ready$: of(undefined),
            isAuthenticated: () => true,
            hasRole: (role: string) => roles.has(role),
            hasAnyRole: (expected: readonly string[]) => expected.some((role) => roles.has(role)),
            hasAllPermissions: (expected: readonly string[]) =>
              expected.every((permission) => permissions.has(permission)),
            hasPermission: (permission: string) => permissions.has(permission),
            get isStandaloneMode() {
              return standalone;
            },
          },
        },
      ],
    });
  });

  async function timelineLink(): Promise<Element | null> {
    const fixture = TestBed.createComponent(PaymentDetailPageComponent);
    fixture.detectChanges();
    await fixture.whenStable();

    const link = (fixture.nativeElement as HTMLElement).querySelector(
      'a[href="/reporting/payments/payment-1/timeline"]',
    );
    const route = REPORTING_ROUTES.find(
      (candidate) => candidate.path === 'payments/:paymentId/timeline',
    );
    expect(route?.canActivate).toContain(authorizationGuard);

    const snapshot = { data: route?.data ?? {} } as ActivatedRouteSnapshot;
    const router = TestBed.inject(Router);
    const decision = TestBed.runInInjectionContext(() =>
      authorizationGuard(snapshot, router.routerState.snapshot),
    );
    const result = isObservable(decision) ? await firstValueFrom(decision) : await decision;

    expect(link !== null).toBe(result === true);
    return link;
  }

  it('shows the link for an auditor with audit read permission', async () => {
    roles.add('AUDITOR');
    permissions.add('payment.audit.read');

    expect(await timelineLink()).not.toBeNull();
  });

  it.each(['ADMIN', 'MANAGER'])('hides the link for %s without the AUDITOR role', async (role) => {
    roles.add(role);
    permissions.add('payment.audit.read');

    expect(await timelineLink()).toBeNull();
  });

  it('hides the link for an auditor without permission in API mode', async () => {
    roles.add('AUDITOR');

    expect(await timelineLink()).toBeNull();
  });

  it('preserves explicit standalone auditor access', async () => {
    standalone = true;
    roles.add('AUDITOR');

    expect(await timelineLink()).not.toBeNull();
  });

  it('does not grant standalone access to an administrator without AUDITOR', async () => {
    standalone = true;
    roles.add('ADMIN');
    permissions.add('payment.audit.read');

    expect(await timelineLink()).toBeNull();
  });
});
