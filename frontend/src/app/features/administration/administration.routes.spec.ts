import { describe, expect, it } from 'vitest';

import { ADMINISTRATION_ROUTES } from './administration.routes';

describe('ADMINISTRATION_ROUTES', () => {
  it('keeps legacy settings route and adds separate ADMIN-only dynamic settings route', () => {
    const legacy = ADMINISTRATION_ROUTES.find((route) => route.path === 'settings');
    const dynamic = ADMINISTRATION_ROUTES.find((route) => route.path === 'dynamic-settings');
    const general = ADMINISTRATION_ROUTES.find((route) => route.path === 'general-parameters');

    expect(legacy).toBeDefined();
    expect(dynamic).toBeDefined();
    expect(dynamic?.data?.['roles']).toEqual(['ADMIN']);
    expect(general).toBeDefined();
    expect(general?.data?.['roles']).toEqual(['ADMIN']);
  });
});
