import { Injectable, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, of } from 'rxjs';
import { MasterDataService } from '@features/masters/master-data.service';
import { isVendorBranch } from '@shared/utils/branch-label.util';

/**
 * "From everywhere remove vendor code" (owner, 2027-01-01): for screens whose DTO carries a
 * `branchCode` but no `branchType`, this tells — from the cached branch directory — whether that
 * code (or branch id) belongs to a vendor (Pickup-Delivery Partner), so the code is not shown.
 * Rows that already carry `branchType` should use `shownBranchCode` from branch-label.util.
 */
@Injectable({ providedIn: 'root' })
export class VendorCodes {
  private readonly directory = toSignal(
    inject(MasterDataService).branchDirectory().pipe(catchError(() => of([]))),
    { initialValue: [] });

  private readonly vendorKeys = computed(() => {
    const keys = new Set<string>();
    for (const b of this.directory()) {
      if (isVendorBranch(b)) { keys.add(b.id); if (b.branchCode) keys.add(b.branchCode); }
    }
    return keys;
  });

  /** True when the code or id is a vendor's. */
  isVendor(code?: string | null, id?: string | null): boolean {
    const keys = this.vendorKeys();
    return (!!id && keys.has(id)) || (!!code && keys.has(code));
  }

  /** The code to display: null for a vendor or a blank code, the code otherwise. */
  shown(code?: string | null, id?: string | null): string | null {
    if (!code?.trim() || this.isVendor(code, id)) return null;
    return code;
  }
}
