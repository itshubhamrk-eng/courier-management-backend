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
