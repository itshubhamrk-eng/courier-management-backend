/** Who may edit a shipment, by status — mirrors the backend (`ShipmentServiceImpl.requireEditableNow`).
 *  BOOKED: anyone with edit rights. Later: a company admin only (the edit re-posts the wallet
 *  money). CANCELLED: nobody. */
export function canEditShipment(status: string | null | undefined, isCompanyAdmin: boolean): boolean {
  if (!status || status === 'CANCELLED') return false;
  return status === 'BOOKED' || isCompanyAdmin;
}

/** Past BOOKED the shipment is routed on manifests, so its pickup / delivery pincode is fixed. */
export function routeLocked(status: string | null | undefined): boolean {
  return !!status && status !== 'BOOKED';
}
