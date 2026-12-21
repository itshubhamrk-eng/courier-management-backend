import { Observable, firstValueFrom, of, throwError } from 'rxjs';
import { vi } from 'vitest';
import { EwayBillWarning, askAboutEwayBills, ewayBillWarningMessage } from './eway-bill-warning.util';

const warn = (n: number): EwayBillWarning[] => Array.from({ length: n }, (_, i) => ({ shipmentNumber: `AMB-${i + 1}`, reason: 'No E-Way Bill number' }));

describe('askAboutEwayBills', () => {
  const confirm = vi.fn();
  const ask = (warnings: Observable<EwayBillWarning[]>) => firstValueFrom(askAboutEwayBills(warnings, { confirm }));
  beforeEach(() => vi.clearAllMocks());

  it('asks nothing when every bill is valid', async () => {
    expect(await ask(of([]))).toBe(true);
    expect(confirm).not.toHaveBeenCalled();
  });

  it('names the shipments, and the answer decides', async () => {
    confirm.mockReturnValueOnce(of(true)).mockReturnValueOnce(of(undefined));
    expect(await ask(of(warn(2)))).toBe(true);
    const data = confirm.mock.calls[0][0];
    expect(data.title).toBe('2 shipments have no valid E-Way Bill');
    expect(data.message).toContain('AMB-1 (No E-Way Bill number), AMB-2 (No E-Way Bill number)');
    expect(data.confirmLabel).toBe('Dispatch anyway');
    expect(await ask(of(warn(2)))).toBe(false);
  });

  it('a failed request does not stop the dispatch', async () => {
    expect(await ask(throwError(() => new Error('down')))).toBe(true);
    expect(confirm).not.toHaveBeenCalled();
  });

  it('lists the first 10 and counts the rest', () => {
    const message = ewayBillWarningMessage(warn(13));
    expect(message).toContain('AMB-10');
    expect(message).not.toContain('AMB-11');
    expect(message).toContain('and 3 more');
  });

  it('speaks of one shipment as one', async () => {
    confirm.mockReturnValue(of(true));
    await ask(of(warn(1)));
    expect(confirm.mock.calls[0][0].title).toBe('1 shipment has no valid E-Way Bill');
  });
});
