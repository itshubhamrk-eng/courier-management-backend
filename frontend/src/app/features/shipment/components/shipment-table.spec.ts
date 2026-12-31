import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';
import { Shipment } from '@core/models/shipment.model';
import { ShipmentTable } from './shipment-table';

const row = (id: string, extra: Partial<Shipment> = {}) => ({
  id, shipmentNumber: `PUN-${id}`, trackingNumber: 'T', bookingDate: '2026-12-31', bookingBranchId: 'b1',
  status: 'BOOKED', paymentModeId: 'p1', chargeableWeight: 1, netAmount: 0, ...extra
}) as unknown as Shipment;

describe('ShipmentTable — Rate Not Setup badge', () => {
  it('marks only the rows the server booked without a rate', () => {
    TestBed.configureTestingModule({ imports: [ShipmentTable], providers: [provideRouter([])] });
    const fixture = TestBed.createComponent(ShipmentTable);
    fixture.componentRef.setInput('rows', [row('1', { rateNotSet: true }), row('2')]);
    fixture.componentRef.setInput('perms', {});
    fixture.detectChanges();
    const badges = (fixture.nativeElement as HTMLElement).querySelectorAll('.rate-not-set');
    expect(badges.length).toBe(1);
    expect(badges[0].textContent).toContain('Rate Not Setup');
  });
});
