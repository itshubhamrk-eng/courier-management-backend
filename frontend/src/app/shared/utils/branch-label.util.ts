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

/** Branch types offered in branch dropdowns: Channel Partners and Hubs only. Offices of type
 *  BRANCH and vendors (PICKUP_DELIVERY_PARTNER) are never offered; vendors have their own
 *  vendor pickers. */
export const PICKABLE_BRANCH_TYPES: readonly string[] = ['CP', 'HUB'];

export function isPickableBranch(b: { branchType?: string | null }): boolean {
  return PICKABLE_BRANCH_TYPES.includes(b.branchType ?? '');
}

/**
 * A branch as a branch-picker option. Only CP and Hub are offered; any other branch (BRANCH
 * offices, vendors) comes back `hidden` — kept so a record already pointing at one still shows
 * its name, but not offered.
 */
export function branchOption(b: BranchLabelSource & { id: string; branchType?: string | null }):
    { value: string; label: string; hint?: string | null; hidden?: boolean } {
  // "Name (CODE)" in the box; the branch's own user is the muted second line in the list.
  const label = branchLabel({ ...b, branchUserName: null });
  const hint = b.branchUserName || null;
  return isPickableBranch(b) ? { value: b.id, label, hint } : { value: b.id, label, hint, hidden: true };
}
