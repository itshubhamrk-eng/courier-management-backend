import { describe, expect, it } from 'vitest';
import { CustomerResponse } from '@core/models/customer.model';
import { consigneeFromCustomer } from './consignee-from-customer.util';

const base = {
  displayName: 'Shree Traders', mobile: '9876543210',
  billingAddressLine1: 'Shop 4, MG Road', billingAddressLine2: null, billingCity: 'Pune', billingState: 'Maharashtra', billingPincode: '411001',
  addresses: []
} as unknown as CustomerResponse;

describe('consigneeFromCustomer', () => {
  it('uses the default delivery address and its pincode id when there is one', () => {
    const c = { ...base, addresses: [
      { status: 'ACTIVE', addressUsage: 'PICKUP', isDefaultPickup: true, isDefaultDelivery: false, addressLine1: 'Godown', pincodeId: 'p-pick' },
      { status: 'ACTIVE', addressUsage: 'DELIVERY', isDefaultPickup: false, isDefaultDelivery: true, addressLine1: 'Plot 9', addressLine2: 'MIDC', landmark: 'Near gate', pincodeId: 'p-del' }
    ] } as unknown as CustomerResponse;
    expect(consigneeFromCustomer(c)).toEqual({ name: 'Shree Traders', phone: '9876543210', address: 'Plot 9, MIDC, Near gate', pincode: null, pincodeId: 'p-del' });
  });
  it('falls back to the billing address and billing pincode', () => {
    expect(consigneeFromCustomer(base)).toEqual({
      name: 'Shree Traders', phone: '9876543210', address: 'Shop 4, MG Road, Pune, Maharashtra', pincode: '411001', pincodeId: null
    });
  });
});
