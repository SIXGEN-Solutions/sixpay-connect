import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { environment } from '../../../../environments/environment';
import type { AppEnvironment } from '../../../../environments/environment.model';

export function m2mLocalAvailable(config: AppEnvironment = environment): boolean {
  return (
    config.backend.mode === 'api' &&
    !config.authentication.standalone &&
    config.apiBaseUrl === ''
  );
}

export const m2mLocalGuard: CanActivateFn = () =>
  m2mLocalAvailable() || inject(Router).createUrlTree(['/forbidden']);
