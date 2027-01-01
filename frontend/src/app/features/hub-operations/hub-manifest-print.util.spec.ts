import { Manifest } from '@core/models/shipment.model';
import { HubManifestPrintInfo, renderHubManifestHtml } from './hub-manifest-print.util';

const info = { companyName: 'C', companyLogo: null, from: 'Pune Hub', to: 'Pune Hub', vehicle: '—',
  paymentMode: () => '—', destination: () => '—' } as HubManifestPrintInfo;

describe('renderHubManifestHtml From', () => {
  it('prints the customer names on a pickup manifest', () => {
    const html = renderHubManifestHtml({ manifestNumber: 'M-1', pickupFromName: 'Acme & Sons' } as Manifest, [], info);
    expect(html).toContain('Acme &amp; Sons → Pune Hub');
  });

  it('falls back to the branch name', () => {
    const html = renderHubManifestHtml({ manifestNumber: 'M-1', pickupFromName: null } as Manifest, [], info);
    expect(html).toContain('Pune Hub → Pune Hub');
  });
});
