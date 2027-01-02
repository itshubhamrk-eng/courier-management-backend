import { MobileInputDirective } from '@shared/directives/mobile-input.directive';
import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, signal, untracked } from '@angular/core';
import { isTbbLabel } from '@core/utils/tbb.util';
import { MatIconModule } from '@angular/material/icon';
import { DatePipe, DecimalPipe } from '@angular/common';
import { ReactiveFormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ActAsBranch } from '@shared/components/act-as-branch/act-as-branch';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { UiSelect } from '@shared/components/ui-select/ui-select';
import { UiAutocomplete } from '@shared/components/ui-autocomplete/ui-autocomplete';
import { UiButton } from '@shared/components/ui-button/ui-button';
import { ItemEntryGrid } from './components/item-entry-grid';
import { ChargeSummary } from './components/charge-summary';
import { ShipmentCreate } from './shipment-create';
import { BookOnBehalf } from '@shared/components/book-on-behalf/book-on-behalf';
import { PermissionService } from '@core/auth/permission.service';
import { AppRole } from '@core/models/role.model';

/**
 * Consignment Booking: the company's head-office booking screen (route data `businessBooking`).
 * With a TBB customer picked, Mode of Booking defaults to TBB/CREDIT and freight comes from the
 * customer's zone rate; with none, the desk picks PAID / TOPAY / COD and types the Rate / KG.
 * Laid out like the old
 * software's "Add New Consignment" page (one long form: General Information, Consignment
 * Information, From / To, Items beside a Charges Summary, Invoice & Instructions, then Save /
 * Discard).
 *
 * It is a second layout over {@link ShipmentCreate}, not a second booking flow: the form,
 * pricing, checks and save all come from that class, so the two screens can never price or
 * validate a booking differently. Only the template and styles are its own. The booking branch
 * is the inline "Branch" field (an admin's act-as branch), as in the old screen.
 */
/** Walk-in rows typed on the Charges Summary, in the old screen's order. */
const WALK_IN_LINES = ['Docket Ch.', 'Mathadi Ch.', 'Packaging Ch.'];
/** A TBB customer's FOV row label (shown on the FOV row, not with the rows above). */
const FOV_LINE = 'FOV';

@Component({
  selector: 'app-consignment-booking',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe, ReactiveFormsModule, ActAsBranch, MatIconModule, UiSelect, UiAutocomplete, UiButton, ItemEntryGrid, ChargeSummary, MobileInputDirective, BookOnBehalf],
  template: `
    <div class="page">
    <header class="page__head">
      <div><h1 class="text-h1">Consignment Booking</h1><p class="text-caption">Add a new consignment with full sender, receiver and charge details.</p></div>
    </header>
    <div class="cb">

      <!-- General Information -->
      <section class="sec">
        <h2 class="sec__h">General Information</h2>
        <div class="row row--gen">
          <label class="f"><span class="f__l">Consignment No:</span>
            <input class="f__i" [formControl]="c('manualShipmentNumber')" placeholder="Auto" maxlength="30" /></label>
          <div class="f f--branch"><app-act-as-branch label="Branch:" /></div>
          <label class="f"><span class="f__l">Date:</span>
            <input class="f__i" type="date" [formControl]="c('bookingDate')" [max]="maxBookingDate" /></label>
          <div class="f">
            <app-select [control]="c('serviceTypeId')" label="Service Type:" [options]="serviceTypeOptions()" placeholder="Select" />
            @if (expectedDeliveryPreview(); as edp) { <p class="hint">Expected delivery: {{ edp | date: 'mediumDate' }}</p> }
          </div>
        </div>
        @if (!myBranchIdPresent()) {
          <p class="err">{{ acting.canAct() ? 'Choose the Branch to book from.' : 'Your account has no branch assigned — ask an admin before booking.' }}</p>
        }
      </section>

      <!-- Consignment Information -->
      <section class="sec">
        <h2 class="sec__h">Consignment Information</h2>
        <div class="row row--info">
          <div class="f">
            <app-autocomplete [control]="businessCustomerCtl" label="Consignor:" [options]="businessCustomerOptions()" [wrap]="true" panelWidth="560px"
              placeholder="TBB customer (leave empty for a walk-in consignor)…" />
          </div>
          <div class="f">
            @if (businessPickupOptions().length > 1) {
              <app-select [control]="businessPickupCtl" label="Pickup Address:" [options]="businessPickupOptions()" placeholder="Select a pickup address" />
            }
          </div>
          <div class="f">
            <app-select [control]="c('paymentModeId')" label="Mode of Booking:" [options]="bookingModeOptions()" placeholder="Select" />
          </div>
        </div>
        @if (selectedBusinessCustomer() && paymentModeOptions().length && !creditModeLabel()) {
          <p class="err">No TBB (credit) payment mode is set up — add one under Masters › Payment Modes before booking here.</p>
        }
        @if (businessCustomerCft(); as cft) {
          <p class="hint">CFT {{ cft }} — CFT weight = L × B × H (cm) ÷ 27000 × {{ cft }} × boxes; the higher of actual and CFT weight is charged.</p>
        }
        @if (!selectedBusinessCustomer()) {
          @if (bookingBranchPerBox()) {
            <p class="hint">No TBB customer picked: choose PAID, TOPAY or COD and fill the Consignor Details. This CP is priced per box from its CP Box Rates.</p>
          } @else {
            <p class="hint">No TBB customer picked: choose PAID, TOPAY or COD, fill the Consignor Details and enter the Rate / KG under Charges Summary.</p>
          }
        }

        <div class="stack gap-top">
          <div class="box">
            <h3 class="box__h">Consignor Details</h3>
            <div class="row row--3">
              <label class="f lookup"><span class="f__l">Consignor Name<b class="req">*</b>:</span>
                <input class="f__i" [formControl]="c('senderName')" placeholder="Name, or search by name / mobile" maxlength="150"
                  (focus)="openSuggest('sender', 'name')" (blur)="closeSuggest('sender')" />
                @if (senderSuggestOpen() === 'name' && senderSuggestions().length) {
                  <ul class="lookup__list">
                    @for (cust of senderSuggestions(); track cust.id) {
                      <li class="lookup__item" (mousedown)="pickCustomer('sender', cust)"><span class="lookup__name">{{ cust.displayName }}</span><span class="lookup__mobile">{{ cust.mobile }}</span></li>
                    }
                  </ul>
                }
              </label>
              <label class="f lookup"><span class="f__l">Mobile<b class="req">*</b>:</span>
                <input appMobile class="f__i" type="tel" [formControl]="c('senderContact')" placeholder="10-digit mobile, or search"
                  (focus)="openSuggest('sender', 'contact')" (blur)="closeSuggest('sender')" />
                @if (senderSuggestOpen() === 'contact' && senderSuggestions().length) {
                  <ul class="lookup__list">
                    @for (cust of senderSuggestions(); track cust.id) {
                      <li class="lookup__item" (mousedown)="pickCustomer('sender', cust)"><span class="lookup__name">{{ cust.displayName }}</span><span class="lookup__mobile">{{ cust.mobile }}</span></li>
                    }
                  </ul>
                }
              </label>
              <label class="f"><span class="f__l">Pincode:</span>
                <input class="f__i" [formControl]="c('pickupPincode')" placeholder="e.g. 411001" maxlength="10" /></label>
              <label class="f f--wide"><span class="f__l">Address<b class="req">*</b>:</span>
                <textarea class="ta" rows="2" [formControl]="c('senderAddress')" placeholder="Pickup address" maxlength="500"></textarea></label>
            </div>
          </div>

          <div class="box">
            <h3 class="box__h">Consignee Details</h3>
            <div class="row row--3">
              <label class="f lookup"><span class="f__l">Contact Person<b class="req">*</b>:</span>
                <input class="f__i" [formControl]="c('receiverName')" placeholder="Name, or search by name / mobile" maxlength="150"
                  (focus)="openSuggest('receiver', 'name')" (blur)="closeSuggest('receiver')" />
                @if (receiverSuggestOpen() === 'name' && receiverSuggestions().length) {
                  <ul class="lookup__list">
                    @for (cust of receiverSuggestions(); track cust.id) {
                      <li class="lookup__item" (mousedown)="pickCustomer('receiver', cust)"><span class="lookup__name">{{ cust.displayName }}</span><span class="lookup__mobile">{{ cust.mobile }}</span></li>
                    }
                  </ul>
                }
              </label>
              <label class="f lookup"><span class="f__l">Mobile<b class="req">*</b>:</span>
                <input appMobile class="f__i" type="tel" [formControl]="c('receiverContact')" placeholder="10-digit mobile, or search"
                  (focus)="openSuggest('receiver', 'contact')" (blur)="closeSuggest('receiver')" />
                @if (receiverSuggestOpen() === 'contact' && receiverSuggestions().length) {
                  <ul class="lookup__list">
                    @for (cust of receiverSuggestions(); track cust.id) {
                      <li class="lookup__item" (mousedown)="pickCustomer('receiver', cust)"><span class="lookup__name">{{ cust.displayName }}</span><span class="lookup__mobile">{{ cust.mobile }}</span></li>
                    }
                  </ul>
                }
              </label>
              <label class="f"><span class="f__l">Pincode:</span>
                <input class="f__i" [formControl]="c('deliveryPincode')" placeholder="e.g. 400008" maxlength="10" /></label>
              <label class="f f--wide"><span class="f__l">Address<b class="req">*</b>:</span>
                <textarea class="ta" rows="2" [formControl]="c('receiverAddress')" placeholder="Delivery address" maxlength="500"></textarea></label>
            </div>
          </div>
        </div>

        <!-- From / To -->
        <div class="row row--4 gap-top">
          <label class="f"><span class="f__l">From:</span>
            <input class="f__i" [value]="myBranchCity() ?? '—'" disabled /></label>
          <label class="f"><span class="f__l">Destination Pincode:</span>
            <input class="f__i" [formControl]="c('destinationPincode')" placeholder="e.g. 411001" maxlength="10" /></label>
          <div class="f">
            <span class="f__l">Destination Area:</span>
            @if (destinationAreaLoading()) {
              <span class="f__i f__i--hint">Looking up areas…</span>
            } @else if (destinationAreaOptions().length) {
              <app-select [control]="c('destinationAreaId')" [options]="destinationAreaOptions()" placeholder="Select an area" />
            } @else {
              <span class="f__i f__i--hint">{{ destinationAreaError() ?? 'Enter the pincode first' }}</span>
            }
          </div>
          <label class="f"><span class="f__l">To:</span>
            <input class="f__i" [value]="freightCalc()?.destinationCityName ?? (freightCalcLoading() ? 'Resolving…' : '—')" disabled /></label>
        </div>
        <label class="chk gap-top">
          <input type="checkbox" [formControl]="c('crossing')" />
          <span>Route through a crossing branch/hub</span>
        </label>
        @if (c('crossing').value) {
          <div class="row row--3 gap-top">
            @for (ctrl of crossingBranchArray.controls; track $index) {
              <div class="hop">
                <app-autocomplete [control]="asControl(ctrl)" [label]="'Crossing Branch ' + ($index + 1)" [options]="crossingBranchOptions()" placeholder="Search crossing branch…" />
                @if (crossingBranchArray.length > 1) {
                  <button type="button" class="hop__x" (click)="removeCrossingBranch($index)" aria-label="Remove this hop">✕</button>
                }
              </div>
            }
            <label class="f"><span class="f__l">Crossing Charge:</span>
              <input class="f__i" type="number" min="0" step="0.01" [formControl]="c('crossingCharge')" /></label>
          </div>
          <div class="gap-top"><app-button variant="stroked" (pressed)="addCrossingBranch()">+ Add another crossing branch</app-button></div>
        }
      </section>

      <!-- Items + Charges Summary -->
      <section class="sec">
        <div class="split">
          <div class="split__main">
            <h2 class="sec__h">Consignment Item Information</h2>
            <div class="row row--3">
              <label class="f"><span class="f__l">QTY:</span>
                <input class="f__i" type="number" [value]="c('numberOfPackages').value" disabled /></label>
              <label class="f"><span class="f__l">Actual Weight:</span>
                <input class="f__i" [value]="weight().actual | number: '1.3-3'" disabled /></label>
              <label class="f"><span class="f__l">{{ businessCustomerCft() ? 'CFT Weight (CFT ' + businessCustomerCft() + '):' : 'Volumetric:' }}</span>
                <input class="f__i" [value]="weight().volumetric | number: '1.3-3'" disabled /></label>
              <label class="f"><span class="f__l">Chargeable Weight:</span>
                <input class="f__i" [value]="weight().chargeable | number: '1.3-3'" disabled /></label>
              <label class="f"><span class="f__l">Declared Value:</span>
                <input class="f__i" type="number" min="0" step="0.01" [formControl]="c('declaredValue')" /></label>
            </div>
            <p class="sub-h gap-top">Items (weight, L × B × H and value per package)</p>
            <app-item-entry-grid class="items" [initial]="voiceItems()" [defaultWeightKg]="effectiveMinWeightKg()" [cft]="businessCustomerCft()" [gst]="ewayBillOpen()" (itemsChange)="onItems($event)" (weightChange)="onWeight($event)" (packagesChange)="onPackages($event)" />
            @if (hubBooking()) {
              <div class="f gap-top booked-at">
                <span class="f__l">Booked at:</span>
                <div class="radios">
                  @for (o of bookedAtOptions; track o.value) {
                    <label class="radio"><input type="radio" name="cbBookedAt" [value]="o.value" [formControl]="c('bookedAt')" />
                      <span>{{ o.label }}</span></label>
                  }
                </div>
              </div>
              <div class="f gap-top on-behalf">
                <app-book-on-behalf [hubId]="bookingBranchIdSig()" [branchId]="onBehalfOf()" (branchIdChange)="onBehalfChanged($event)" />
              </div>
            }
            <div class="row row--3 gap-top">
              <div class="f">
                <span class="f__l">Delivery Type:</span>
                <div class="radios">
                  @for (type of deliveryTypes; track type) {
                    <label class="radio"><input type="radio" name="cbDeliveryType" [value]="type" [formControl]="c('deliveryType')" />
                      <span>{{ type === 'DOOR' ? 'Door' : 'Office' }}</span></label>
                  }
                </div>
              </div>
              @if (c('deliveryType').value === 'DOOR') {
                <label class="f"><span class="f__l">Door Delivery Charge:</span>
                  <input class="f__i" type="number" min="0" step="0.01" [value]="doorDeliveryCharge()"
                    (input)="doorDeliveryCharge.set($any($event.target).valueAsNumber || 0)" /></label>
              }
              <label class="chk chk--field">
                <input type="checkbox" [formControl]="c('appointmentDelivery')" />
                <span>Appointment Delivery</span>
              </label>
            </div>
            @if (c('appointmentDelivery').value) {
              <div class="row row--3 gap-top">
                <label class="f"><span class="f__l">Appointment Date:</span>
                  <input class="f__i" type="date" [formControl]="c('appointmentDate')" /></label>
                <label class="f"><span class="f__l">Time Slot:</span>
                  <input class="f__i" [formControl]="c('appointmentTimeSlot')" placeholder="e.g. 1:00-2:00" maxlength="20" /></label>
                <label class="f"><span class="f__l">Appointment Charge (no GST):</span>
                  <input class="f__i" type="number" min="0" step="0.01" [value]="appointmentDeliveryCharge()"
                    (input)="appointmentDeliveryCharge.set($any($event.target).valueAsNumber || 0)" /></label>
              </div>
            }
          </div>

          <aside class="split__side">
            <h2 class="sec__h">Charges Summary</h2>
            @if (myBranchIdPresent() && readyForFreight()) {
              @if (freightCalcLoading()) { <p class="hint">Calculating freight…</p> }
              @else if (freightCalcError()) { <p class="err">{{ freightCalcError() }}</p> }
            }
            <!-- Credit (TBB) bookings show their charges here, as the old screen did; the
                 amount goes on the customer's bill, nothing is collected at booking. A hub
                 login never sees a credit booking's amount: [hidden], not @if, so the charges
                 are still worked out and saved with the booking. -->
            @if (rateNotSetNoteShown()) {
              <p class="note rate-not-set">{{ rateNotSetNote }}</p>
            } @else if (rateNotSetBlocked()) {
              <p class="err">{{ rateNotSetBlockedText }}</p>
            }
            @if (chargesHiddenByServer()) {
              <p class="hint">{{ tbbHiddenNote }}</p>
            } @else if (hideCreditAmount()) {
              <p class="hint">Credit customer (TBB) — amount is billed later, not shown at the hub.</p>
            }
            <div [hidden]="hideCreditAmount()">
              @if (usesManualRate()) {
                <div class="factor">
                  <span class="f__l">Rate / KG<b class="req">*</b>:</span>
                  <input class="factor__i" type="number" step="0.01" min="0.01" placeholder="Enter rate"
                         [value]="manualRatePerKg() ?? ''" (input)="onManualRateInput($event)" />
                </div>
              } @else if (freightCalc(); as f) {
                <div class="factor">
                  @if (boxRateLabel(f); as box) {
                    <span class="f__l">Rate / box</span>
                    <span>{{ box }}</span>
                  } @else {
                    <span class="f__l">Rate / KG</span>
                    <input class="factor__i" type="number" step="0.01" min="0"
                           [value]="ratePerKgOverride() ?? f.ratePerKg" (input)="onRatePerKgInput($event)" />
                  }
                </div>
              } @else if (freightFactorApplicable()) {
                <div class="factor">
                  <span class="f__l">Freight Factor:</span>
                  <input class="factor__i" type="number" step="0.01" [min]="matchedFreightFactor()"
                         [value]="freightFactorOverride() ?? matchedFreightFactor()" (input)="onFreightFactorInput($event)" />
                </div>
              }
              @if (!myBranchIdPresent()) {
                <p class="hint">Choose the Branch to see charges.</p>
              } @else if (!readyToPrice()) {
                <p class="hint">Enter the destination pincode and an item's weight to see charges.</p>
              } @else if (pricingLoading()) {
                <p class="hint">Pricing…</p>
              } @else if (pricingError()) {
                <p class="err">{{ pricingError() }}</p>
              } @else if (pricing(); as p) {
                <app-charge-summary [charges]="{
                  freight: freightCalc() ? effectiveBaseFreight() : p.chargeBreakup.freight, fuelCharge: p.chargeBreakup.fuelCharge,
                  handlingCharge: p.chargeBreakup.handlingCharge,
                  odaCharge: odaChargeOverride() ?? freightCalc()?.odaCharge ?? p.chargeBreakup.odaCharge,
                  insuranceCharge: fovShown(),
                  dodCodCharge: dodCodCharge(),
                  applicableCharges: p.chargeBreakup.applicableCharges,
                  applicableChargeLines: p.chargeBreakup.applicableChargeLines,
                  gstAmount: p.chargeBreakup.gstAmount + gstOnOtherCharges() + gstOnOdaChargeDelta() + gstOnFreightDelta()
                    + gstOnInsuranceChargeDelta() + gstOnDoorDeliveryCharge() + gstOnToPayCharge(),
                  discountAmount: p.chargeBreakup.discount, roundOff: computedRoundOff(),
                  otherCharges: ownOtherCharges(),
                  appointmentDeliveryCharge: c('appointmentDelivery').value ? appointmentDeliveryCharge() : undefined,
                  doorDeliveryCharge: c('deliveryType').value === 'DOOR' ? doorDeliveryCharge() : undefined,
                  toPayCharge: toPayCharge(),
                  netAmount: manualNetAmount() ?? computedNetAmount()
                }" [editable]="true" totalLabel="Grand Total" (netAmountChange)="onManualNetAmountChange($event)"
                  [extraLines]="customerChargeLines()" [extraLinesEditable]="true" [oldScreenLayout]="true"
                  [freightEditable]="!!freightCalc() && !boxRateLabel(freightCalc()!)" (freightChange)="setFreight($event)"
                  [fovEditable]="true" (fovChange)="setFov($event)"
                  (extraLineChange)="setLine($event)" (dodCodChargeChange)="dodCodCharge.set($event)"
                  (otherChargesChange)="setOwnOtherCharges($event)"
                  [minOdaCharge]="null" (odaChargeChange)="odaChargeOverride.set($event)"
                  (appointmentDeliveryChargeChange)="appointmentDeliveryCharge.set($event)"
                  (doorDeliveryChargeChange)="doorDeliveryCharge.set($event)" />
              }
            </div>
            @if (customerZonePriced() && !hideCreditAmount()) {
              <p class="hint">Charges from {{ freightCalc()?.customerZoneName }} — this TBB customer's own rate card.</p>
            } @else if (!customerZonePriced()) {
            <div class="fov">
              <label class="chk">
                <input type="checkbox" [formControl]="c('insuranceApplicable')" />
                <span>FOV / insurance applicable</span>
              </label>
              <p class="hint">2% of Invoice Value, added to the charges.</p>
            </div>
            }
          </aside>
        </div>
      </section>

      <!-- Invoice & Instructions + Insurance -->
      <section class="sec">
        <div>
          <div>
            <h2 class="sec__h">Invoice &amp; Instructions</h2>
            <div class="row row--3">
              <label class="f"><span class="f__l">Invoice No:</span>
                <input class="f__i" [formControl]="c('ewayBillInvoiceNumber')" placeholder="e.g. INV-1042" maxlength="50" /></label>
              <label class="f"><span class="f__l">Invoice Value:</span>
                <input class="f__i" type="number" [value]="c('invoiceValue').value ?? 0" readonly title="Sum of every item's Value" /></label>
              <!-- The invoice's own E-Way Bill No (owner, 2027-01-02): required over the limit. -->
              <label class="f"><span class="f__l">E-Way Bill No:</span>
                <input class="f__i" [formControl]="c('ewayBillNumber')" aria-label="E-Way Bill No" maxlength="14" inputmode="numeric"
                       [placeholder]="ewayBillMandatory() ? 'E-Way Bill No *' : 'E-Way Bill No'" [required]="ewayBillMandatory()"
                       [class.f__i--bad]="!!ewayNumberError()" />
                @if (ewayNumberError(); as e) { <span class="f__err">{{ e }}</span> }</label>
              <div class="f">
                <span class="f__l">E-Way Bill:</span>
                @if (ewayBillMandatory()) { <span class="chip chip--bad">Mandatory</span> } @else { <span class="chip">Optional</span> }
              </div>
              @if (!ewayBillOpen()) {
                <div class="f f--btn"><app-button variant="stroked" (pressed)="addEwayBill()">+ Add E-Way Bill</app-button></div>
              }
            </div>
            @if (ewayBillOpen()) {
              <div class="row row--3 gap-top">
                <label class="f"><span class="f__l">Invoice Date:</span>
                  <input class="f__i" type="date" [formControl]="c('ewayBillInvoiceDate')" /></label>
                <div class="f f--btn"><app-button variant="stroked" (pressed)="removeEwayBill()">Remove</app-button></div>
                <label class="f"><span class="f__l">Consignor GSTIN (blank or URP if unregistered):</span>
                  <input class="f__i" [formControl]="c('ewayBillConsignorGstin')" placeholder="e.g. 27AAPFU0939F1ZV" maxlength="15" /></label>
                <label class="f"><span class="f__l">Consignee GSTIN (blank or URP if unregistered):</span>
                  <input class="f__i" [formControl]="c('ewayBillConsigneeGstin')" placeholder="e.g. 29AAGCB7383J1Z4" maxlength="15" /></label>
                <app-select [control]="c('ewayBillSupplyType')" label="Supply Type:" [options]="supplyTypes" />
                <app-select [control]="c('ewayBillSubSupplyType')" label="Sub Supply Type:" [options]="subSupplyTypes" />
                <app-select [control]="c('ewayBillTransactionType')" label="Transaction Type:" [options]="transactionTypes" />
              </div>
              <p class="hint gap-top">Enter the invoice's E-Way Bill No above; over the E-Way Bill limit it is required.</p>
            }
            @if (ewayBillReason(); as reason) { <p class="err gap-top">{{ reason }}</p> }
            <div class="row row--3 gap-top">
              <label class="f"><span class="f__l">DOD:</span>
                <textarea class="ta" rows="3" [formControl]="c('dodText')" maxlength="500"></textarea></label>
              <label class="f"><span class="f__l">COD:</span>
                <textarea class="ta" rows="3" [formControl]="c('codText')" maxlength="500"></textarea></label>
              <label class="f"><span class="f__l">Special Instructions:</span>
                <textarea class="ta" rows="3" [formControl]="c('remarks')" placeholder="Handle with care, deliver before noon…" maxlength="500"></textarea></label>
            </div>
          </div>
        </div>
      </section>

      <footer class="foot">
        @if (isTbbMode()) {
          <p class="hint">TBB / credit booking — the charges go on the customer's bill, nothing is collected at booking.</p>
        } @else if (usesManualRate()) {
          <p class="hint">Priced at the Rate / KG entered under Charges Summary.</p>
        }
        @if (appointmentDeliveryReason(); as reason) { <p class="err">{{ reason }}</p> }
        @if (missingFields().length) {
          <p class="hint">Still needed: {{ missingFields().join(', ') }}</p>
        }
        <div class="foot__btns">
          <app-button icon="check" [loading]="submitting()"
            [disabled]="!canBook() || !pricing() || pricingLoading() || !freightCalc() || freightCalcLoading()
              || rateNotSetBlocked() || form.invalid || ewayBillReason() !== null || appointmentDeliveryReason() !== null
              || !c('declaredValue').value || busCrossingIncomplete()
              || (isTbbMode() && !selectedBusinessCustomer())"
            (pressed)="book()">Save Consignment</app-button>
          <app-button variant="stroked" (pressed)="discard()">Discard</app-button>
        </div>
      </footer>
    </div>
    </div>
  `,
  styles: [`
    /* One card, sections separated by rules, label above a tall white box — the old
       "Add New Consignment" look. */
    .cb { display:flex; flex-direction:column; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-card); box-shadow:0 1px 3px rgba(15,23,42,.06); }
    .sec { padding:20px 24px 24px; border-bottom:1px solid var(--surface-border); }
    .sec__h { margin:0 0 18px; padding-bottom:12px; border-bottom:1px solid var(--surface-border);
      font:600 20px var(--font-sans); color:var(--content-fg); }
    .sub-h { margin:0 0 8px; font:600 16px var(--font-sans); color:var(--content-fg); }
    .row { display:grid; gap:18px 28px; align-items:start; }
    .row--2 { grid-template-columns:repeat(2,minmax(0,1fr)); }
    .row--3 { grid-template-columns:repeat(3,minmax(0,1fr)); }
    .row--4 { grid-template-columns:repeat(4,minmax(0,1fr)); }
    .row--gen { grid-template-columns:minmax(0,1fr) minmax(0,1.2fr) minmax(0,1fr) minmax(0,1.8fr); }
    .row--info { grid-template-columns:minmax(0,1.3fr) minmax(0,1.3fr) minmax(0,1fr); }
    .stack { display:flex; flex-direction:column; gap:18px; }
    /* The shared branch picker has its own 260px minimum, sized for page headers. */
    .f--branch ::ng-deep .act { min-width:0; max-width:none; }
    .gap-top { margin-top:18px; }
    .f { display:flex; flex-direction:column; gap:6px; min-width:0; }
    .f--wide { grid-column:1 / -1; }
    .f--btn { justify-content:flex-end; padding-top:28px; }
    .f__l { font:500 16px var(--font-sans); color:var(--content-fg); }
    .f__i { height:46px; padding:0 14px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:6px; font:400 17px var(--font-sans); color:var(--content-fg); min-width:0; }
    .f__i:focus, .ta:focus { outline:0; border-color:var(--brand-500); }
    .f__i:disabled, .f__i[readonly] { background:var(--surface-muted); }
    .f__i--hint { display:flex; align-items:center; color:var(--content-muted); background:var(--surface-muted); }
    .ta { width:100%; padding:10px 14px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:6px; font:400 17px var(--font-sans); color:var(--content-fg); resize:vertical; }
    .box { border:1px solid var(--surface-border); border-radius:8px; padding:16px 20px 20px; background:var(--surface-muted); }
    .box__h { margin:0 0 12px; font:600 18px var(--font-sans); color:var(--content-fg); }
    .box .f__i, .box .ta { background:var(--surface); }
    /* Shared pickers (app-select / app-autocomplete / branch) as plain white boxes here. */
    .cb ::ng-deep .mat-mdc-text-field-wrapper { background:var(--surface) !important; box-shadow:none !important;
      border:1px solid var(--surface-border); border-radius:6px !important; }
    .cb ::ng-deep .mat-mdc-form-field-flex { min-height:44px !important; }
    .cb ::ng-deep .mat-focused .mat-mdc-text-field-wrapper { border-color:var(--brand-500); }
    .split { display:grid; grid-template-columns:minmax(0,1fr) 400px; gap:32px; align-items:start; }
    .split__main, .split__side { min-width:0; }
    .items { display:block; overflow-x:auto; }
    /* The grid's own weight summary repeats the boxes above it on this page. */
    .items ::ng-deep .ieg__summary { display:none; }
    .items ::ng-deep .ieg__head { background:var(--surface-muted); color:var(--content-fg); }
    /* Charges Summary as the old screen: label on the left, amount in a box on the right. */
    .split__side ::ng-deep .kv { grid-template-columns:1fr 170px; gap:12px 16px; align-items:center; }
    .split__side ::ng-deep .kv dt { font:500 16px var(--font-sans); color:var(--content-fg); text-align:right; }
    .split__side ::ng-deep .kv dd { height:44px; display:flex; align-items:center; padding:0 14px; text-align:left;
      background:var(--surface-muted); border:1px solid var(--surface-border); border-radius:6px; font:500 16px var(--font-sans); }
    .split__side ::ng-deep .kv .net-input { width:100%; border:0; padding:0; text-align:left; background:transparent;
      font:500 16px var(--font-sans); color:var(--content-fg); }
    .split__side ::ng-deep .kv dd:has(.net-input) { background:var(--surface); }
    .split__side ::ng-deep .kv dt.total { font-weight:700; color:var(--content-fg); border:0; padding-top:0; margin-top:0; }
    .split__side ::ng-deep .kv dd.total { margin-top:0; padding-top:0; }
    .split__side ::ng-deep .kv dd.total .net-input { font-weight:700; color:var(--brand-600); }
    .split__side .err, .split__side .hint { position:relative; z-index:1; margin:0 0 14px; }
    .fov { margin-top:16px; padding-top:14px; border-top:1px solid var(--surface-border); display:flex; flex-direction:column; gap:4px; }
    .factor { display:flex; align-items:center; justify-content:space-between; gap:8px; margin-bottom:12px; }
    .factor__i { width:170px; height:44px; text-align:left; font:700 16px var(--font-sans); color:var(--brand-600);
      background:var(--surface); border:1px solid var(--surface-border); border-radius:6px; padding:0 14px; }
    .chk { display:flex; gap:10px; align-items:center; font:400 16px var(--font-sans); color:var(--content-fg); cursor:pointer; }
    .chk--sm { font-size:15px; margin-top:4px; }
    .chk input, .radio input { width:16px; height:16px; accent-color:var(--brand-600); }
    .chk--field { padding-top:34px; }
    .radios { display:flex; gap:16px; height:46px; align-items:center; }
    .radio { display:flex; gap:6px; align-items:center; font:400 16px var(--font-sans); color:var(--content-fg); cursor:pointer; }
    .hop { display:flex; align-items:flex-end; gap:8px; }
    .hop app-autocomplete { flex:1; }
    .hop__x { height:46px; width:46px; border:1px solid var(--surface-border); border-radius:6px;
      background:var(--surface); color:var(--content-muted); cursor:pointer; }
    .lookup { position:relative; }
    .lookup__list { position:absolute; top:100%; left:0; z-index:20; margin:4px 0 0; width:100%; min-width:340px; max-height:260px; overflow-y:auto;
      background:var(--surface-card, #fff); border:0; border-radius:12px; list-style:none; padding:6px 0;
      box-shadow:0 10px 30px rgba(15,23,42,.16), 0 1px 3px rgba(15,23,42,.08); }
    .lookup__item { display:flex; flex-direction:column; min-height:44px; justify-content:center; padding:6px 16px; cursor:pointer; }
    .lookup__item:hover { background:var(--surface-muted, #f4f5f7); }
    .lookup__name, .lookup__mobile { display:block; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; }
    .lookup__name { font:500 16px/1.3 var(--font-sans); color:var(--content-fg); }
    .lookup__mobile { font:400 13.5px/1.3 var(--font-sans); color:var(--content-muted); }
    .muted { color:var(--content-muted); }
    .req { color:var(--danger); font-weight:600; margin-left:2px; }
    .chip { display:inline-flex; align-items:center; height:46px; padding:0 14px; border-radius:6px; width:fit-content;
      font:600 15px var(--font-sans); background:var(--brand-50); color:var(--brand-700); }
    .chip--bad { background:var(--danger-bg); color:var(--danger); }
    .hint { font:400 15px var(--font-sans); color:var(--content-muted); margin:0; }
    .note { font:500 15px var(--font-sans); color:var(--warning); background:var(--warning-bg); padding:8px 12px; border-radius:var(--r-field); margin:0; }
    .f__err { font:500 12px var(--font-sans); color:var(--danger); }
    .f__i--bad { border-color:var(--danger); }
    .err { font:500 15px var(--font-sans); color:var(--danger); padding:8px 12px; background:var(--danger-bg);
      border-radius:6px; margin:12px 0 0; }
    .foot { display:flex; flex-direction:column; gap:8px; padding:18px 24px 22px; }
    .foot__btns { display:flex; gap:12px; }
    @media (max-width:1200px){ .split { grid-template-columns:minmax(0,1fr); }
      .split__side { border-top:1px solid var(--surface-border); padding-top:16px; } }
    @media (max-width:1000px){ .row--gen, .row--info, .row--4 { grid-template-columns:repeat(2,minmax(0,1fr)); } }
    @media (max-width:760px){ .row--2, .row--3, .row--4, .row--gen, .row--info { grid-template-columns:1fr; } }
  `]
})
export class ConsignmentBooking extends ShipmentCreate implements OnInit {
  private readonly hubPerms = inject(PermissionService);

  /** A hub login (HUB_MANAGER, not also COMPANY_ADMIN) booking on credit sees no amount. */
  protected hideCreditAmount(): boolean {
    if (this.chargesHiddenByServer()) return true;
    return this.isTbbMode() && this.hubPerms.hasRole(AppRole.HUB_MANAGER)
      && !this.hubPerms.hasRole(AppRole.COMPANY_ADMIN);
  }

  private readonly cbRouter = inject(Router);

  /** Docket / Mathadi / Packaging (and Fuel) rows, as on the old screen. A TBB customer's zone
   *  fills them from its rate card; otherwise they start at 0 (walk-in). Every row is typeable,
   *  higher or lower than the rate card. The customer's FOV shows on the FOV row instead. */
  protected readonly customerChargeLines = computed(() => {
    const t = this.lineOverrides();
    return this.lineDefaults()
      .filter((l) => l.label !== FOV_LINE)
      .map((l) => ({ label: l.label, amount: t[l.label] ?? l.amount }));
  });

  /** Each row's starting figure: the TBB customer's rate card, or 0 for a walk-in. */
  private readonly lineDefaults = computed(() => {
    if (!this.customerZonePriced()) return WALK_IN_LINES.map((label) => ({ label, amount: 0 }));
    const b = this.freightCalc()?.customerCharges;
    const lines = [
      { label: 'Docket Ch.', amount: b?.docketCharge ?? 0 },
      { label: 'Mathadi Ch.', amount: b?.mathadiCharge ?? 0 },
      { label: 'Packaging Ch.', amount: b?.packCharge ?? 0 }
    ];
    if (b?.fuelSurcharge) lines.push({ label: 'Fuel Surcharge', amount: b.fuelSurcharge });
    lines.push({ label: FOV_LINE, amount: b?.fovCharge ?? 0 });
    return lines;
  });

  /** What the desk typed over a row's starting figure, by row label. */
  protected readonly lineOverrides = signal<Record<string, number>>({});
  /** Only what the desk adds as Other Charges, on top of the rows above. */
  private readonly ownOther = signal(0);
  /** The TBB zone the rows were last filled from — typed figures are dropped when it changes. */
  private lastZone: string | null | undefined = undefined;

  /** Every row's figure (FOV included for a TBB customer). Like a TBB zone's lines always
   *  did, they ride to the server inside Other Charges, taxed with GST the same way. */
  private linesTotal(): number {
    const t = this.lineOverrides();
    return this.lineDefaults().reduce((n, l) => n + (t[l.label] ?? l.amount), 0);
  }

  private syncOtherCharges(): void {
    this.otherCharges.set(Math.round((this.linesTotal() + this.ownOther()) * 100) / 100);
  }

  /** Replaces the base screen's "never below the rate card" handling: the rows above are
   *  filled from the rate card and may then be typed over, higher or lower. */
  protected override applyZoneExtraCharges(next: number): void {
    this.zoneExtraCharges.set(next);
    const zone = this.freightCalc()?.customerZoneName ?? null;
    if (zone !== this.lastZone) {
      this.lastZone = zone;
      this.lineOverrides.set({});
    }
    this.syncOtherCharges();
  }

  protected setLine(e: { label: string; amount: number }): void {
    this.lineOverrides.update((t) => ({ ...t, [e.label]: e.amount }));
    this.syncOtherCharges();
  }

  /** FOV row: a TBB customer's FOV is one of the rate-card rows; a walk-in's replaces the
   *  calculated FOV (2% of Invoice Value, or the engine's figure). */
  protected setFov(amount: number): void {
    if (this.customerZonePriced()) this.setLine({ label: FOV_LINE, amount });
    else this.insuranceChargeOverride.set(amount);
  }

  protected fovShown(): number {
    if (!this.customerZonePriced()) return this.finalInsuranceCharge();
    return this.lineOverrides()[FOV_LINE] ?? this.freightCalc()?.customerCharges?.fovCharge ?? 0;
  }

  /** Freight typed directly: sent as the Rate/KG that gives it (freight ÷ chargeable weight). */
  protected setFreight(freight: number): void {
    const w = this.freightCalc()?.chargeableWeight ?? 0;
    if (w <= 0) return;
    const rate = Math.round((freight / w) * 10000) / 10000;
    this.ratePerKgOverride.set(rate);
    // A manual-rate booking is priced at the typed Rate/KG itself; no re-calculation, so the
    // summary stays on screen while typing.
    if (this.usesManualRate()) this.manualRatePerKg.set(rate > 0 ? rate : null);
  }

  /** Other Charges minus the rows shown above it — only what the desk adds on its own. */
  protected ownOtherCharges(): number {
    return this.ownOther();
  }

  protected setOwnOtherCharges(own: number): void {
    this.ownOther.set(Math.max(0, own));
    this.syncOtherCharges();
  }

  /** The TBB (credit) payment mode's label, or null when the company has none. */
  protected readonly creditModeLabel = computed(() =>
    this.paymentModeOptions().find((o) => isTbbLabel(o.label))?.label ?? null);

  /** Mode of Booking: the payment-mode master shown as PAID / TOPAY / TBB/CREDIT / COD, in that
   *  order. TBB/CREDIT is offered only once a TBB customer is picked. */
  protected readonly bookingModeOptions = computed(() => {
    const names: [string[], string][] = [[['PAID'], 'PAID'], [['TOPAY', 'TO_PAY'], 'TOPAY'], [['TBB'], 'TBB/CREDIT'], [['COD'], 'COD']];
    const withCustomer = !!this.selectedBusinessCustomer();
    return names.flatMap(([codes, label]) => {
      if (label === 'TBB/CREDIT' && !withCustomer) return [];
      const o = this.paymentModeOptions().find((m) => codes.some((code) => m.label.toUpperCase().endsWith(`(${code})`))
        || (label === 'TBB/CREDIT' && isTbbLabel(m.label)));
      return o ? [{ value: o.value, label }] : [];
    });
  });

  /** A TBB customer books on credit by default; without one, the desk picks PAID / TOPAY / COD
   *  and types the Rate / KG. */
  private readonly modeForCustomer = effect(() => {
    const withCustomer = !!this.selectedBusinessCustomer();
    const opts = this.paymentModeOptions();
    untracked(() => {
      const ctrl = this.c('paymentModeId');
      const tbb = opts.find((o) => isTbbLabel(o.label));
      if (withCustomer && tbb) ctrl.setValue(tbb.value);
      else if (!withCustomer && (!ctrl.value || this.isTbbMode())) {
        const paid = opts.find((o) => o.label.toUpperCase().endsWith('(PAID)'));
        if (paid) ctrl.setValue(paid.value);
      }
    });
  });

  /** A walk-in types its Rate/KG — except at a per-box CP, priced boxes × its CP box rate. */
  protected override usesManualRate(): boolean { return !this.selectedBusinessCustomer() && !this.bookingBranchPerBox(); }

  /** A picked TBB customer books as TBB/CREDIT here, whatever their own default mode. */
  protected override customerModeCodes(): string[] { return ['TBB']; }
  private readonly cbBreadcrumb = inject(BreadcrumbService);

  /** Invoice No sits outside the E-Way Bill part here, so removing the E-Way Bill keeps it. */
  protected override removeEwayBill(): void {
    const invoiceNumber = this.c('ewayBillInvoiceNumber').value;
    super.removeEwayBill();
    this.c('ewayBillInvoiceNumber').setValue(invoiceNumber);
  }

  override ngOnInit(): void {
    super.ngOnInit();
    this.cbBreadcrumb.set([{ label: 'Operations' }, { label: 'Consignment Booking' }]);
  }

  private static readonly FIELD_LABELS: Record<string, string> = {
    senderName: 'Consignor Name', senderAddress: 'Consignor Address', senderContact: 'Consignor Mobile',
    receiverName: 'Consignee Contact Person', receiverAddress: 'Consignee Address', receiverContact: 'Consignee Mobile',
    bookingBranchId: 'Branch', serviceTypeId: 'Service Type', paymentModeId: 'Mode of Booking', bookingDate: 'Date',
    destinationPincode: 'Destination Pincode', destinationAreaId: 'Destination Area',
    pickupPincode: 'Consignor Pincode', deliveryPincode: 'Consignee Pincode', ewayBillNumber: 'E-Way Bill No'
  };

  /** Fields still blocking Save, named as on this page, so a greyed-out button explains itself. */
  protected missingFields(): string[] {
    const missing = Object.entries(this.form.controls)
      .filter(([, ctrl]) => ctrl.invalid)
      .map(([name]) => ConsignmentBooking.FIELD_LABELS[name] ?? name);
    // Save also waits on things outside the form controls; name those too.
    if (!(this.weight().actual > 0)) missing.push('Item Weight');
    if (!this.c('declaredValue').value) missing.push('Item Value');
    if (this.myBranchIdPresent() && this.weight().actual > 0 && !this.freightCalc() && !this.freightCalcLoading()) {
      missing.push('Destination Pincode / Area with a rate');
    }
    if (this.busCrossingIncomplete()) missing.push('Crossing Branch');
    if (this.usesManualRate() && !this.manualRatePerKg()) missing.push('Rate / KG');
    if (this.isTbbMode() && !this.selectedBusinessCustomer()) missing.unshift('Consignor (TBB customer)');
    return missing;
  }

  /** Discard clears the form by opening the page afresh. */
  protected discard(): void {
    this.cbRouter.navigateByUrl('/', { skipLocationChange: true })
      .then(() => this.cbRouter.navigate(['/shipments/consignment']));
  }
}
