/** The one place a branch/CP is turned into display text: `Name (CODE) · First Last`, the last
import { branchLabel } from '@shared/utils/branch-label.util';
 *  part being the branch's own user (its BRANCH_MANAGER account) when the API supplied one. */
export interface BranchLabelSource {
  branchName: string;
  branchCode: string;
  branchUserName?: string | null;
}

export function branchLabel(b: BranchLabelSource): string {
  const base = `${branchLabel(b)}`;
  return b.branchUserName ? `${base} · ${b.branchUserName}` : base;
}
