import { AppRole } from '@core/models/role.model';

/** Roles that may open any branch's wallet (read): a company admin, and a Finance User
 *  (read-only; moving money stays admin-only). Mirrors `WalletServiceImpl.resolveBranchForRead`. */
const BRANCH_PICKERS: readonly string[] = [AppRole.COMPANY_ADMIN, AppRole.FINANCE_USER];

export function canPickWalletBranch(roles: readonly string[]): boolean {
  return roles.some((r) => BRANCH_PICKERS.includes(r));
}
