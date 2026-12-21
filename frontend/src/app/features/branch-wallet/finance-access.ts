import { Injectable, computed, inject } from '@angular/core';
import { PermissionService } from '@core/auth/permission.service';
import { TickAction, TicksService } from '@core/auth/ticks.service';
import { AppRole } from '@core/models/role.model';

/** What the Finance screens show the signed-in user. Mirrors the server's FinanceTicks. */
export interface FinanceAccess {
  /** Choose any branch's wallet (reaches every branch). */
  pickBranch: boolean;
  recharge: boolean;
  requestTopup: boolean;
  credit: boolean;
  debit: boolean;
  viewTopups: boolean;
  decideTopup: boolean;
  exportTransactions: boolean;
  exportRechargeReport: boolean;
}

/**
 * @param can          PermissionService.can bound to the user (true for a menu not on ticks yet)
 * @param allBranches  TicksService.allBranches(): null while unknown
 * @param legacyAdmin  the old rule for the picker, used only while the reach is unknown
 */
export function financeAccess(
  can: (menu: string, action: TickAction) => boolean,
  allBranches: boolean | null,
  legacyAdmin: boolean
): FinanceAccess {
  return {
    pickBranch: allBranches ?? legacyAdmin,
    recharge: can('branch-wallet', 'CREATE'),
    requestTopup: can('topup-requests', 'CREATE'),
    credit: can('branch-wallet', 'UPDATE'),
    debit: can('branch-wallet', 'UPDATE'),
    viewTopups: can('topup-requests', 'READ'),
    decideTopup: can('topup-requests', 'UPDATE'),
    exportTransactions: can('wallet-transactions', 'DOWNLOAD'),
    exportRechargeReport: can('wallet-recharge-report', 'DOWNLOAD')
  };
}

// ---------------------------------------------------------------------------------------------
// Bound to the signed-in user, for the Finance pages.


type Legacy = { roles?: string[]; permissions?: string[] };

const VIEWERS = [AppRole.SUPER_ADMIN, AppRole.COMPANY_ADMIN, AppRole.BRANCH_MANAGER, AppRole.FINANCE_USER];
const REPORT_VIEWERS = [AppRole.COMPANY_ADMIN, AppRole.FINANCE_USER, AppRole.BRANCH_MANAGER];

/**
 * The rule each Finance box replaced, used only while /me/ticks has not said the menu is on
 * ticks (first load, or the fetch failed), so a failed fetch never shows more than before.
 */
const LEGACY: Record<string, Legacy> = {
  'branch-wallet:READ': { roles: VIEWERS, permissions: ['WALLET_READ'] },
  'branch-wallet:CREATE': { roles: [AppRole.COMPANY_ADMIN, AppRole.BRANCH_MANAGER, AppRole.FINANCE_USER], permissions: ['WALLET_RECHARGE'] },
  'branch-wallet:UPDATE': { roles: [AppRole.COMPANY_ADMIN] },
  'wallet-transactions:READ': { roles: VIEWERS, permissions: ['WALLET_READ', 'WALLET_SEARCH'] },
  'wallet-transactions:DOWNLOAD': { roles: VIEWERS, permissions: ['WALLET_READ', 'WALLET_SEARCH'] },
  'topup-requests:READ': { roles: [AppRole.COMPANY_ADMIN, AppRole.BRANCH_MANAGER] },
  'topup-requests:CREATE': { roles: [AppRole.BRANCH_MANAGER] },
  'topup-requests:UPDATE': { roles: [AppRole.COMPANY_ADMIN] },
  'wallet-recharge-report:READ': { roles: REPORT_VIEWERS, permissions: ['WALLET_READ', 'WALLET_SEARCH'] },
  'wallet-recharge-report:DOWNLOAD': { roles: REPORT_VIEWERS, permissions: ['WALLET_READ', 'WALLET_SEARCH'] },
  'finance-reports:READ': { roles: [AppRole.COMPANY_ADMIN, AppRole.FINANCE_USER, AppRole.ACCOUNTS] }
};

@Injectable({ providedIn: 'root' })
export class FinanceAccessService {
  private readonly perms = inject(PermissionService);
  private readonly ticks = inject(TicksService);

  /** May the user do `action` on a Finance menu: the tick, or the old rule until ticks are known. */
  can(menu: string, action: TickAction): boolean {
    return this.perms.can(menu, action, LEGACY[`${menu}:${action}`] ?? { roles: [AppRole.COMPANY_ADMIN] });
  }

  readonly access = computed(() =>
    financeAccess((m, a) => this.can(m, a), this.ticks.allBranches(), this.perms.hasAnyRole([AppRole.COMPANY_ADMIN])));
}
