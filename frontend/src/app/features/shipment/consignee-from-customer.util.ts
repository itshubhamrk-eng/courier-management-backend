import { CustomerResponse } from '@core/models/customer.model';

/** What a picked TBB customer fills in as consignee. `pincodeId` (an address's pincode master id)
 *  still needs looking up to its 6-digit code; `pincode` is already the code (billing address). */
export interface ConsigneeFill { name: string; phone: string; address: string; pincode: string | null; pincodeId: string | null; }

/** The customer's default delivery address (else any active delivery/both address), falling back
 *  to its billing address and billing pincode when it has none. */
export function consigneeFromCustomer(c: CustomerResponse): ConsigneeFill {
  const active = (c.addresses ?? []).filter((a) => a.status === 'ACTIVE');
  const delivery = active.find((a) => a.isDefaultDelivery)
    ?? active.find((a) => a.addressUsage === 'DELIVERY' || a.addressUsage === 'BOTH');
  if (delivery) {
    return {
      name: c.displayName, phone: c.mobile ?? '',
      address: [delivery.addressLine1, delivery.addressLine2, delivery.landmark].filter((x) => !!x).join(', '),
      pincode: null, pincodeId: delivery.pincodeId ?? null
    };
  }
  return {
    name: c.displayName, phone: c.mobile ?? '',
    address: [c.billingAddressLine1, c.billingAddressLine2, c.billingCity, c.billingState].filter((x) => !!x).join(', '),
    pincode: c.billingPincode || null, pincodeId: null
  };
}
