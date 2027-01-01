import { Injectable, inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Observable } from 'rxjs';
import { map } from 'rxjs/operators';
import { DeliveryAttempt } from '@core/models/shipment.model';
import { NotificationService } from '@core/services/notification.service';
import { NotDeliveredData, NotDeliveredDialog } from './not-delivered-dialog';
import { notDeliveredMessage } from './not-delivered.util';

/** Opens "Not delivered" for one DRS parcel and toasts the outcome. Emits the recorded
 *  attempt (the caller refreshes its list), or undefined when cancelled. */
@Injectable({ providedIn: 'root' })
export class NotDeliveredService {
  private readonly dialog = inject(MatDialog);
  private readonly notify = inject(NotificationService);

  /** @param branchName names the branch/hub id the parcel went back to, for the toast. */
  open(data: NotDeliveredData, branchName?: (id: string) => string | undefined): Observable<DeliveryAttempt | undefined> {
    return this.dialog.open<NotDeliveredDialog, NotDeliveredData, DeliveryAttempt | undefined>(NotDeliveredDialog,
      // disableClose: Esc/backdrop while the save is in flight would lose the toast and refresh.
      { data, autoFocus: false, disableClose: true, ariaLabelledBy: 'nd-title', panelClass: 'app-dialog' })
      .afterClosed()
      .pipe(map((attempt) => {
        if (!attempt) return undefined;
        const branch = attempt.deliveryBranchId && branchName ? branchName(attempt.deliveryBranchId) : undefined;
        const message = notDeliveredMessage(data.shipmentNumber, attempt, branch);
        if (attempt.outcome === 'RTO') this.notify.warn(message); else this.notify.success(message);
        return attempt;
      }));
  }
}
