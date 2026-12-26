import { Injectable, effect, inject, signal } from '@angular/core';
import { catchError, of } from 'rxjs';
import { MasterDataService } from '@features/masters/master-data.service';
import { AppRole } from '../models/role.model';
import { AuthService } from './auth.service';

/**
 * Is the signed-in user staffed at a Vendor? A partner only collects and delivers,
 * so the sidebar narrows to that work (see `NavigationService`). Read from the branch directory by
 * the user's own `branchId`; false for anyone without a branch (admins) or when it cannot be read —
 * failing open to the full menu, never closed.
 */
@Injectable({ providedIn: 'root' })
export class PartnerContextService {
  private readonly auth = inject(AuthService);
  private readonly masters = inject(MasterDataService);

  /** A signal (not a plain field): resolved asynchronously under OnPush. */
  readonly isPartner = signal(false);
  /** Is the signed-in user staffed at a hub? A hub has no wallet, so wallet menus and pages hide. */
  readonly isHub = signal(false);
  /** Is the signed-in user staffed at a Channel Partner (CP) branch? CP logins do not see the bulk booking screens. */
  readonly isCp = signal(false);

  constructor() {
    effect(() => {
      const branchId = this.auth.user()?.branchId;
      // A company admin works for the whole company. A branch on their account is there for the
      // mobile app and must not cut the website menu down to that branch's own.
      if (!branchId || this.auth.hasAnyRole([AppRole.COMPANY_ADMIN])) { this.isPartner.set(false); this.isHub.set(false); this.isCp.set(false); return; }
      this.masters.branchDirectory().pipe(catchError(() => of([]))).subscribe((list) => {
        const type = list.find((b) => b.id === branchId)?.branchType;
        this.isPartner.set(type === 'PICKUP_DELIVERY_PARTNER');
        this.isHub.set(type === 'HUB');
        this.isCp.set(type === 'CP');
      });
    });
  }
}
