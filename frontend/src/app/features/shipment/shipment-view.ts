import { ShipmentHistoryCard } from './components/shipment-history-card';
import { AT_CUSTOMER_LABEL, BOOKED_AT_OPTIONS, BookedAt, canChangeBookedAt, isAwaitingPickup } from '@core/utils/booked-at.util';
import { RATE_NOT_SET_LABEL } from '@core/utils/rate-not-set.util';
import { isTbbLabel } from '@core/utils/tbb.util';
import { ShipmentBusCrossingCard } from '@features/bus-depot/shipment-bus-crossing-card';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal, viewChild } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { MatIconModule } from '@angular/material/icon';
import { MatDialog } from '@angular/material/dialog';
import { Observable, forkJoin, of } from 'rxjs';
import { catchError, map } from 'rxjs/operators';
import { AuthService } from '@core/auth/auth.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { PermissionService } from '@core/auth/permission.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { AppRole } from '@core/models/role.model';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { MasterDataService } from '@features/masters/master-data.service';
import { CompanyProfileService } from '@features/company/company-profile.service';
import { ShipmentResponse, ShipmentCharge, TimelineStep, ShipmentDrs, ShipmentStatusHistoryEntry, CANCELLABLE_STATUSES, Manifest, ShipmentEwayBillInfo, PaymentModeChange, PaymentModeTarget, EwayBillCancelReason, EWAY_BILL_CANCEL_REASONS } from '@core/models/shipment.model';
import { ShipmentKeyDetails } from './components/shipment-key-details';
import { TrackingCard } from './components/tracking-card';
import { ChargeSummary } from './components/charge-summary';
import { ShipmentCommunicationCard } from '@features/communication/components/shipment-communication-card';
import { ShipmentService } from './shipment.service';
import { EwayBillService } from './eway-bill.service';
import { EwayBillActionsService } from './eway-bill-actions.service';
import { EWAY_BILL_ACTION_LABELS, EwayBillAction, actionsFor } from '@features/reports/eway-bill-monitor.util';
import { companyAddressLine, ConsignmentPrintData } from './consignment-print.util';
import { ShipmentPrintDataService } from './shipment-print-data.service';
import { printShipmentCopies } from './shipment-copy-print.util';
import { ShipmentLabelsDialog } from './shipment-labels-dialog';
import { LabelSize, ShipmentLabelData } from './shipment-label-print.util';
import { emptyPage } from '@core/models/page.model';
import { TicketService } from '@core/services/ticket.service';
import { Ticket } from '@core/models/ticket.model';
import { FollowUpService } from '@core/services/follow-up.service';
import { FollowUp } from '@core/models/follow-up.model';
import { ManifestService } from '@features/manifest/manifest.service';
import { VehicleService } from '@features/manifest/vehicle.service';
import { ShipmentMovementService } from '@features/shipment-movement/shipment-movement.service';
import { ShipmentDocPrintService } from '@features/shipment-movement/shipment-doc-print.service';
import { NotDeliveredService } from '@features/shipment-movement/not-delivered/not-delivered.service';
import { canMarkNotDelivered } from '@features/shipment-movement/not-delivered/not-delivered.util';
import { canEditShipment } from './shipment-edit-rules.util';

const WRITERS = [AppRole.COMPANY_ADMIN, AppRole.BRANCH_MANAGER, AppRole.BOOKING_OPERATOR];
interface MovementDoc {
  manifest: Manifest;
  createdAt: string | null;
  dispatchedAt: string | null;
  receivedAt: string | null;
  vehicle: string | null;
  driver: { name: string; mobile: string } | null;
}

const TIMELINE_ICONS: Record<string, string> = {
  BOOKED: 'add_box', MANIFEST_CREATED: 'qr_code_scanner',
  DISPATCHED: 'outbound', IN_SCAN: 'move_to_inbox', OUT_FOR_DELIVERY: 'directions_run',
  DELIVERED: 'task_alt'
};

/** Shipment Details — the booking in full, with the sender/receiver resolved, and links
 *  to the three sub-resource pages (Charges, History, Documents) the backend exposes as
 *  their own endpoints. */
@Component({
  selector: 'app-shipment-view',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe, DatePipe, RouterLink, MatIconModule, UiCard, UiLoader, UiButton, TrackingCard, ShipmentKeyDetails,
    ChargeSummary, ShipmentCommunicationCard, ShipmentBusCrossingCard, ShipmentHistoryCard],
  template: `
    @if (loading()) {
      <app-loader [minHeight]="320" caption="Loading…" />
    } @else if (!shipment()) {
      <app-card><p class="empty">Shipment not found or outside your scope.</p></app-card>
    } @else {
      <div class="sv">
        <app-tracking-card [shipmentNumber]="shipment()!.shipmentNumber" [trackingNumber]="shipment()!.trackingNumber"
                           [status]="shipment()!.status" [bookingDate]="shipment()!.bookingDate"
                           [expectedDeliveryDate]="shipment()!.expectedDeliveryDate ?? null"
                           [deliveredAt]="shipment()!.deliveredAt ?? null"
                           [fromCity]="shipment()!.fromCity ?? null" [toCity]="shipment()!.toCity ?? null" />

        @if (shipment()!.rateNotSet) {
          <div class="pm-flag rate-not-set" role="status">
            <mat-icon>price_change</mat-icon>
            <div>
              <strong>{{ rateNotSetLabel }}</strong>
              <span>No rate for this customer on this route — booked at zero, priced automatically once the rate is added.</span>
            </div>
          </div>
        }

        @if (awaitingPickup(shipment()!)) {
          <div class="pm-flag at-customer" role="status">
            <mat-icon>store</mat-icon>
            <div>
              <strong>{{ atCustomerLabel }}</strong>
              <span>Booked at the customer — receive it at the hub before it can move onward.</span>
            </div>
          </div>
        }

        <div class="booked-at">
          <span class="booked-at__label">Booked at</span>
          @if (bookedAtChangeable()) {
            <div class="booked-at__choice" role="group" aria-label="Booked at">
              @for (o of bookedAtOptions; track o.value) {
                <button type="button" [class.active]="currentBookedAt() === o.value"
                        [attr.aria-pressed]="currentBookedAt() === o.value" [disabled]="bookedAtSaving()"
                        (click)="changeBookedAt(o.value)">{{ o.label }}</button>
              }
            </div>
            <span class="booked-at__hint">Change while booked and not on a manifest.</span>
          } @else {
            <strong>{{ currentBookedAt() === 'CUSTOMER' ? 'Customer' : 'Hub' }}@if (currentBookedAt() === 'CUSTOMER' && shipment()!.pickupReceivedAt) { — received at hub {{ shipment()!.pickupReceivedAt | date: 'dd MMM yyyy, h:mm a' }}}</strong>
          }
        </div>

        <app-shipment-key-details [shipment]="shipment()!" [bookingBranch]="bookingBranchName()" />

        @if (paymentMode(); as pm) {
          @if (pm.changed) {
            <div class="pm-flag" role="status">
              <mat-icon>swap_horiz</mat-icon>
              <div>
                <strong>Payment mode changed by admin</strong>
                <span>{{ pm.changedFromModeName }} → {{ pm.currentModeName }}
                  @if (pm.changedAt) { · {{ pm.changedAt | date: 'dd MMM yyyy, h:mm a' }} }</span>
              </div>
            </div>
          }
        }

        <div class="sv__actions">
          <a class="sv__link" [routerLink]="['/shipments', id, 'history']"><mat-icon>history</mat-icon> History</a>
          <a class="sv__link" [routerLink]="['/shipments', id, 'documents']"><mat-icon>description</mat-icon> Documents</a>
          @if (isCompanyLevel()) {
            <a class="sv__link" [routerLink]="['/activity', 'Shipment', id]" [queryParams]="{ label: shipment()?.shipmentNumber }"><mat-icon>manage_search</mat-icon> Activity Timeline</a>
          }
          <a class="sv__link" [routerLink]="['/support/tickets/new']"
             [queryParams]="{ shipmentId: id, branchId: shipment()!.bookingBranchId }">
            <mat-icon>support_agent</mat-icon> Raise Ticket</a>
          <a class="sv__link" [routerLink]="['/follow-ups/new']"
             [queryParams]="{ shipmentId: id, branchId: shipment()!.bookingBranchId }">
            <mat-icon>event_repeat</mat-icon> Create Follow-up</a>
          <span class="sv__spacer"></span>
          <app-button variant="stroked" icon="label" (pressed)="printLabels()">Print Labels</app-button>
          @if (charge(); as c) {
            <app-button variant="stroked" icon="print" (pressed)="printCopy(c)">Shipment Copy</app-button>
          }
          @if (can().update && canEdit(shipment()!.status)) {
            <app-button variant="stroked" icon="edit" (pressed)="edit()">Edit</app-button>
          }
          @if (canNotDeliver() && shipment()!.status === 'OUT_FOR_DELIVERY') {
            <app-button variant="stroked" icon="report_problem" (pressed)="markNotDelivered()">Not delivered</app-button>
          }
          @if (can().cancel && cancellable()) {
            <app-button variant="danger" icon="cancel" (pressed)="cancel()">Cancel</app-button>
          }
        </div>

        <div class="sv__grid2">
          <app-card title="Timeline">
            @if (loadingDetails()) {
              <app-loader [minHeight]="140" caption="Loading…" />
            } @else {
              <div class="tl">
                @for (step of steps(); track $index) {
                  <div class="tl__row" [class.tl__row--done]="step.completed">
                    <div class="tl__icon"><mat-icon>{{ timelineIcon(step.status) }}</mat-icon></div>
                    <div class="tl__body">
                      <strong>{{ step.label }}</strong>
                      @if (step.completed) {
                        <span class="text-caption">{{ step.changedAt | date: 'medium' }}</span>
                      } @else {
                        <span class="text-caption tl__pending">Pending</span>
                      }
                    </div>
                    @if (step.status === 'MANIFEST_CREATED' && movementDocs().length) {
                      <app-button class="tl__print" variant="text" icon="print" (pressed)="printManifest()">Print Manifest</app-button>
                    } @else if (step.status === 'OUT_FOR_DELIVERY' && drs()) {
                      <app-button class="tl__print" variant="text" icon="print" (pressed)="printDrs()">Print DRS</app-button>
                    }
                  </div>
                }
              </div>
            }
          </app-card>

          <app-card title="Charges">
            @if (loadingDetails()) {
              <app-loader [minHeight]="140" caption="Loading…" />
            } @else if (charge(); as c) {
              @if (isTbb()) { <p class="empty">Credit customer (TBB) — amount is shown only on the billing invoice.</p> }
              @else { <app-charge-summary [charges]="c" /> }
              @if (paymentMode(); as pm) {
                @if (pm.changeable) {
                  <div class="pm-edit">
                    <span class="pm-edit__l">Payment mode: <strong>{{ pm.currentModeName }}</strong></span>
                    @for (t of pm.targets; track t.id) {
                      <app-button variant="stroked" icon="swap_horiz" [loading]="paymentModeSaving()"
                                  (pressed)="changePaymentMode(pm, t)">Change to {{ t.name }}</app-button>
                    }
                    <span class="rate-edit__h">Any status except cancelled. Switching re-posts the wallet money (booking debit, TO_PAY, COD) to match.</span>
                  </div>
                }
              }
              @if (canEditRate()) {
                <div class="rate-edit">
                  <label class="rate-edit__l">Weight (kg)
                    <input class="rate-edit__i" type="number" min="0.001" step="0.001"
                           [value]="weightInput() ?? shipment()?.actualWeight" (input)="onWeightInput($event)" />
                  </label>
                  @if (!c.perBoxCustomer) {
                    <label class="rate-edit__l">Rate/KG
                      <input class="rate-edit__i" type="number" min="0.01" step="0.01"
                             [value]="rateInput() ?? currentRatePerKg()" (input)="onRateInput($event)" />
                    </label>
                  }
                  <app-button variant="stroked" icon="calculate" [loading]="rateCalculating()"
                              [disabled]="rateInput() === null && weightInput() === null" (pressed)="calculateRate()">Calculate</app-button>
                  <app-button icon="check" [loading]="rateSaving()" [disabled]="!ratePreview()"
                              (pressed)="saveRate()">Update Weight / Rate</app-button>
                  <span class="rate-edit__h">Calculate to preview the new charges, then update.</span>
                </div>
                @if (ratePreview(); as p) {
                  @if (!isTbb()) {
                  <div class="rate-preview">
                    <div class="rate-preview__t">Preview @if (weightInput() !== null) { for {{ weightInput() | number: '1.3-3' }} kg }@if (rateInput() !== null) { at {{ rateInput() | number: '1.2-2' }}/KG } — not saved yet</div>
                    <app-charge-summary [charges]="p" />
                  </div>
                  }
                }
              }
            } @else {
              <p class="empty">No charge record.</p>
            }
          </app-card>
        </div>

        <app-shipment-history-card [shipmentId]="id" />

        <app-card title="Manifest Creation / Finalization" subtitle="Every manifest creation this shipment has travelled on">
          @if (loadingMovement()) {
            <app-loader [minHeight]="100" caption="Loading…" />
          } @else if (!movementDocs().length) {
            <p class="empty">Not on a manifest creation yet.</p>
          } @else {
            <div class="mt-wrap">
              <table class="mt">
                <thead>
                  <tr>
                    <th>Manifest Creation / Finalization No.</th><th>Status</th><th>Created</th><th>Dispatched</th>
                    <th>Received</th><th>Vehicle</th><th>Driver</th><th></th>
                  </tr>
                </thead>
                <tbody>
                  @for (d of movementDocs(); track d.manifest.id) {
                    <tr>
                      <td class="mt__strong">{{ d.manifest.manifestNumber }}</td>
                      <td><span class="tag">{{ d.manifest.status }}</span></td>
                      <td>{{ d.createdAt | date: 'dd MMM yyyy, h:mm a' }}</td>
                      <td>{{ d.dispatchedAt ? (d.dispatchedAt | date: 'dd MMM yyyy, h:mm a') : '—' }}</td>
                      <td>{{ d.receivedAt ? (d.receivedAt | date: 'dd MMM yyyy, h:mm a') : 'Pending' }}</td>
                      <td>{{ d.vehicle || '—' }}</td>
                      <td>{{ d.driver ? d.driver.name + (d.driver.mobile !== '—' ? ' · ' + d.driver.mobile : '') : '—' }}</td>
                      <td class="mt__actions">
                        <app-button variant="text" icon="print" (pressed)="printManifest(d.manifest)">Print Manifest</app-button>
                        <a class="sv__link" [routerLink]="['/movement/trip-hire-challan']" [queryParams]="{ manifestNumber: d.manifest.manifestNumber }">
                          <mat-icon>outbound</mat-icon> Manifest Finalization</a>
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        </app-card>

        <app-card title="DRS (Delivery Run Sheet)">
          @if (loadingMovement()) {
            <app-loader [minHeight]="100" caption="Loading…" />
          } @else if (drs(); as r) {
            <div class="mt-wrap">
              <table class="mt">
                <thead>
                  <tr>
                    <th>DRS No.</th><th>Status</th><th>Created</th><th>Delivered</th>
                    <th>Delivery Person</th><th>Vehicle</th><th>Received By</th><th></th>
                  </tr>
                </thead>
                <tbody>
                  <tr>
                    <td class="mt__strong">{{ r.drsNumber || '—' }}</td>
                    <td><span class="tag">{{ r.status }}</span></td>
                    <td>{{ r.assignedAt | date: 'dd MMM yyyy, h:mm a' }}</td>
                    <td>{{ r.deliveredAt ? (r.deliveredAt | date: 'dd MMM yyyy, h:mm a') : 'Pending' }}</td>
                    <td>{{ drsUser() ? drsUser()!.name + (drsUser()!.mobile !== '—' ? ' · ' + drsUser()!.mobile : '') : '—' }}</td>
                    <td>{{ drsVehicle() || '—' }}</td>
                    <td>{{ r.receiverName || '—' }}</td>
                    <td><app-button variant="text" icon="print" (pressed)="printDrs()">Print DRS</app-button></td>
                  </tr>
                </tbody>
              </table>
            </div>
          } @else {
            <p class="empty">Not out for delivery yet.</p>
          }
        </app-card>

        <div class="sv__grid2">
          <app-card title="Tickets" [subtitle]="tickets().length + ' raised for this shipment'">
            @if (loadingRelated()) {
              <app-loader [minHeight]="80" caption="Loading…" />
            } @else if (!tickets().length) {
              <p class="empty">No tickets raised for this shipment.</p>
            } @else {
              <div class="rel">
                @for (t of tickets(); track t.id) {
                  <a class="rel__row" [routerLink]="['/support/tickets', t.id]">
                    <span class="rel__title">{{ t.ticketNumber }} — {{ t.subject }}</span>
                    <span class="tag">{{ t.status }}</span>
                  </a>
                }
              </div>
            }
          </app-card>

          <app-card title="Follow-ups" [subtitle]="followUps().length + ' raised for this shipment'">
            @if (loadingRelated()) {
              <app-loader [minHeight]="80" caption="Loading…" />
            } @else if (!followUps().length) {
              <p class="empty">No follow-ups raised for this shipment.</p>
            } @else {
              <div class="rel">
                @for (f of followUps(); track f.id) {
                  <a class="rel__row" [routerLink]="['/follow-ups', f.id]">
                    <span class="rel__title">{{ f.title }}</span>
                    <span class="tag">{{ f.status }}</span>
                  </a>
                }
              </div>
            }
          </app-card>
        </div>

        @if (!loadingDetails() && isCompanyLevel() && !charge()?.chargesHidden && charge(); as c) {
          <app-card title="Booking Branch Commission" subtitle="Computed from the booking branch's own charge percentages.">
            <div class="commission">
              <div class="commission__row"><span>Commission on Basic Freight</span><strong>{{ c.commissionOnBasicFreight | number:'1.2-2' }}</strong></div>
              <div class="commission__row"><span>Branch Commission on Other Amount</span><strong>{{ c.branchCommissionOnOtherAmount | number:'1.2-2' }}</strong></div>
              <div class="commission__row"><span>Company Commission on Basic Freight</span><strong>{{ c.companyCommissionOnBasicFreight | number:'1.2-2' }}</strong></div>
              <div class="commission__row commission__row--total"><span>Total Commission</span><strong>{{ c.totalCommission | number:'1.2-2' }}</strong></div>
            </div>
          </app-card>
        }

        <div class="sv__grid">
          <app-card title="Service">
            <dl class="kv">
              <dt>Booking Branch</dt><dd>{{ branchLabel(shipment()!.bookingBranchId) }}</dd>
              <dt>Delivery Branch</dt><dd>{{ branchLabel(shipment()!.deliveryBranchId) }}</dd>
              <dt>Pincode</dt><dd>{{ shipment()!.pickupPincode }} → {{ shipment()!.deliveryPincode }}</dd>
              @if (shipment()!.status !== 'DELIVERED' && shipment()!.currentLocationId) {
                <dt>Current Stock</dt><dd>Stock at {{ branchLabel(shipment()!.currentLocationId!) }}</dd>
              }
              <dt>Service Type</dt><dd>{{ serviceTypeLabel(shipment()!.serviceTypeId) }}</dd>
              <dt>Package Type</dt><dd>{{ packageTypeLabel(shipment()!.packageTypeId) }}</dd>
              <dt>Payment Mode</dt><dd>{{ paymentModeLabel(shipment()!.paymentModeId) }}</dd>
              <dt>Shipment Type</dt><dd>{{ shipment()!.shipmentType }}</dd>
              <dt>Delivery Type</dt><dd>{{ shipment()!.deliveryType === 'DOOR' ? 'Door Delivery' : 'Office Delivery' }}</dd>
              @if (shipment()!.appointmentDelivery) {
                <dt>Appointment Delivery</dt>
                <dd>{{ shipment()!.appointmentDate }} · {{ shipment()!.appointmentTimeSlot }}</dd>
              }
              @if (shipment()!.insuranceApplicable) {
                <dt>FOV</dt><dd>Applicable (2% of Invoice Value)</dd>
              }
            </dl>
          </app-card>

          @if (shipment()!.flowType === 'MSRTC') {
            <app-shipment-bus-crossing-card [shipmentId]="shipment()!.id" [canEdit]="can().update"
              [fromBranchId]="shipment()!.bookingBranchId" [toBranchId]="shipment()!.deliveryBranchId ?? null" />
          }

          <app-card title="Weight &amp; Value">
            <dl class="kv">
              <dt>Actual Weight</dt><dd class="mono">{{ shipment()!.actualWeight | number: '1.3-3' }} kg</dd>
              <dt>Volumetric Weight</dt><dd class="mono">{{ shipment()!.volumetricWeight | number: '1.3-3' }} kg</dd>
              <dt>Chargeable Weight</dt><dd class="mono">{{ shipment()!.chargeableWeight | number: '1.3-3' }} kg</dd>
              <dt>Number of Packages</dt><dd>{{ shipment()!.numberOfPackages }}</dd>
              @if (shipment()!.declaredValue) { <dt>Declared Value</dt><dd class="mono">{{ shipment()!.declaredValue | number: '1.2-2' }}</dd> }
            </dl>
          </app-card>

          <app-card title="Items" [subtitle]="shipment()!.items.length + ' package(s)'">
            <div class="sv__items">
              @for (i of shipment()!.items; track i.id) {
                <div class="sv__item">
                  <span>{{ i.itemName }} × {{ i.quantity }}@if (i.fragile) { <span class="tag">Fragile</span> }@if (i.dangerousGoods) { <span class="tag tag--d">DG</span> }</span>
                  <span class="mono">{{ i.weight }} kg</span>
                </div>
              }
            </div>
          </app-card>

          @if (shipment()!.remarks) {
            <app-card title="Remarks"><p class="sv__remarks">{{ shipment()!.remarks }}</p></app-card>
          }

          @if (shipment()!.ewayBillRequired || shipment()!.invoiceValue || shipment()!.ewayBill) {
            <app-card title="E-Way Bill" subtitle="Part-A generated at booking, Part-B at manifest dispatch.">
              <dl class="kv">
                <dt>Required</dt><dd>{{ shipment()!.ewayBillRequired ? 'Yes' : 'No' }}</dd>
                @if (shipment()!.invoiceValue != null) {
                  <dt>Invoice Value</dt><dd class="mono">{{ shipment()!.invoiceValue | number: '1.2-2' }}</dd>
                }
                @if (shipment()!.ewayBill; as eb) {
                  <dt>Overall Status</dt>
                  <dd><span class="eway-status" [class.eway-status--failed]="eb.status === 'FAILED'"
                            [class.eway-status--done]="eb.status === 'GENERATED'">{{ eb.status }}</span></dd>
                  <dt>E-Way Bill Number</dt><dd class="mono">{{ eb.ewayBillNumber || '— not yet issued —' }}</dd>
                  <dt>Part-A</dt><dd>{{ partAStatusLabel(eb) }}</dd>
                  <dt>Part-B</dt><dd>{{ partBStatusLabel(eb) }}</dd>
                  @if (eb.validFrom || eb.validUntil) {
                    <dt>Validity</dt>
                    <dd>{{ eb.validFrom ? (eb.validFrom | date: 'mediumDate') : '—' }} – {{ eb.validUntil ? (eb.validUntil | date: 'mediumDate') : '—' }}</dd>
                  }
                  @if (eb.status === 'FAILED' && eb.lastError) {
                    <dt>Failure Reason</dt><dd class="eway-missing">{{ eb.lastError }}</dd>
                  }
                  @if (eb.documentUrl) {
                    <dt>Document</dt><dd><a [href]="eb.documentUrl" target="_blank" rel="noopener">View document</a></dd>
                  }
                } @else if (shipment()!.ewayBillRequired) {
                  <dt>E-Way Bill</dt><dd class="eway-missing">Not generated yet</dd>
                }
              </dl>
              @if (can().update && shipment()!.ewayBill; as eb) {
                <div class="eway-actions">
                  @for (a of ewayBillActions(eb); track a) {
                    <app-button variant="stroked" [loading]="ewayBillBusy()" (pressed)="runEwayBill(a, eb.id)">{{ ewayBillActionLabels[a] }}</app-button>
                  }
                  @if (eb.status !== 'CANCELLED') {
                    <app-button variant="stroked" (pressed)="ewayBillFile.click()">Upload Document</app-button>
                    <input #ewayBillFile type="file" accept=".pdf,.jpg,.jpeg,.png" hidden (change)="onEwayBillFile($event, eb.id)" />
                    @if (eb.ewayBillNumber) {
                      <select class="eway-reason" aria-label="Cancel reason" (change)="ewayCancelReason.set($any($event.target).value || null)">
                        <option value="">Cancel reason…</option>
                        @for (r of ewayCancelReasons; track r.value) { <option [value]="r.value" [selected]="ewayCancelReason() === r.value">{{ r.label }}</option> }
                      </select>
                    }
                    <app-button variant="danger" [loading]="ewayBillBusy()" [disabled]="!!eb.ewayBillNumber && !ewayCancelReason()"
                                (pressed)="cancelEwayBill(eb.id, !!eb.ewayBillNumber)">Cancel</app-button>
                  }
                </div>
              }
            </app-card>
          }

          @if (shipment()!.shipmentImageUrl) {
            <app-card title="Shipment Photo">
              <img class="sv__pod" [src]="shipment()!.shipmentImageUrl" alt="Shipment photo" />
            </app-card>
          }

          @if (shipment()!.podPhotoUrl) {
            <app-card title="Proof of Delivery" [subtitle]="shipment()!.deliveredAt ? ('Delivered ' + (shipment()!.deliveredAt | date: 'medium')) : ''">
              <img class="sv__pod" [src]="shipment()!.podPhotoUrl" alt="Proof of delivery photo" />
            </app-card>
          }

          <app-shipment-communication-card [shipmentId]="shipment()!.id" />
        </div>
      </div>
    }
  `,
  styles: [`
    .mt-wrap { overflow-x:auto; }
    .mt { width:100%; border-collapse:collapse; font:400 16px var(--font-sans); }
    .mt th { text-align:left; padding:10px 12px; font-weight:600; font-size:15px; color:var(--content-muted);
      border-bottom:1px solid var(--surface-border); white-space:nowrap; }
    .mt td { padding:12px; border-bottom:1px solid var(--surface-border); color:var(--content-fg); white-space:nowrap; }
    .mt tbody tr:last-child td { border-bottom:0; }
    .mt__strong { font-weight:600; }
    .mt__actions { display:flex; align-items:center; gap:8px; white-space:nowrap; }
    .mt .tag { margin-left:0; background:var(--brand-100); color:var(--brand-700); }
    .sv { display:flex; flex-direction:column; gap:16px; }
    .sv__actions { display:flex; align-items:center; gap:16px; flex-wrap:wrap; }
    .sv__link { display:inline-flex; align-items:center; gap:6px; font:600 16px var(--font-sans); color:var(--content-fg);
      text-decoration:none; padding:8px 4px; }
    .sv__link:hover { color:var(--brand-600); }
    .sv__link mat-icon { font-size:21px; width:18px; height:18px; }
    .sv__spacer { flex:1; }
    .sv__grid2 { display:grid; grid-template-columns:1.3fr 1fr; gap:16px; align-items:start; }
    .tl { display:flex; flex-direction:column; }
    .tl__row { display:flex; gap:14px; align-items:flex-start; padding:10px 4px; position:relative; }
    .tl__row:not(:last-child)::before { content:''; position:absolute; left:19px; top:40px; bottom:-2px; width:2px; background:var(--surface-border); }
    .tl__icon { width:38px; height:38px; border-radius:50%; background:var(--surface-muted); color:var(--content-muted); display:grid; place-items:center; flex:0 0 auto; z-index:1; }
    .tl__row--done .tl__icon { background:var(--brand-50); color:var(--brand-600); }
    .tl__body { display:flex; flex-direction:column; gap:2px; padding-top:6px; }
    .tl__body strong { font:600 17px var(--font-sans); color:var(--content-fg); }
    .tl__row:not(.tl__row--done) .tl__body strong { color:var(--content-muted); }
    .tl__pending { font-style:italic; }
    .tl__print { margin-left:auto; align-self:center; }
    .sv__grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:16px; }
    .sv__grid app-card:nth-child(3) { grid-column:1 / -1; }
    .kv { display:grid; grid-template-columns:160px 1fr; gap:10px 16px; margin:0; }
    .kv dt { font:500 16px var(--font-sans); color:var(--content-muted); }
    .kv dd { font:600 17px var(--font-sans); color:var(--content-fg); margin:0; }
    .mono { font-family:var(--font-mono, ui-monospace); }
    .sv__items { display:flex; flex-direction:column; gap:6px; }
    .sv__item { display:flex; justify-content:space-between; font:400 16px var(--font-sans); color:var(--content-fg);
      padding:6px 0; border-bottom:1px solid var(--surface-border); }
    .tag { font:600 13px var(--font-sans); padding:2px 6px; border-radius:6px; background:var(--warning-bg); color:var(--warning); margin-left:6px; }
    .tag--d { background:var(--danger-bg); color:var(--danger); }
    .rate-edit { display:flex; align-items:flex-end; gap:12px; flex-wrap:wrap; margin-top:16px; padding-top:16px; border-top:1px solid var(--border, #e5e7eb); }
    .rate-edit__l { display:flex; flex-direction:column; gap:4px; font:500 15px var(--font-sans); color:var(--content-fg); }
    .rate-edit__i { width:120px; padding:8px 10px; font:400 17px var(--font-sans); border:1px solid var(--border, #d1d5db); border-radius:6px; background:transparent; color:inherit; }
    .pm-flag { display:flex; align-items:center; gap:12px; padding:12px 16px; border-radius:10px; border:1px solid var(--warning, #f59e0b); background:var(--warning-bg, #fef3c7); color:var(--warning-fg, #92400e); }
    .booked-at { display:flex; align-items:center; flex-wrap:wrap; gap:10px; font:400 15px var(--font-sans); }
    .booked-at__label { color:var(--text-muted, #64748b); }
    .booked-at strong { font-weight:600; }
    .booked-at__choice { display:inline-flex; border:1px solid var(--border, #cbd5e1); border-radius:8px; overflow:hidden; }
    .booked-at__choice button { border:0; background:transparent; padding:6px 14px; font:500 14px var(--font-sans); cursor:pointer; color:inherit; }
    .booked-at__choice button + button { border-left:1px solid var(--border, #cbd5e1); }
    .booked-at__choice button.active { background:var(--primary, #1d4ed8); color:#fff; cursor:default; }
    .booked-at__choice button:disabled { opacity:.6; cursor:default; }
    .booked-at__hint { color:var(--text-muted, #64748b); font-size:13px; }
    .pm-flag mat-icon { flex:none; }
    .pm-flag div { display:flex; flex-direction:column; gap:2px; font:400 16px var(--font-sans); }
    .pm-flag strong { font-weight:600; }
    .pm-edit { display:flex; align-items:center; gap:12px; flex-wrap:wrap; margin-top:16px; padding-top:16px; border-top:1px solid var(--border, #e5e7eb); }
    .pm-edit__l { font:400 17px var(--font-sans); }
    .rate-preview { margin-top:12px; padding:12px; border:1px dashed var(--border, #d1d5db); border-radius:8px; }
    .rate-preview__t { font:600 15px var(--font-sans); margin-bottom:8px; opacity:.8; }
    .rate-edit__h { font:400 15px var(--font-sans); opacity:.7; }
    .sv__remarks { margin:0; font:400 17px var(--font-sans); color:var(--content-fg); }
    .sv__pod { display:block; max-width:100%; max-height:360px; border-radius:var(--r-field); border:1px solid var(--surface-border); }
    .empty { font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:24px; }
    .commission { display:flex; flex-direction:column; gap:10px; }
    .commission__row { display:flex; align-items:center; justify-content:space-between; font:400 17px var(--font-sans); color:var(--content-fg); }
    .commission__row strong { font-weight:600; }
    .commission__row--total { border-top:1px solid var(--surface-border); padding-top:10px; margin-top:2px; }
    .commission__row--total strong { color:var(--brand-600); }
    .eway-missing { color:var(--danger); }
    .eway-actions { display:flex; gap:10px; margin-top:14px; flex-wrap:wrap; }
    .eway-reason { height:38px; padding:0 10px; border:1px solid var(--surface-border); border-radius:8px; background:var(--surface); color:var(--content-fg); }
    .eway-status { font:600 15px var(--font-sans); letter-spacing:.02em; }
    .eway-status--done { color:var(--brand-600); }
    .eway-status--failed { color:var(--danger); }
    .rel { display:flex; flex-direction:column; gap:2px; }
    .rel__row { display:flex; align-items:center; justify-content:space-between; gap:10px; padding:8px 4px;
      border-bottom:1px solid var(--surface-border); text-decoration:none; color:var(--content-fg); }
    .rel__row:last-child { border-bottom:0; }
    .rel__row:hover .rel__title { color:var(--brand-600); }
    .rel__title { font:500 16px var(--font-sans); }
    @media (max-width:860px){ .sv__grid { grid-template-columns:minmax(0,1fr); } .sv__grid app-card:nth-child(3) { grid-column:auto; } .sv__grid2 { grid-template-columns:minmax(0,1fr); } }
  `]
})
export class ShipmentView implements OnInit {
  private readonly service = inject(ShipmentService);
  private readonly ewayBillService = inject(EwayBillService);
  private readonly ewayBillFlows = inject(EwayBillActionsService);
  private readonly ticketService = inject(TicketService);
  private readonly followUpService = inject(FollowUpService);
  private readonly manifestService = inject(ManifestService);
  private readonly vehicleService = inject(VehicleService);
  private readonly movementService = inject(ShipmentMovementService);
  private readonly auth = inject(AuthService);
  private readonly masters = inject(MasterDataService);
  private readonly companyProfile = inject(CompanyProfileService);
  private readonly printData = inject(ShipmentPrintDataService);
  private readonly breadcrumb = inject(BreadcrumbService);
  private readonly notify = inject(NotificationService);
  private readonly perms = inject(PermissionService);
  private readonly confirmDialog = inject(DialogService);
  private readonly matDialog = inject(MatDialog);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  readonly loading = signal(true);
  readonly shipment = signal<ShipmentResponse | null>(null);
  readonly loadingDetails = signal(true);
  readonly steps = signal<TimelineStep[]>([]);
  /** Reloaded with the details after an action here, so its line appears straight away. */
  private readonly historyCard = viewChild(ShipmentHistoryCard);
  readonly charge = signal<ShipmentCharge | null>(null);
  readonly ewayBillBusy = signal(false);
  protected readonly ewayBillActionLabels = EWAY_BILL_ACTION_LABELS;
  /** Picked before cancelling a bill that has an E-Way Bill number. */
  protected readonly ewayCancelReason = signal<EwayBillCancelReason | null>(null);
  protected readonly ewayCancelReasons = EWAY_BILL_CANCEL_REASONS;

  readonly loadingRelated = signal(true);
  readonly tickets = signal<Ticket[]>([]);
  readonly followUps = signal<FollowUp[]>([]);

  readonly loadingMovement = signal(false);
  readonly movementDocs = signal<MovementDoc[]>([]);
  readonly drs = signal<ShipmentDrs | null>(null);
  readonly drsUser = signal<{ name: string; mobile: string } | null>(null);
  readonly drsVehicle = signal<string | null>(null);
  private readonly docPrint = inject(ShipmentDocPrintService);

  private readonly branchOptions = signal<SelectOption[]>([]);
  private readonly serviceTypeOptions = signal<SelectOption[]>([]);
  private readonly packageTypeOptions = signal<SelectOption[]>([]);
  private readonly paymentModeOptions = signal<SelectOption[]>([]);

  private readonly notDelivered = inject(NotDeliveredService);
  /** Same gate the server puts on a failed delivery (and on Deliver). */
  readonly canNotDeliver = computed(() => canMarkNotDelivered(this.perms));

  readonly can = computed(() => ({
    update: this.perms.can('shipment-search', 'UPDATE', { roles: WRITERS, permissions: ['SHIPMENT_UPDATE'] }),
    cancel: this.perms.can('shipment-search', 'DELETE', { roles: WRITERS, permissions: ['SHIPMENT_DELETE'] })
  }));
  protected readonly rateNotSetLabel = RATE_NOT_SET_LABEL;
  protected readonly atCustomerLabel = AT_CUSTOMER_LABEL;
  protected readonly awaitingPickup = isAwaitingPickup;
  readonly cancellable = computed(() => !!this.shipment() && CANCELLABLE_STATUSES.includes(this.shipment()!.status));
  /** Commission is a company-level figure — hidden for branch-level roles tracking
   *  someone else's shipment (BRANCH_MANAGER, BOOKING_OPERATOR, etc). */
  readonly rateInput = signal<number | null>(null);
  readonly rateSaving = signal(false);
  readonly rateCalculating = signal(false);
  /** Charges recalculated for the typed Rate/KG; cleared whenever the input changes. */
  readonly ratePreview = signal<ShipmentCharge | null>(null);
  readonly weightInput = signal<number | null>(null);
  /** Admin-only, any status but CANCELLED — the backend enforces it, this just hides the control. */
  readonly canEditRate = computed(() =>
    this.auth.hasAnyRole([AppRole.COMPANY_ADMIN]) && !!this.shipment() && this.shipment()?.status !== 'CANCELLED');
  readonly currentRatePerKg = computed(() => {
    const c = this.charge(); const w = this.shipment()?.chargeableWeight;
    return c && w ? Math.round((c.freight / w) * 100) / 100 : 0;
  });

  protected onRateInput(e: Event): void {
    const v = Number((e.target as HTMLInputElement).value);
    this.rateInput.set(Number.isFinite(v) && v > 0 ? v : null);
    this.ratePreview.set(null);
  }

  protected onWeightInput(e: Event): void {
    const v = Number((e.target as HTMLInputElement).value);
    this.weightInput.set(Number.isFinite(v) && v > 0 ? v : null);
    this.ratePreview.set(null);
  }

  protected calculateRate(): void {
    const s = this.shipment(); const rate = this.rateInput(); const weight = this.weightInput();
    if (!s || (rate === null && weight === null)) return;
    this.rateCalculating.set(true);
    this.service.previewRatePerKg(s.id, rate, weight).subscribe({
      next: (c) => { this.rateCalculating.set(false); this.ratePreview.set(c); },
      error: (e) => { this.rateCalculating.set(false); this.notify.error(e?.error?.message ?? 'Could not calculate.'); }
    });
  }

  protected saveRate(): void {
    const s = this.shipment(); const rate = this.rateInput(); const weight = this.weightInput();
    if (!s || (rate === null && weight === null)) return;
    this.rateSaving.set(true);
    this.service.updateRatePerKg(s.id, s.version, rate, weight).subscribe({
      next: () => { this.rateSaving.set(false); this.rateInput.set(null); this.weightInput.set(null); this.ratePreview.set(null); this.notify.success('Shipment weight / rate updated.'); this.load(); },
      error: (e) => { this.rateSaving.set(false); this.notify.error(e?.error?.message ?? 'Could not update Rate/KG.'); }
    });
  }

  // ---------------------------------------------------------------- Booked at (Hub / Customer)
  protected readonly bookedAtOptions = BOOKED_AT_OPTIONS;
  readonly bookedAtSaving = signal(false);
  /** Set once the branch directory says the booking branch is a hub. */
  private readonly bookingIsHub = signal(false);
  readonly currentBookedAt = computed<BookedAt>(() => this.shipment()?.bookedAt ?? 'HUB');
  /** Same conditions as the edit screen's field, plus who may change it: shipment editors and the
   *  booking branch/hub's own staff (the server checks both again). */
  readonly bookedAtChangeable = computed(() => {
    const s = this.shipment();
    if (!s || !canChangeBookedAt(s) || s.flowType === 'MSRTC' || !this.bookingIsHub()) return false;
    const me = this.auth.user();
    const own = me?.branchId ?? me?.hubId ?? null;
    return this.can().update || this.isCompanyLevel() || (!!own && own === s.bookingBranchId);
  });

  private loadBookingBranchType(s: ShipmentResponse): void {
    this.bookingIsHub.set(false);
    if (!canChangeBookedAt(s) || s.flowType === 'MSRTC') return;
    this.masters.branchDirectory().pipe(catchError(() => of([])))
      .subscribe((list) => this.bookingIsHub.set(list.find((b) => b.id === s.bookingBranchId)?.branchType === 'HUB'));
  }

  protected changeBookedAt(target: BookedAt): void {
    const s = this.shipment();
    if (!s || this.bookedAtSaving() || target === this.currentBookedAt()) return;
    const label = target === 'CUSTOMER' ? 'Customer' : 'Hub';
    const message = `Change Booked at to ${label}?`;
    this.confirmDialog.confirm({ title: 'Change Booked at', message, confirmLabel: `Change to ${label}` }).subscribe((ok) => {
      if (!ok) return;
      this.bookedAtSaving.set(true);
      this.service.changeBookedAt(s.id, target, s.version).subscribe({
        next: () => {
          this.bookedAtSaving.set(false);
          this.notify.success(`Booked at changed to ${label}.`);
          this.load();
        },
        error: (e) => {
          this.bookedAtSaving.set(false);
          this.notify.error(e?.error?.message ?? 'Could not change Booked at.');
          // Fresh copy (and version) for the next try, e.g. after a 409.
          this.load();
        }
      });
    });
  }

  readonly isCompanyLevel = computed(() => this.auth.hasAnyRole([AppRole.COMPANY_ADMIN]));

  /** Edit button: BOOKED for anyone with edit rights, later statuses for a company admin. */
  protected canEdit(status: string): boolean { return canEditShipment(status, this.isCompanyLevel()); }

  /** Admin-side PAID / TO_PAY switch state (null for branch users — the backend refuses them). */
  readonly paymentMode = signal<PaymentModeChange | null>(null);
  readonly paymentModeSaving = signal(false);

  private loadPaymentMode(): void {
    if (!this.isCompanyLevel()) { this.paymentMode.set(null); return; }
    this.service.paymentModeChange(this.id).pipe(catchError(() => of(null)))
      .subscribe((pm) => this.paymentMode.set(pm));
  }

  protected changePaymentMode(pm: PaymentModeChange, target: PaymentModeTarget): void {
    const s = this.shipment();
    if (!s) return;
    const money = (n: number) => `₹${n.toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
    if (target.direction === 'DEBIT' && !target.sufficientBalance) {
      this.notify.error(`Insufficient wallet balance: available ${money(pm.walletBalance)}, required ${money(target.walletAmount)}.`);
      return;
    }
    const base = target.direction === 'DEBIT'
      ? `${money(target.walletAmount)} will be debited from the booking branch wallet (available ${money(pm.walletBalance)}).`
      : target.walletAmount > 0 ? `${money(target.walletAmount)} will be credited back to the booking branch wallet.` : '';
    const message = `${base} Any TO_PAY / COD amount already due at the delivery branch is adjusted too. `
      + `Change ${pm.currentModeName} → ${target.name}?`;
    this.confirmDialog.confirm({
      title: `Change to ${target.name}`, message, confirmLabel: `Change to ${target.name}`
    }).subscribe((ok) => {
      if (!ok) return;
      this.paymentModeSaving.set(true);
      this.service.changePaymentMode(s.id, s.version, target.id).subscribe({
        next: () => {
          this.paymentModeSaving.set(false);
          this.notify.success(`Payment mode changed to ${target.name}.`);
          this.load();
        },
        error: (e) => {
          this.paymentModeSaving.set(false);
          this.notify.error(e?.error?.message ?? 'Could not change the payment mode.');
        }
      });
    });
  }

  id = '';

  /** `?labels=1` (from the Track page's Print Labels): open the labels dialog once the shipment
   *  and the three masters the label text needs (branch/service/payment names) have all arrived. */
  private wantLabels = false;
  /** `?labels=mobile` (Track page's Thermal Label Print): open the dialog on the 2x3in size. */
  private wantMobileLabels = false;
  /** `?copy=1` (Track page's Shipment Copy): same wait, plus the charge record. */
  private wantCopy = false;
  private labelsWaiting = 4;
  private labelsPartReady(): void {
    if (!(this.wantLabels || this.wantCopy)) return;
    if (--this.labelsWaiting === 0 && this.shipment()) {
      // Drop the query param so a refresh / Back doesn't reprint.
      if (this.wantLabels) {
        this.wantLabels = false;
        this.router.navigate([], { queryParams: { labels: null }, queryParamsHandling: 'merge', replaceUrl: true });
        const mobile = this.wantMobileLabels;
        this.wantMobileLabels = false;
        this.printLabels(mobile ? 'mobile' : undefined);
      } else {
        this.wantCopy = false;
        this.router.navigate([], { queryParams: { copy: null }, queryParamsHandling: 'merge', replaceUrl: true });
        const c = this.charge();
        if (c) this.printCopy(c);
      }
    }
  }

  /** `?print=drs` / `?print=manifest` (Track page's Print DRS / Print Manifest): print once the
   *  manifest legs and DRS have loaded. */
  private wantPrint: 'drs' | 'manifest' | null = null;
  private runPendingPrint(): void {
    const want = this.wantPrint;
    if (!want) return;
    this.wantPrint = null;
    // Drop the query param so a refresh / Back doesn't reprint.
    this.router.navigate([], { queryParams: { print: null }, queryParamsHandling: 'merge', replaceUrl: true });
    if (want === 'drs') this.printDrs(); else this.printManifest();
  }

  /** This shipment's DRS run — every shipment on it, as DRS Report reprints it. */
  printDrs(): void {
    const r = this.drs();
    if (!r) { this.notify.error('Not on a DRS yet.'); return; }
    this.docPrint.printDrs(r, this.drsUser()?.name ?? r.deliveryPersonName ?? '—');
  }

  /** One manifest leg's sheet (as Manifest Creation prints it); no leg given = the latest one. */
  printManifest(m?: Manifest): void {
    const leg = m ?? [...this.movementDocs()]
      .sort((a, b) => (a.createdAt ?? '').localeCompare(b.createdAt ?? '')).at(-1)?.manifest;
    if (!leg) { this.notify.error('Not on a manifest yet.'); return; }
    this.docPrint.printManifest(leg);
  }

  ngOnInit(): void {
    this.id = this.route.snapshot.paramMap.get('id') ?? '';
    const printParam = this.route.snapshot.queryParamMap.get('print');
    this.wantPrint = printParam === 'drs' || printParam === 'manifest' ? printParam : null;
    const labelsParam = this.route.snapshot.queryParamMap.get('labels');
    this.wantLabels = labelsParam === '1' || labelsParam === 'mobile';
    this.wantMobileLabels = labelsParam === 'mobile';
    this.wantCopy = this.route.snapshot.queryParamMap.get('copy') === '1';
    if (this.wantCopy) this.labelsWaiting = 5;
    // A failed master still counts as "arrived" so the dialog opens (names fall back) instead of silently never opening.
    this.masters.options('branches').subscribe({ next: (o) => { this.branchOptions.set(o); this.labelsPartReady(); }, error: () => this.labelsPartReady() });
    this.masters.options('service-types').subscribe({ next: (o) => { this.serviceTypeOptions.set(o); this.labelsPartReady(); }, error: () => this.labelsPartReady() });
    this.masters.options('package-types').subscribe((o) => this.packageTypeOptions.set(o));
    this.masters.options('payment-modes').subscribe({ next: (o) => { this.paymentModeOptions.set(o); this.labelsPartReady(); }, error: () => this.labelsPartReady() });
    this.load();
  }

  private load(): void {
    this.loading.set(true);
    this.service.get(this.id).subscribe({
      next: (s) => {
        this.shipment.set(s);
        this.breadcrumb.set([{ label: 'Shipments', route: '/shipments' }, { label: s.shipmentNumber }]);
        this.loading.set(false);
        this.loadDetails();
        this.loadPaymentMode();
        this.loadRelated();
        this.loadMovement(s.manifestId ?? null);
        this.loadBookingBranchType(s);
        this.labelsPartReady();
      },
      error: () => { this.shipment.set(null); this.loading.set(false); this.wantLabels = false; this.wantPrint = null; }
    });
  }

  private loadDetails(): void {
    this.loadingDetails.set(true);
    this.historyCard()?.load();
    forkJoin({
      steps: this.service.timeline(this.id),
      charge: this.service.charges(this.id).pipe(catchError(() => of(null)))
    }).subscribe({
      next: ({ steps, charge }) => {
        this.steps.set(steps);
        this.charge.set(charge);
        this.loadingDetails.set(false);
        if (this.wantCopy) this.labelsPartReady();
      },
      error: () => { this.loadingDetails.set(false); this.wantCopy = false; }
    });
  }

  /** Tickets/follow-ups already raised against this shipment — the create links in
   *  the actions bar only cover raising a new one. */
  private loadRelated(): void {
    this.loadingRelated.set(true);
    forkJoin({
      tickets: this.ticketService.search({ page: 0, size: 5, sort: 'createdAt,desc', relatedShipmentId: this.id })
        .pipe(catchError(() => of(emptyPage<Ticket>()))),
      followUps: this.followUpService.search({ page: 0, size: 5, sort: 'dueDate,desc', shipment: this.id })
        .pipe(catchError(() => of(emptyPage<FollowUp>())))
    }).subscribe(({ tickets, followUps }) => {
      this.tickets.set(tickets.content);
      this.followUps.set(followUps.content);
      this.loadingRelated.set(false);
    });
  }

  /** Manifest Creation / Finalization history (every manifest named in the status log, plus the
   *  current one) and the DRS row. A Manifest Creation and its Manifest Finalization are the same `Manifest`. */
  private loadMovement(currentManifestId: string | null): void {
    this.loadingMovement.set(true);
    forkJoin({
      history: this.service.history(this.id).pipe(catchError(() => of([] as ShipmentStatusHistoryEntry[]))),
      drs: this.service.deliveryRun(this.id).pipe(catchError(() => of(null))),
      dir: this.movementService.userDirectory().pipe(catchError(() => of(new Map<string, { name: string; mobile: string }>())))
    }).subscribe(({ history, drs, dir }) => {
      const ids: string[] = [];
      for (const h of history) if (h.manifestId && !ids.includes(h.manifestId)) ids.push(h.manifestId);
      if (currentManifestId && !ids.includes(currentManifestId)) ids.push(currentManifestId);

      const vehicleIds = new Set<string>();
      if (drs?.vehicleId) vehicleIds.add(drs.vehicleId);
      this.drs.set(drs);
      this.drsUser.set(!drs ? null : drs.deliveryPersonName
        ? { name: drs.deliveryPersonName, mobile: drs.deliveryPersonMobile || '—' }
        : drs.deliveryUserId ? dir.get(drs.deliveryUserId) ?? null : null);

      const manifests$ = ids.length
        ? forkJoin(ids.map((id) => this.manifestService.get(id).pipe(catchError(() => of(null)))))
        : of([] as (Manifest | null)[]);
      manifests$.subscribe((list) => {
        const manifests = list.filter((m): m is Manifest => !!m);
        manifests.forEach((m) => m.vehicleId && vehicleIds.add(m.vehicleId));
        const vehicles$ = vehicleIds.size
          ? forkJoin([...vehicleIds].map((vid) => this.vehicleService.get(vid)
              .pipe(map((v) => [vid, v.vehicleNumber] as const), catchError(() => of([vid, null] as const)))))
          : of([] as (readonly [string, string | null])[]);
        vehicles$.subscribe((pairs) => {
          const vNames = new Map(pairs);
          const at = (m: Manifest, status: string, last = false): string | null => {
            const rows = history.filter((h) => h.manifestId === m.id && h.status === status);
            return rows.length ? rows[last ? rows.length - 1 : 0].changedAt : null;
          };
          // A hub receive writes READY_FOR_MANIFEST with no manifest id (the shipment is
          // detached from the sheet), so match it as the first such row after dispatch.
          const hubReceivedAt = (m: Manifest): string | null => {
            const dispatched = at(m, 'DISPATCHED');
            // A manifest cancelled on the road was received nowhere; its shipments' way back is no receive.
            if (!dispatched || m.status === 'CANCELLED') return null;
            const row = history
              .filter((h) => h.status === 'READY_FOR_MANIFEST' && h.previousStatus === 'DISPATCHED' && h.changedAt >= dispatched)
              .sort((a, b) => a.changedAt.localeCompare(b.changedAt))[0];
            return row ? row.changedAt : null;
          };
          this.movementDocs.set(manifests.map((m) => ({
            manifest: m,
            createdAt: at(m, 'MANIFEST_CREATED') ?? m.createdAt ?? null,
            dispatchedAt: at(m, 'DISPATCHED') ?? m.departureTime ?? m.dispatchedAt ?? null,
            receivedAt: at(m, 'IN_SCAN', true) ?? hubReceivedAt(m),
            vehicle: m.vehicleId ? vNames.get(m.vehicleId) ?? null : null,
            driver: m.driverName ? { name: m.driverName, mobile: m.driverMobile || '—' } : m.driverUserId ? dir.get(m.driverUserId) ?? null : null
          })));
          this.drsVehicle.set(drs?.vehicleId ? vNames.get(drs.vehicleId) ?? null : null);
          this.loadingMovement.set(false);
          this.runPendingPrint();
        });
      });
    });
  }

  timelineIcon(status: string): string { return TIMELINE_ICONS[status] ?? 'circle'; }

  /** Empty, not the raw id, until the branch list arrives or when the branch is inactive. */
  bookingBranchName(): string { return this.branchOptions().find((o) => o.value === this.shipment()?.bookingBranchId)?.label ?? ''; }
  branchLabel(id: string | null | undefined): string { return this.branchOptions().find((o) => o.value === id)?.label ?? id ?? '—'; }
  serviceTypeLabel(id: string): string { return this.serviceTypeOptions().find((o) => o.value === id)?.label ?? id; }
  packageTypeLabel(id: string | null | undefined): string { return this.packageTypeOptions().find((o) => o.value === id)?.label ?? id ?? '—'; }
  isTbb(): boolean {
    const s = this.shipment();
    // The server's flag covers a credit mode whose name does not say TBB (only Company Admin sees its money).
    return !!s && (isTbbLabel(this.paymentModeLabel(s.paymentModeId)) || !!this.charge()?.chargesHidden);
  }
  paymentModeLabel(id: string): string { return this.paymentModeOptions().find((o) => o.value === id)?.label ?? id; }

  /** "Not delivered" while the parcel is out on a DRS: records the failed attempt, then reloads
   *  so the status, timeline and history show where it went (next DRS, or RTO). */
  markNotDelivered(): void {
    const s = this.shipment();
    if (!s) return;
    this.notDelivered.open({ shipmentId: s.id, shipmentNumber: s.shipmentNumber }, (id) => this.branchOptions().find((o) => o.value === id)?.label)
      .subscribe((attempt) => { if (attempt) this.load(); });
  }

  edit(): void { this.router.navigate(['/shipments', this.id, 'edit']); }

  private buildPrintData(c: ShipmentCharge) {
    return this.printData.build(this.shipment()!, c);
  }

  /** One label per package (`numberOfPackages`), all under this shipment's single AWB. */
  printLabels(initialSize?: LabelSize): void {
    const s = this.shipment()!;
    this.companyProfile.get().pipe(catchError(() => of(null))).subscribe((company) => {
      const data: ShipmentLabelData & { initialSize?: LabelSize } = {
        companyName: company?.companyName ?? this.auth.companyName() ?? 'Courier SaaS',
        companyLogo: company?.logo ?? this.auth.companyLogo(),
        trackingNumber: s.trackingNumber, shipmentNumber: s.shipmentNumber,
        bookingDate: s.bookingDate,
        bookingBranchLabel: this.branchLabel(s.bookingBranchId),
        destinationLabel: s.toCity || (s.deliveryBranchId ? this.branchLabel(s.deliveryBranchId) : '—'),
        destinationDistrict: s.toDistrict ?? null,
        destinationPincode: s.deliveryPincode || null,
        senderName: s.senderName,
        receiverName: s.receiverName, receiverContact: s.receiverContact, receiverAddress: s.receiverAddress,
        weight: s.chargeableWeight,
        paymentModeLabel: this.paymentModeLabel(s.paymentModeId),
        serviceTypeLabel: this.serviceTypeLabel(s.serviceTypeId),
        routing: s.fromCity && s.toCity ? `${s.fromCity} → ${s.toCity}` : null,
        numberOfPackages: Math.max(1, s.numberOfPackages || 1),
        initialSize
      };
      this.matDialog.open(ShipmentLabelsDialog, { data, width: '860px', maxWidth: '95vw', autoFocus: false, panelClass: 'app-dialog' });
    });
  }

  printCopy(c: ShipmentCharge): void {
    this.buildPrintData(c).subscribe((data) => printShipmentCopies([data]));
  }


  // ------------------------------------------------------------------- E-Way Bill

  /** Part-A is done once a provider-issued number exists — independent of the current
   *  `status`, so a row FAILED at Part-B still shows Part-A as generated. Mirrors
   *  backend `EwayBill.partAGenerated()`. */
  protected partAStatusLabel(eb: ShipmentEwayBillInfo): string {
    if (eb.ewayBillNumber) return 'Generated';
    if (eb.status === 'FAILED') return 'Failed';
    if (eb.status === 'CANCELLED') return 'Cancelled';
    return 'Pending';
  }

  protected partBStatusLabel(eb: ShipmentEwayBillInfo): string {
    if (eb.status === 'GENERATED') return 'Generated';
    if (eb.status === 'CANCELLED') return 'Cancelled';
    if (eb.status === 'EXPIRED') return 'Expired';
    if (!eb.ewayBillNumber) return 'Awaiting Part-A';
    if (eb.status === 'FAILED') return 'Failed';
    return 'Awaiting vehicle assignment';
  }

  /** Cancel has its own control beside these, with its reason. */
  protected ewayBillActions(eb: ShipmentEwayBillInfo): EwayBillAction[] {
    return actionsFor({ ...eb, shipmentStatus: this.shipment()!.status }).filter((a) => a !== 'CANCEL');
  }

  protected runEwayBill(action: EwayBillAction, id: string): void {
    this.follow(this.ewayBillFlows.run(action, id));
  }

  private follow(flow: Observable<boolean>): void {
    this.ewayBillBusy.set(true);
    flow.subscribe({
      next: (changed) => { if (changed) this.load(); },
      complete: () => this.ewayBillBusy.set(false),
      error: () => this.ewayBillBusy.set(false)
    });
  }

  onEwayBillFile(event: Event, ewayBillId: string): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) return;
    this.ewayBillBusy.set(true);
    this.ewayBillService.upload(ewayBillId, file).subscribe({
      next: () => { this.ewayBillBusy.set(false); this.notify.success('E-Way Bill document uploaded.'); this.load(); },
      error: (e) => { this.ewayBillBusy.set(false); this.notify.error(e?.error?.message ?? 'Could not upload the document.'); }
    });
  }

  cancelEwayBill(id: string, issued = false): void {
    const reasonCode = issued ? this.ewayCancelReason() : null;
    const needsRemarks = reasonCode === 'OTHERS';
    this.confirmDialog.prompt({
      title: 'Cancel E-Way Bill',
      message: issued
        ? 'This E-Way Bill will be cancelled on the E-Way Bill system too, and cannot be edited, validated or documented again.'
        : 'This E-Way Bill will be cancelled and cannot be edited, validated or documented again.',
      label: needsRemarks ? 'Why (required for Others)' : 'Remarks (optional)', placeholder: 'Amended, reissued…',
      confirmLabel: 'Cancel E-Way Bill', danger: true
    }).subscribe((reason) => {
      if (reason === undefined) return;
      if (needsRemarks && !reason) { this.notify.error('Say why when the cancel reason is Others.'); return; }
      this.follow(this.ewayBillFlows.cancel(id, reason, reasonCode));
    });
  }

  cancel(): void {
    this.confirmDialog.prompt({
      title: 'Cancel shipment',
      message: `"${this.shipment()!.shipmentNumber}" will be cancelled. This cannot be undone once it has left the branch.`,
      label: 'Reason', placeholder: 'Booked in error, customer request…',
      confirmLabel: 'Cancel Shipment', danger: true
    }).subscribe((reason) => {
      if (!reason) return;
      this.service.cancel(this.id, reason).subscribe({
        next: () => { this.notify.success('Shipment cancelled.'); this.load(); },
        error: (e) => this.notify.error(e?.error?.message ?? 'Could not cancel the shipment.')
      });
    });
  }
}
