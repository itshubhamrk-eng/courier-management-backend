import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { ShipmentResponse } from '@core/models/shipment.model';
import { ShipmentKeyDetails } from './shipment-key-details';

const SHIPMENT = {
  fromCity: 'Pune', pickupPincode: '411001', numberOfPackages: 3, actualWeight: 12.5, chargeableWeight: 12.5,
  senderName: 'Asha Shah', senderContact: '9876500001', senderAddress: '12 MG Road, Pune',
  receiverName: 'Ravi Kale', receiverContact: '9876500002', receiverAddress: '4 Station Road, Nagpur'
} as ShipmentResponse;

describe('ShipmentKeyDetails', () => {
  function render(over: Partial<ShipmentResponse> = {}, branch = 'Kothrud CP (KTD)'): HTMLElement {
    const fixture = TestBed.createComponent(ShipmentKeyDetails);
    fixture.componentRef.setInput('shipment', { ...SHIPMENT, ...over });
    fixture.componentRef.setInput('bookingBranch', branch);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('shows branch, both parties with mobile and address, quantity and weight', () => {
    const text = render().textContent!;
    for (const part of ['Kothrud CP (KTD)', 'Asha Shah', '9876500001', '12 MG Road, Pune',
      'Ravi Kale', '9876500002', '4 Station Road, Nagpur', '3', '12.5 kg']) {
      expect(text).toContain(part);
    }
    expect(text).not.toContain('Chargeable');
  });

  it('adds the chargeable weight only when it differs', () => {
    expect(render({ chargeableWeight: 20 }).textContent).toContain('Chargeable 20 kg');
  });

  it('shows a dash for an unknown branch and no phone link without a number', () => {
    const el = render({ senderContact: '', receiverContact: '' }, '');
    expect(el.querySelector('.kd__main')!.textContent).toBe('—');
    expect(el.querySelector('a')).toBeNull();
  });
});
