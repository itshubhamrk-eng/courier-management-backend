import { HttpClient, HttpContext, HttpResponse, HttpContextToken, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, of, range } from 'rxjs';
import { map, mergeMap, switchMap, toArray } from 'rxjs/operators';
import { environment } from '@env/environment';
import { ApiResponse } from '../models/api-response.model';
import { ALL_ROWS, Page, PageQuery } from '../models/page.model';

/**
 * Opt-in per-request marker: the error interceptor still rethrows (so a caller's own
 * `catchError` runs), it just skips the global toast. For best-effort lookups where a
 * miss is an expected, silently-handled case — not a real error the user needs to see.
 */
export const SILENT_ERRORS = new HttpContextToken<boolean>(() => false);

/** The backend's own per-request limit. */
const MAX_PAGE_SIZE = 100;

/**
 * The single HTTP seam. Every feature service goes through here, so the ApiResponse
 * envelope is unwrapped in exactly one place and the base URL / params handling is
 * uniform. Errors keep the full envelope (surfaced by the error interceptor).
 */
@Injectable({ providedIn: 'root' })
export class ApiService {
  private readonly http = inject(HttpClient);
  private readonly base = environment.apiBaseUrl;

  get<T>(path: string, query?: Record<string, unknown>, context?: HttpContext): Observable<T> {
    return this.http
      .get<ApiResponse<T>>(this.base + path, { params: toParams(query), context })
      .pipe(map((r) => r.data));
  }

  /** Paged list — returns the Page<T> envelope for tables. `size: ALL_ROWS` returns every row. */
  page<T>(path: string, query?: PageQuery): Observable<Page<T>> {
    if (query?.size === ALL_ROWS) return this.allPages<T>(path, query);
    return this.http
      .get<ApiResponse<Page<T>>>(this.base + path, { params: toParams(query) })
      .pipe(map((r) => r.data));
  }

  private allPages<T>(path: string, query: PageQuery): Observable<Page<T>> {
    const fetch = (page: number) => this.page<T>(path, { ...query, page, size: MAX_PAGE_SIZE });
    return fetch(0).pipe(switchMap((first) => first.totalPages <= 1 ? of(first) :
      range(1, first.totalPages - 1).pipe(
        mergeMap(fetch, 4),
        toArray(),
        map((rest): Page<T> => {
          const content = [first, ...rest.sort((a, b) => a.page - b.page)].flatMap((p) => p.content);
          return { ...first, content, size: content.length, totalPages: 1, last: true, hasNext: false };
        })
      )));
  }

  post<T>(path: string, body: unknown, query?: Record<string, unknown>): Observable<T> {
    return this.http.post<ApiResponse<T>>(this.base + path, body, { params: toParams(query) }).pipe(map((r) => r.data));
  }

  put<T>(path: string, body: unknown): Observable<T> {
    return this.http.put<ApiResponse<T>>(this.base + path, body).pipe(map((r) => r.data));
  }

  patch<T>(path: string, body: unknown, context?: HttpContext): Observable<T> {
    return this.http.patch<ApiResponse<T>>(this.base + path, body, { context }).pipe(map((r) => r.data));
  }

  delete<T>(path: string): Observable<T> {
    return this.http.delete<ApiResponse<T>>(this.base + path).pipe(map((r) => r.data));
  }

  /** Raw file download (CSV export, ...) — no ApiResponse envelope to unwrap. */
  getBlob(path: string, query?: Record<string, unknown>): Observable<Blob> {
    return this.http.get(this.base + path, { params: toParams(query), responseType: 'blob' });
  }

  /** Raw file download that also hands back the response headers (e.g. Content-Disposition). */
  getBlobResponse(path: string, query?: Record<string, unknown>): Observable<HttpResponse<Blob>> {
    return this.http.get(this.base + path, { params: toParams(query), responseType: 'blob', observe: 'response' });
  }
}

function toParams(query?: Record<string, unknown>): HttpParams {
  let params = new HttpParams();
  if (!query) return params;
  for (const [key, value] of Object.entries(query)) {
    if (value === undefined || value === null || value === '') continue;
    if (Array.isArray(value)) {
      value.forEach((v) => (params = params.append(key, String(v))));
    } else {
      params = params.set(key, String(value));
    }
  }
  return params;
}
