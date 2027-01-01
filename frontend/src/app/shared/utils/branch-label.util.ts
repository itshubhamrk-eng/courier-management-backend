/** The one place a branch/CP is turned into display text: `Name (CODE) · First Last`, the last
 *  part being the branch's own user (its BRANCH_MANAGER account) when the API supplied one.
 *  Left off (on request, 2026-12-30) for a hub, and when it only repeats the branch name.
 *  A vendor never shows its `(CODE)` (owner, 2027-01-01) — pass `branchType` through. */
export interface BranchLabelSource {
  branchName: string;
  branchCode: string;
  branchType?: string | null;
  branchUserName?: string | null;
}

export function branchLabel(b: BranchLabelSource): string {
  const code = shownBranchCode(b);
  const base = code ? `${b.branchName} (${code})` : b.branchName;
  const person = shownPerson(b);
  return person ? `${base} · ${person}` : base;
}

/** Branch name for the manifest prints (Manifest Finalization / Trip Hire Challan, Loading Sheet):
 *  like `branchLabel` plus the city, but without the `(CODE)` — on request, 2027-01-01. */
export function branchPrintName(b: BranchLabelSource & { city?: string | null }): string {
  const person = shownPerson(b);
  const city = b.city?.trim();
  return `${b.branchName}${person ? ' · ' + person : ''}${city ? ' — ' + city : ''}`;
}

/** The branch's own user, unless the branch is a hub or the name just repeats the branch's. */
export function shownPerson(b: BranchLabelSource): string | null {
  const person = b.branchUserName?.trim();
  if (!person || b.branchType === 'HUB') return null;
  return person.toLowerCase() === b.branchName.trim().toLowerCase() ? null : person;
}

/** A vendor (Pickup-Delivery Partner) is stored as a branch of this type. */
export const VENDOR_BRANCH_TYPE = 'PICKUP_DELIVERY_PARTNER';

export function isVendorBranch(b: { branchType?: string | null }): boolean {
  return b.branchType === VENDOR_BRANCH_TYPE;
}

/** The code to show next to a branch's name: none for a vendor (owner, 2027-01-01 — "from
 *  everywhere remove vendor code"), the branch's own code otherwise. The code stays in the data
 *  (search, forms), it is only not displayed. */
export function shownBranchCode(b: { branchCode?: string | null; branchType?: string | null }): string | null {
  if (isVendorBranch(b)) return null;
  return b.branchCode?.trim() ? b.branchCode : null;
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
  // "Name (CODE)" in the box (a vendor: name only); the branch's own user is the muted second line in the list.
  const label = branchLabel({ ...b, branchUserName: null });
  const hint = shownPerson(b);
  return isPickableBranch(b) ? { value: b.id, label, hint } : { value: b.id, label, hint, hidden: true };
}
