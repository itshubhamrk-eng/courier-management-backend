import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ALL_ROWS, Page } from '../models/page.model';
import { ApiService } from './api.service';

describe('ApiService.page with ALL_ROWS', () => {
  let http: HttpTestingController;
  let result: Page<string> | undefined;
  let failed: boolean;

  const reply = (page: number, totalPages: number, content: string[]) =>
    http.expectOne((r) => r.params.get('page') === String(page) && r.params.get('size') === '100')
      .flush({ data: { content, page, size: 100, totalElements: 3, totalPages, last: page === totalPages - 1 } });

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    http = TestBed.inject(HttpTestingController);
    result = undefined;
    failed = false;
    TestBed.inject(ApiService).page<string>('/things', { page: 0, size: ALL_ROWS })
      .subscribe({ next: (p) => (result = p), error: () => (failed = true) });
  });
  afterEach(() => http.verify());

  it('merges every page in order, even when replies arrive out of order', () => {
    reply(0, 3, ['a']);
    reply(2, 3, ['c']);
    expect(result).toBeUndefined();
    reply(1, 3, ['b']);
    expect(result).toMatchObject({ content: ['a', 'b', 'c'], totalElements: 3, totalPages: 1, last: true });
  });

  it('makes one request when everything fits on one page', () => {
    reply(0, 1, ['a']);
    expect(result?.content).toEqual(['a']);
  });

  it('fails instead of returning a partial list', () => {
    reply(0, 2, ['a']);
    http.expectOne((r) => r.params.get('page') === '1').flush(null, { status: 500, statusText: 'x' });
    expect(failed).toBe(true);
    expect(result).toBeUndefined();
  });
});
