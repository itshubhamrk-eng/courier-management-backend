import { localIsoDate } from './date.util';

describe('localIsoDate', () => {
  it('uses the local calendar day, also just after midnight', () => {
    expect(localIsoDate(new Date(2026, 0, 5, 0, 30))).toBe('2026-01-05');
    expect(localIsoDate(new Date(2026, 11, 31, 23, 59))).toBe('2026-12-31');
  });
});
