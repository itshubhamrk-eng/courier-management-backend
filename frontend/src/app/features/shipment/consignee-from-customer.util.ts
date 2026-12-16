import { CustomerAddress, CustomerResponse } from '@core/models/customer.model';

/** What a picked TBB customer fills in as consignee or consignor. `pincodeId` (an address's pincode
 *  master id) still needs looking up to its 6-digit code; `pincode` is already the code (billing). */
export interface ConsigneeFill { name: string; phone: string; address: string; pincode: string | null; pincodeId: string | null; }

function fill(c: CustomerResponse, isDefault: (a: CustomerAddress) => boolean, usage: 'PICKUP' | 'DELIVERY'): ConsigneeFill {
  const active = (c.addresses ?? []).filter((a) => a.status === 'ACTIVE');
  const chosen = active.find(isDefault) ?? active.find((a) => a.addressUsage === usage || a.addressUsage === 'BOTH');
  if (chosen) {
    return {
      name: c.displayName, phone: c.mobile ?? '',
      address: [chosen.addressLine1, chosen.addressLine2, chosen.landmark].filter((x) => !!x).join(', '),
      pincode: null, pincodeId: chosen.pincodeId ?? null
    };
  }
  return {
    name: c.displayName, phone: c.mobile ?? '',
    address: [c.billingAddressLine1, c.billingAddressLine2, c.billingCity, c.billingState].filter((x) => !!x).join(', '),
    pincode: c.billingPincode || null, pincodeId: null
  };
}

/** Consignee: the default delivery address (else any active delivery/both one), else billing. */
export function consigneeFromCustomer(c: CustomerResponse): ConsigneeFill {
  return fill(c, (a) => a.isDefaultDelivery, 'DELIVERY');
}

/** Consignor (the Credit Client itself): the default pickup address (else any active pickup/both
 *  one), else billing. */
export function consignorFromCustomer(c: CustomerResponse): ConsigneeFill {
  return fill(c, (a) => a.isDefaultPickup, 'PICKUP');
}

/** Sender pincode once a Credit Client is picked: the client's own code replaces whatever the field
 *  held (the hub's pincode default, or the last client's, even when locked — picking a client is a
 *  deliberate change). With no code on file the field is kept and `missing` asks the user to type it. */
export function senderPincodeOnClientPick(clientCode: string | null, current: string): { pincode: string; missing: boolean } {
  return clientCode ? { pincode: clientCode, missing: false } : { pincode: current, missing: true };
}
