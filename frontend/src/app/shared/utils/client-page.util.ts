import { Page } from '@core/models/page.model';

/** One page of a list that was loaded whole — for app-pagination over a client-side list.
 *  An index past the end clamps to the last page (e.g. after a filter shrinks the list). */
export function clientPage<T>(all: readonly T[], index: number, size: number): Page<T> {
  const totalPages = Math.max(1, Math.ceil(all.length / size));
  const page = Math.min(Math.max(0, index), totalPages - 1);
  return {
    content: all.slice(page * size, (page + 1) * size),
    page, size, totalElements: all.length, totalPages,
    first: page === 0, last: page >= totalPages - 1, hasNext: page < totalPages - 1
  };
}
