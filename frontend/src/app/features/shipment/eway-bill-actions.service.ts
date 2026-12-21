import { Injectable, inject } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { Observable, catchError, filter, map, of, switchMap } from 'rxjs';
import { NotificationService } from '@core/services/notification.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { EwayBillAction, portalQuestion } from '@features/reports/eway-bill-monitor.util';
import { EwayBillService } from './eway-bill.service';
import { EwayBillCorrectDialog } from './components/eway-bill-correct-dialog';
import { EwayBillExtendDialog } from './components/eway-bill-extend-dialog';
import { EwayBillNumberDialog } from './components/eway-bill-number-dialog';
import { EwayBillCancelReason } from '@core/models/shipment.model';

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

  run(action: EwayBillAction, id: string): Observable<boolean> {
    switch (action) {
      case 'CORRECT': return this.correct(id);
      case 'RETRY': return this.retry(id);
      case 'ENTER_NUMBER': return this.enterNumber(id);
      case 'VEHICLE_ON_PORTAL': return this.vehicleOnPortal(id);
      case 'EXTEND': return this.extend(id);
      case 'CANCEL': return this.cancelForCancelledShipment(id);
    }
  }

  retry(id: string): Observable<boolean> {
    return this.send((checked) => this.bills.retry(id, checked), 'E-Way Bill sent.', 'Could not retry the E-Way Bill.', 'Send again');
  }

  cancel(id: string, remarks: string | undefined, reasonCode: EwayBillCancelReason | null): Observable<boolean> {
    return this.send((checked) => this.bills.cancel(id, remarks, reasonCode, checked), 'E-Way Bill cancelled.',
      'Could not cancel the E-Way Bill.', 'Cancel E-Way Bill');
  }

  /** When the server cannot tell how an earlier attempt ended, asks the person what the portal shows. */
  private send(call: (checkedOnPortal: boolean) => Observable<unknown>, done: string, failed: string, again: string,
               checkedOnPortal = false): Observable<boolean> {
    return call(checkedOnPortal).pipe(
      map(() => { this.notify.success(done); return true; }),
      catchError((e: HttpErrorResponse) => {
        const message: string | undefined = e.error?.message;
        const question = checkedOnPortal ? null : portalQuestion(message);
        if (!question) {
          this.notify.error(message ?? failed);
          return of(true);
        }
        return this.dialogs.confirm({ title: 'Check the portal first', message: question, confirmLabel: again, danger: true })
          .pipe(switchMap((yes) => (yes ? this.send(call, done, failed, again, true) : of(true))));
      })
    );
  }

  enterNumber(id: string): Observable<boolean> {
    return this.dialog.open(EwayBillNumberDialog, {
      data: { id }, autoFocus: false, disableClose: true, width: '440px', maxWidth: '96vw', panelClass: 'app-dialog'
    }).afterClosed().pipe(map(Boolean));
  }

  vehicleOnPortal(id: string): Observable<boolean> {
    return this.dialogs.confirm({
      title: 'Vehicle updated on the portal', confirmLabel: 'Yes, it is updated',
      message: 'Nothing is sent. Is the vehicle that carries the goods now on this E-Way Bill on the portal?'
    }).pipe(
      filter(Boolean),
      switchMap(() => this.bills.vehicleOnPortal(id)),
      map(() => { this.notify.success('E-Way Bill is valid again here.'); return true; }),
      catchError((e: HttpErrorResponse) => {
        this.notify.error(e.error?.message ?? 'Could not update the E-Way Bill.');
        return of(true);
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
      switchMap(() => this.cancel(id, 'Shipment cancelled', 'ORDER_CANCELLED'))
    );
  }
}
