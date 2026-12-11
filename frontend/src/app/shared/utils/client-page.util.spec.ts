import { clientPage } from './client-page.util';

describe('clientPage', () => {
  const all = Array.from({ length: 45 }, (_, i) => i + 1);

  it('slices the requested page and reports its position', () => {
    const p = clientPage(all, 1, 20);
    expect(p.content).toEqual(all.slice(20, 40));
    expect(p).toMatchObject({ page: 1, size: 20, totalElements: 45, totalPages: 3, first: false, last: false, hasNext: true });
  });

  it('clamps an index past the end to the last page', () => {
    const p = clientPage(all, 9, 20);
    expect(p.page).toBe(2);
    expect(p.content).toEqual([41, 42, 43, 44, 45]);
    expect(p.last).toBe(true);
  });

  it('treats an empty list as one empty page', () => {
    expect(clientPage([], 0, 20)).toMatchObject({ content: [], totalPages: 1, first: true, last: true, totalElements: 0 });
  });
});
