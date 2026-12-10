/** The one place a branch/CP is turned into display text: `Name (CODE) · First Last`, the last
 *  part being the branch's own user (its BRANCH_MANAGER account) when the API supplied one. */
export interface BranchLabelSource {
  branchName: string;
  branchCode: string;
  branchUserName?: string | null;
}

export function branchLabel(b: BranchLabelSource): string {
  const base = `${b.branchName} (${b.branchCode})`;
  return b.branchUserName ? `${base} · ${b.branchUserName}` : base;
}

/** A vendor (Pickup-Delivery Partner) is stored as a branch of this type. */
export const VENDOR_BRANCH_TYPE = 'PICKUP_DELIVERY_PARTNER';

export function isVendorBranch(b: { branchType?: string | null }): boolean {
  return b.branchType === VENDOR_BRANCH_TYPE;
}

/**
 * A branch as a picker option. Vendors are not branches to the user, so an ordinary branch
 * picker keeps them only for showing a name already on a record (`hidden`); pickers where a
 * vendor is a valid choice pass `includeVendors` and get them labelled "— Vendor".
 */
export function branchOption(b: BranchLabelSource & { id: string; branchType?: string | null },
                             includeVendors = false): { value: string; label: string; hidden?: boolean } {
  const vendor = isVendorBranch(b);
  if (includeVendors) {
    return { value: b.id, label: vendor ? `${branchLabel(b)} — Vendor` : branchLabel(b) };
  }
  return vendor ? { value: b.id, label: branchLabel(b), hidden: true } : { value: b.id, label: branchLabel(b) };
}
