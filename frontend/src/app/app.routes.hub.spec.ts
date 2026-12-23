import { describe, expect, it } from 'vitest';
import { Route } from '@angular/router';
import { routes } from './app.routes';

const all = (list: Route[]): Route[] => list.flatMap((r) => [r, ...all(r.children ?? [])]);

describe('Hub Operations routes', () => {
  it('opens hub In Scan as Manifest Receive', () => {
    const r = all(routes).find((x) => x.path === 'hub-operations/in-scan')!;
    expect(r.title).toBe('Manifest Receive');
    expect(r.data?.['heading']).toBe('Manifest Receive');
  });

  it('has no Sorting page', () => {
    expect(all(routes).some((x) => x.path === 'hub-operations/sorting')).toBe(false);
  });
});
