import { Routes } from '@angular/router';

import { roleGuard } from '../../core/auth/role.guard';
import { m2mLocalGuard } from './guards/m2m-local.guard';

const ADMIN_ONLY = ['ADMIN'] as const;

export const ADMINISTRATION_ROUTES: Routes = [
  {
    path: 'm2m',
    canActivate: [roleGuard, m2mLocalGuard],
    data: { roles: ADMIN_ONLY },
    loadComponent: () =>
      import('./components/m2m-administration-page.component').then(
        (component) => component.M2mAdministrationPageComponent,
      ),
  },
  {
    path: '',
    canActivate: [roleGuard],
    data: { roles: ADMIN_ONLY },
    loadComponent: () =>
      import('./components/administration-page.component').then(
        (component) => component.AdministrationPageComponent,
      ),
  },
  {
    path: 'users',
    canActivate: [roleGuard],
    data: { roles: ADMIN_ONLY },
    loadComponent: () =>
      import('./components/security-users-page.component').then(
        (component) => component.SecurityUsersPageComponent,
      ),
  },
  {
    path: 'users/new',
    canActivate: [roleGuard],
    data: { roles: ADMIN_ONLY },
    loadComponent: () =>
      import('./components/security-user-create-page.component').then(
        (component) => component.SecurityUserCreatePageComponent,
      ),
  },
  {
    path: 'users/:userId',
    canActivate: [roleGuard],
    data: { roles: ADMIN_ONLY },
    loadComponent: () =>
      import('./components/security-user-detail-page.component').then(
        (component) => component.SecurityUserDetailPageComponent,
      ),
  },
  {
    path: 'settings',
    canActivate: [roleGuard],
    data: { roles: ADMIN_ONLY },
    loadComponent: () =>
      import('./components/settings-page.component').then(
        (component) => component.SettingsPageComponent,
      ),
  },
  {
    path: 'general-parameters',
    canActivate: [roleGuard],
    data: { roles: ADMIN_ONLY },
    loadComponent: () =>
      import('./components/general-parameters-page.component').then(
        (component) => component.GeneralParametersPageComponent,
      ),
  },
  {
    path: 'dynamic-settings',
    canActivate: [roleGuard],
    data: { roles: ADMIN_ONLY },
    loadComponent: () =>
      import('./components/dynamic-settings-page.component').then(
        (component) => component.DynamicSettingsPageComponent,
      ),
  },
  {
    path: 'integrations',
    canActivate: [roleGuard],
    data: { roles: ADMIN_ONLY },
    loadComponent: () =>
      import('./components/integrations-page.component').then(
        (component) => component.IntegrationsPageComponent,
      ),
  },
];
