import { Observable, catchError, map, of, switchMap } from 'rxjs';
import type { ConfirmData } from '../components/ui-dialog/confirm-dialog';

/** One line of GET /api/v1/manifests/{id}/eway-bill-warnings. */
export interface EwayBillWarning {
  shipmentNumber: string;
  reason: string;
}

const LISTED = 10;

export function ewayBillWarningMessage(warnings: readonly EwayBillWarning[]): string {
  const listed = warnings.slice(0, LISTED).map((w) => `${w.shipmentNumber} (${w.reason})`).join(', ');
  const more = warnings.length - LISTED;
  return `${listed}${more > 0 ? ` and ${more} more` : ''}. Goods stopped on the road without a valid E-Way Bill can be held and fined.`;
}

/**
 * Asks before a dispatch when shipments that need an E-Way Bill have no valid one. Emits
 * whether to go on. It warns and never blocks: when the check itself fails, dispatch goes on.
 */
export function askAboutEwayBills(
  warnings$: Observable<EwayBillWarning[]>, dialog: { confirm(data: ConfirmData): Observable<boolean> }
): Observable<boolean> {
  return warnings$.pipe(
    catchError(() => of<EwayBillWarning[]>([])),
    switchMap((warnings) => !warnings.length ? of(true) : dialog.confirm({
      title: warnings.length === 1 ? '1 shipment has no valid E-Way Bill' : `${warnings.length} shipments have no valid E-Way Bill`,
      message: ewayBillWarningMessage(warnings), confirmLabel: 'Dispatch anyway', danger: true
    }).pipe(map(Boolean)))
  );
}
