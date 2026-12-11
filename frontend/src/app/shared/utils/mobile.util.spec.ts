import { cleanMobile } from './mobile.util';

describe('cleanMobile', () => {
  it('keeps digits only and stops at 10', () => {
    expect(cleanMobile('98765 43210')).toBe('9876543210');
    expect(cleanMobile('98765432109999')).toBe('9876543210');
    expect(cleanMobile('abc')).toBe('');
    expect(cleanMobile(null)).toBe('');
  });

  it('drops a pasted +91 or leading 0', () => {
    expect(cleanMobile('+91 98765 43210')).toBe('9876543210');
    expect(cleanMobile('09876543210')).toBe('9876543210');
  });
});
