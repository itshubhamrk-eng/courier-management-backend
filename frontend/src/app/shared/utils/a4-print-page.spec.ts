import { A4_PORTRAIT_SAFE_PRINT_CSS } from './a4-print-page';
import { renderDrsHtml } from '../../features/shipment-movement/drs-print.util';
import { renderLoadingSheetHtml } from '../../features/shipment-movement/loading-sheet-print.util';
import { renderHubManifestHtml } from '../../features/hub-operations/hub-manifest-print.util';
import { Manifest, Shipment } from '../../core/models/shipment.model';

describe('A4_PORTRAIT_SAFE_PRINT_CSS', () => {
  it('zeroes the page margin so the print dialog "Margins" choice cannot change the layout', () => {
    expect(A4_PORTRAIT_SAFE_PRINT_CSS).toContain('@page { size: A4 portrait; margin: 0; }');
  });

  it('keeps a 10mm white border inside the page, clear of the printer\'s unprintable edge', () => {
    expect(A4_PORTRAIT_SAFE_PRINT_CSS).toMatch(/body \{[^}]*padding: 10mm/);
  });
});

describe('A4 movement prints use the safe page rule', () => {
  const m = { id: 'm1', manifestNumber: 'MFT-1', totalPackages: 0 } as unknown as Manifest;
  const none: Shipment[] = [];

  it('DRS', () => {
    const html = renderDrsHtml({ rows: [], drsNumber: 'DRS1', branchLabel: 'Pune', deliveryUserLabel: 'Ravi', dateLabel: '01/01/2027',
      companyName: 'Amazing Logistics', companyLogo: null, companyAddress: null, companyGst: null, companyContact: null });
    expect(html).toContain(A4_PORTRAIT_SAFE_PRINT_CSS);
    expect(html).not.toContain('margin: 8mm');
  });

  it('Loading sheet', () => {
    const html = renderLoadingSheetHtml(m, none, {} as never);
    expect(html).toContain(A4_PORTRAIT_SAFE_PRINT_CSS);
    expect(html).not.toContain('margin: 8mm');
  });

  it('Hub manifest', () => {
    const html = renderHubManifestHtml(m, none, {} as never);
    expect(html).toContain(A4_PORTRAIT_SAFE_PRINT_CSS);
    expect(html).not.toContain('margin: 8mm');
  });
});
