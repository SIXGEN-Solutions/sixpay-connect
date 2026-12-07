import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { environment } from '../../../../environments/environment';
import type { AppEnvironment } from '../../../../environments/environment.model';

export function m2mLocalAvailable(config: AppEnvironment = environment): boolean {
  return (
    !config.production &&
    config.backend.mode === 'api' &&
    !config.authentication.standalone &&
    config.apiBaseUrl === '' &&
    ['localhost', '127.0.0.1', '[::1]'].includes(window.location.hostname)
  );
}

export const m2mLocalGuard: CanActivateFn = () =>
  m2mLocalAvailable() || inject(Router).createUrlTree(['/forbidden']);
