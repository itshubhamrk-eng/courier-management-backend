import { describe, expect, it } from 'vitest';
import { printFileTitle, usePrintTitle } from './print-title.util';

describe('printFileTitle', () => {
  it('is the shipment number for one shipment', () => {
    expect(printFileTitle(['CP-KRD-000020'])).toBe('CP-KRD-000020');
  });

  it('names the first and last for several', () => {
    expect(printFileTitle(['CP-1', 'CP-2', 'CP-3'])).toBe('CP-1 to CP-3');
  });

  it('drops characters a file name cannot hold', () => {
    expect(printFileTitle(['AB/12:3'])).toBe('AB-12-3');
  });
});

describe('usePrintTitle', () => {
  it('sets the page title while printing and puts the old one back', () => {
    document.title = 'Courier';
    const restore = usePrintTitle('CP-KRD-000020');
    expect(document.title).toBe('CP-KRD-000020');
    restore();
    restore();
    expect(document.title).toBe('Courier');
  });
});
