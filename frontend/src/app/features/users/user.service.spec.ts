import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { ApiService } from '@core/services/api.service';
import { UserService } from './user.service';

describe('UserService hubs', () => {
  it('offers the hub branches, so Assign hub has something to pick', () => {
    const calls: Record<string, unknown>[] = [];
    TestBed.configureTestingModule({ providers: [{ provide: ApiService, useValue: {
      page: (_url: string, query: Record<string, unknown>) => {
        calls.push(query);
        return of({ content: [{ id: 'h1', branchName: 'Pune Hub', branchCode: 'PNQ', branchType: 'HUB' }] });
      }
    } }] });
    let hubs: unknown;
    TestBed.inject(UserService).hubs().subscribe((h) => (hubs = h));
    expect(calls[0]?.['branchType']).toBe('HUB');
    expect(hubs).toEqual([{ id: 'h1', label: 'Pune Hub', hint: 'PNQ', branchType: 'HUB' }]);
  });
});
