import { Injectable, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { Observable, catchError, filter, map, of, switchMap } from 'rxjs';
import { NotificationService } from '@core/services/notification.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { needsPortalCheck } from '@features/reports/eway-bill-monitor.util';
import { EwayBillService } from './eway-bill.service';
import { EwayBillCorrectDialog } from './components/eway-bill-correct-dialog';
import { EwayBillExtendDialog } from './components/eway-bill-extend-dialog';

/**
 * What a person can do about an E-Way Bill, with its questions and messages. Used by the
 * monitor and by Shipment Details. Each emits true when the bill should be read again.
 */
@Injectable({ providedIn: 'root' })
export class EwayBillActionsService {
  private readonly bills = inject(EwayBillService);
  private readonly dialogs = inject(DialogService);
  private readonly dialog = inject(MatDialog);
  private readonly notify = inject(NotificationService);

  retry(id: string): Observable<boolean> { return this.attempt(id, false); }

  private attempt(id: string, checkedOnPortal: boolean): Observable<boolean> {
    return this.bills.retry(id, checkedOnPortal).pipe(
      map(() => { this.notify.success('E-Way Bill sent.'); return true; }),
      catchError((e: HttpErrorResponse) => {
        const message: string | undefined = e.error?.message;
        if (checkedOnPortal || !needsPortalCheck(message)) {
          this.notify.error(message ?? 'Could not retry the E-Way Bill.');
          return of(true);
        }
        return this.dialogs.confirm({
          title: 'Check the portal first',
          message: 'The last attempt got no answer, so the bill may already exist. '
            + 'Have you checked the portal, and is there no bill for this invoice?',
          confirmLabel: 'No bill there, send again', danger: true
        }).pipe(switchMap((yes) => (yes ? this.attempt(id, true) : of(true))));
      })
    );
  }

  correct(id: string): Observable<boolean> {
    return this.dialog.open(EwayBillCorrectDialog, {
      data: { id }, autoFocus: false, disableClose: true, width: '960px', maxWidth: '96vw', panelClass: 'app-dialog'
    }).afterClosed().pipe(map(Boolean));
  }

  extend(id: string): Observable<boolean> {
    return this.dialog.open(EwayBillExtendDialog, {
      data: { id }, autoFocus: false, disableClose: true, width: '520px', maxWidth: '96vw', panelClass: 'app-dialog'
    }).afterClosed().pipe(map(Boolean));
  }

  cancelForCancelledShipment(id: string): Observable<boolean> {
    return this.dialogs.confirm({
      title: 'Cancel E-Way Bill', danger: true, confirmLabel: 'Cancel E-Way Bill',
      message: 'The shipment is cancelled. Its E-Way Bill will be cancelled too, on the E-Way Bill system as well when it was made here.'
    }).pipe(
      filter(Boolean),
      switchMap(() => this.bills.cancel(id, 'Shipment cancelled', 'ORDER_CANCELLED')),
      map(() => { this.notify.success('E-Way Bill cancelled.'); return true; }),
      catchError((e: HttpErrorResponse) => {
        this.notify.error(e.error?.message ?? 'Could not cancel the E-Way Bill.');
        return of(true);
      })
    );
  }
}
