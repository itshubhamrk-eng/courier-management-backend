import { Injectable, inject } from '@angular/core';
import { forkJoin, of } from 'rxjs';
import { catchError, map } from 'rxjs/operators';
import { AuthService } from '@core/auth/auth.service';
import { NotificationService } from '@core/services/notification.service';
import { ALL_ROWS } from '@core/models/page.model';
import { Manifest, Shipment, ShipmentDrs } from '@core/models/shipment.model';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { companyAddressLine } from '@features/shipment/consignment-print.util';
import { ManifestService } from '@features/manifest/manifest.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { MASTER_DEFINITIONS } from '@features/masters/master.config';
import { PrintLogService } from '@features/print-log/print-log.service';
import { branchLabel, branchPrintName } from '@shared/utils/branch-label.util';
import { renderDrsHtml } from './drs-print.util';
import { renderLoadingSheetHtml } from './loading-sheet-print.util';
import { ShipmentMovementService } from './shipment-movement.service';
import { withReason } from '@shared/utils/error-reason.util';

/** Prints the DRS run and the manifest legs a tracked shipment went on, from its own page —
 *  the same sheets DRS Report's Reprint and Manifest Creation's Print give, logged the same way.
 *  The print tab is opened before anything is fetched, while the click still counts as the
 *  user's (a tab opened after a reply arrives is blocked as a pop-up). */
@Injectable({ providedIn: 'root' })
export class ShipmentDocPrintService {
  private readonly auth = inject(AuthService);
  private readonly notify = inject(NotificationService);
  private readonly companyProfile = inject(CompanyProfileService);
  private readonly manifests = inject(ManifestService);
  private readonly masters = inject(MasterDataService);
  private readonly movement = inject(ShipmentMovementService);
  private readonly printLog = inject(PrintLogService);

  /** Every shipment on this DRS run — delivery user (or named person) + delivery branch + day,
   *  the day being the UTC date the server groups runs by. */
  printDrs(drs: ShipmentDrs, deliveryUserLabel: string): void {
    if (!drs.deliveryBranchId) { this.notify.error('This DRS has no delivery branch — cannot print it.'); return; }
    const win = window.open('', '_blank', 'width=800,height=900');
    if (!win) { this.notify.error('Pop-up blocked — allow pop-ups to print the DRS.'); return; }
    const runDate = new Date(drs.assignedAt).toISOString().slice(0, 10);
    const named = !drs.deliveryUserId;
    forkJoin({
      detail: this.movement.drsDetail(drs.deliveryUserId ?? null, drs.deliveryBranchId, runDate,
        named ? drs.deliveryPersonName ?? null : null, named ? drs.deliveryPersonMobile ?? null : null),
      branches: this.masters.branchDirectory().pipe(catchError(() => of([]))),
      modes: this.masters.options('payment-modes').pipe(catchError(() => of([]))),
      flags: this.paymentModeFlags(),
      company: this.companyProfile.get().pipe(catchError(() => of(null)))
    }).subscribe({
      next: ({ detail, branches, modes, flags, company }) => {
        const branch = branches.find((b) => b.id === detail.deliveryBranchId);
        const [y, m, d] = detail.runDate.split('-');
        const no = detail.drsNumber ?? drs.drsNumber ?? '—';
        const html = renderDrsHtml({
          rows: detail.shipments.map((s) => ({
            shipmentNumber: s.shipmentNumber, senderName: s.senderName, receiverName: s.receiverName,
            receiverContact: s.receiverContact, fromCity: s.fromCity, toCity: s.toCity,
            paymentLabel: modes.find((o) => o.value === s.paymentModeId)?.label ?? '—',
            collectAmount: flags.collect.has(s.paymentModeId) ? (s.netAmount ?? 0) : null
          })),
          drsNumber: no,
          branchLabel: branch ? branchLabel(branch) : detail.deliveryBranchId,
          deliveryUserLabel,
          dateLabel: `${d}/${m}/${y}`,
          companyName: company?.companyName ?? this.auth.companyName() ?? '',
          companyLogo: company?.logo ?? this.auth.companyLogo() ?? null,
          companyAddress: companyAddressLine(company),
          companyGst: company?.gstNumber ?? null,
          companyContact: company?.mobile ?? null
        });
        if (no !== '—') this.printLog.printWindow(win, html, 'DRS', no, no);
        else this.write(win, html);
      },
      error: (err: unknown) => { win.close(); this.notify.error(withReason('Could not load this DRS run.', err)); }
    });
  }

  /** One manifest leg as Manifest Creation prints it: every shipment on that manifest. */
  printManifest(m: Manifest): void {
    const win = window.open('', '_blank');
    if (!win) { this.notify.error('Pop-up blocked — allow pop-ups to print the manifest.'); return; }
    forkJoin({
      shipments: this.manifests.shipments(m.id).pipe(catchError(() => of([] as Shipment[]))),
      branches: this.masters.branchDirectory().pipe(catchError(() => of([]))),
      flags: this.paymentModeFlags(),
      company: this.companyProfile.get().pipe(catchError(() => of(null)))
    }).subscribe(({ shipments, branches, flags, company }) => {
      const names = new Map(branches.map((b) => [b.id, `${branchLabel(b)}${b.city ? ' — ' + b.city : ''}`]));
      const printNames = new Map(branches.map((b) => [b.id, branchPrintName(b)]));
      const html = renderLoadingSheetHtml(m, shipments, {
        topayModeIds: flags.topay,
        companyName: company?.companyName ?? this.auth.companyName(), companyLogo: company?.logo ?? this.auth.companyLogo(),
        companyAddress: companyAddressLine(company), companyGst: company?.gstNumber ?? null, companyContact: company?.mobile ?? null,
        fromLabel: m.pickupFromName || (names.get(m.bookingBranchId) ?? null),
        toLabel: m.deliveryBranchId ? printNames.get(m.deliveryBranchId) ?? null : null
      });
      this.printLog.printWindow(win, html, 'LOADING_SHEET', m.id, m.manifestNumber);
    });
  }

  /** `collect`: amount printed on the DRS (DRS Report's rule); `topay`: TO PAY FREIGHT on the
   *  manifest sheet (Manifest Creation's rule). */
  private paymentModeFlags() {
    return this.masters.list(MASTER_DEFINITIONS['payment-modes'], { page: 0, size: ALL_ROWS, status: 'ACTIVE' }).pipe(
      map((p) => ({
        collect: new Set(p.content.filter((r) => r['collectAtDelivery'] === true).map((r) => r.id)),
        topay: new Set(p.content.filter((r) => r['collectAtDelivery'] === true && r['cashOnDelivery'] !== true).map((r) => r.id))
      })),
      catchError(() => of({ collect: new Set<string>(), topay: new Set<string>() })));
  }

  private write(win: Window, html: string): void {
    win.document.write(html);
    win.document.close();
    win.focus();
  }
}
