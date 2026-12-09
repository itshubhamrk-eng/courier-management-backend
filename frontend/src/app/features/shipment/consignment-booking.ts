import { ChangeDetectionStrategy, Component, OnInit, inject } from '@angular/core';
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

/**
 * Consignment Booking: the company's head-office booking screen, laid out like the old
 * software's "Add New Consignment" page (one long form: General Information, Consignment
 * Information, From / To, Items beside a Charges Summary, Invoice & Instructions, then Save /
 * Discard).
 *
 * It is a second layout over {@link ShipmentCreate}, not a second booking flow: the form,
 * pricing, checks and save all come from that class, so the two screens can never price or
 * validate a booking differently. Only the template and styles are its own. The booking branch
 * is the inline "Branch" field (an admin's act-as branch), as in the old screen.
 */
@Component({
  selector: 'app-consignment-booking',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe, ReactiveFormsModule, ActAsBranch, MatIconModule, UiSelect, UiAutocomplete, UiButton, ItemEntryGrid, ChargeSummary],
  template: `
    <div class="cb">
      <h1 class="cb__title">Add New Consignment</h1>

      <!-- General Information -->
      <section class="sec">
        <h2 class="sec__h">General Information</h2>
        <div class="row row--5">
          <label class="f"><span class="f__l">Consignment No.</span>
            <input class="f__i" [formControl]="c('manualShipmentNumber')" placeholder="Auto" maxlength="30" /></label>
          <div class="f f--branch"><app-act-as-branch label="Branch" /></div>
          <label class="f"><span class="f__l">Date</span>
            <input class="f__i" type="date" [formControl]="c('bookingDate')" /></label>
          <div class="f">
            <app-select [control]="c('serviceTypeId')" label="Service Type" [options]="serviceTypeOptions()" placeholder="Select" />
            @if (expectedDeliveryPreview(); as edp) { <p class="hint">Expected delivery: {{ edp | date: 'mediumDate' }}</p> }
          </div>
          <div class="f">
            <app-select [control]="c('paymentModeId')" label="Mode of Payment" [options]="paymentModeOptions()" placeholder="Select" />
          </div>
        </div>
        @if (!myBranchIdPresent()) {
          <p class="err">{{ acting.canAct() ? 'Choose the Branch to book from.' : 'Your account has no branch assigned — ask an admin before booking.' }}</p>
        }
      </section>

      <!-- Consignment Information -->
      <section class="sec">
        <h2 class="sec__h">Consignment Information</h2>
        <label class="chk">
          <input type="checkbox" [checked]="businessMode()" (change)="toggleBusinessMode($any($event.target).checked)" />
          <span>Consignor is a TBB (credit) customer</span>
        </label>
        @if (businessMode()) {
          <div class="row row--2 gap-top">
            <app-autocomplete [control]="businessCustomerCtl" label="TBB Customer" [options]="businessCustomerOptions()"
              placeholder="Search TBB customer by name or code…" />
            @if (businessPickupOptions().length > 1) {
              <app-select [control]="businessPickupCtl" label="Pickup Address" [options]="businessPickupOptions()" placeholder="Select a pickup address" />
            }
          </div>
        }

        <div class="row row--2 gap-top">
          <div class="box">
            <h3 class="box__h">Consignor Details</h3>
            <div class="row row--2">
              <label class="f lookup"><span class="f__l">Consignor Name *</span>
                <input class="f__i" [formControl]="c('senderName')" placeholder="Name, or search by name / mobile" maxlength="150"
                  (focus)="openSuggest('sender', 'name')" (blur)="closeSuggest('sender')" />
                @if (senderSuggestOpen() === 'name' && senderSuggestions().length) {
                  <ul class="lookup__list">
                    @for (cust of senderSuggestions(); track cust.id) {
                      <li class="lookup__item" (mousedown)="pickCustomer('sender', cust)"><span>{{ cust.displayName }}</span><span class="muted">{{ cust.mobile }}</span></li>
                    }
                  </ul>
                }
              </label>
              <label class="f lookup"><span class="f__l">Mobile *</span>
                <input class="f__i" type="tel" [formControl]="c('senderContact')" placeholder="10-digit mobile, or search" maxlength="20"
                  (focus)="openSuggest('sender', 'contact')" (blur)="closeSuggest('sender')" />
                @if (senderSuggestOpen() === 'contact' && senderSuggestions().length) {
                  <ul class="lookup__list">
                    @for (cust of senderSuggestions(); track cust.id) {
                      <li class="lookup__item" (mousedown)="pickCustomer('sender', cust)"><span>{{ cust.displayName }}</span><span class="muted">{{ cust.mobile }}</span></li>
                    }
                  </ul>
                }
              </label>
              <label class="f"><span class="f__l">Pincode</span>
                <input class="f__i" [formControl]="c('pickupPincode')" placeholder="e.g. 411001" maxlength="10" /></label>
              <label class="f f--wide"><span class="f__l">Address *</span>
                <textarea class="ta" rows="2" [formControl]="c('senderAddress')" placeholder="Pickup address" maxlength="500"></textarea></label>
            </div>
          </div>

          <div class="box">
            <h3 class="box__h">Consignee Details</h3>
            <div class="row row--2">
              <label class="f lookup"><span class="f__l">Contact Person *</span>
                <input class="f__i" [formControl]="c('receiverName')" placeholder="Name, or search by name / mobile" maxlength="150"
                  (focus)="openSuggest('receiver', 'name')" (blur)="closeSuggest('receiver')" />
                @if (receiverSuggestOpen() === 'name' && receiverSuggestions().length) {
                  <ul class="lookup__list">
                    @for (cust of receiverSuggestions(); track cust.id) {
                      <li class="lookup__item" (mousedown)="pickCustomer('receiver', cust)"><span>{{ cust.displayName }}</span><span class="muted">{{ cust.mobile }}</span></li>
                    }
                  </ul>
                }
              </label>
              <label class="f lookup"><span class="f__l">Mobile *</span>
                <input class="f__i" type="tel" [formControl]="c('receiverContact')" placeholder="10-digit mobile, or search" maxlength="20"
                  (focus)="openSuggest('receiver', 'contact')" (blur)="closeSuggest('receiver')" />
                @if (receiverSuggestOpen() === 'contact' && receiverSuggestions().length) {
                  <ul class="lookup__list">
                    @for (cust of receiverSuggestions(); track cust.id) {
                      <li class="lookup__item" (mousedown)="pickCustomer('receiver', cust)"><span>{{ cust.displayName }}</span><span class="muted">{{ cust.mobile }}</span></li>
                    }
                  </ul>
                }
              </label>
              <label class="f"><span class="f__l">Pincode</span>
                <input class="f__i" [formControl]="c('deliveryPincode')" placeholder="e.g. 400008" maxlength="10" /></label>
              <label class="f f--wide"><span class="f__l">Address *</span>
                <textarea class="ta" rows="2" [formControl]="c('receiverAddress')" placeholder="Delivery address" maxlength="500"></textarea></label>
            </div>
          </div>
        </div>

        <!-- From / To -->
        <div class="row row--4 gap-top">
          <label class="f"><span class="f__l">From</span>
            <input class="f__i" [value]="myBranchCity() ?? '—'" disabled /></label>
          <label class="f"><span class="f__l">Destination Pincode</span>
            <input class="f__i" [formControl]="c('destinationPincode')" placeholder="e.g. 411001" maxlength="10" /></label>
          <div class="f">
            <span class="f__l">Destination Area</span>
            @if (destinationAreaLoading()) {
              <span class="f__i f__i--hint">Looking up areas…</span>
            } @else if (destinationAreaOptions().length) {
              <app-select [control]="c('destinationAreaId')" [options]="destinationAreaOptions()" placeholder="Select an area" />
            } @else {
              <span class="f__i f__i--hint">{{ destinationAreaError() ?? 'Enter the pincode first' }}</span>
            }
          </div>
          <label class="f"><span class="f__l">To</span>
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
            <label class="f"><span class="f__l">Crossing Charge</span>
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
            <app-item-entry-grid [initial]="voiceItems()" [defaultWeightKg]="defaultChargeableWeightKg()" (itemsChange)="onItems($event)" (weightChange)="onWeight($event)" (packagesChange)="onPackages($event)">
              <label class="f f--sm"><span class="f__l">QTY (packages)</span>
                <input class="f__i" type="number" [value]="c('numberOfPackages').value" disabled /></label>
              <label class="f f--sm"><span class="f__l">Declared Value</span>
                <input class="f__i" type="number" [value]="c('declaredValue').value ?? 0" readonly /></label>
            </app-item-entry-grid>
            <div class="row row--3 gap-top">
              <label class="f"><span class="f__l">Actual Weight (kg)</span>
                <input class="f__i" [value]="weight().actual | number: '1.3-3'" disabled /></label>
              <label class="f"><span class="f__l">Volumetric (kg)</span>
                <input class="f__i" [value]="weight().volumetric | number: '1.3-3'" disabled /></label>
              <label class="f"><span class="f__l">Chargeable Weight (kg)</span>
                <input class="f__i" [value]="weight().chargeable | number: '1.3-3'" disabled /></label>
            </div>
            <div class="row row--3 gap-top">
              <div class="f">
                <span class="f__l">Delivery Type</span>
                <div class="radios">
                  @for (type of deliveryTypes; track type) {
                    <label class="radio"><input type="radio" name="cbDeliveryType" [value]="type" [formControl]="c('deliveryType')" />
                      <span>{{ type === 'DOOR' ? 'Door' : 'Office' }}</span></label>
                  }
                </div>
              </div>
              @if (c('deliveryType').value === 'DOOR') {
                <label class="f"><span class="f__l">Door Delivery Charge</span>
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
                <label class="f"><span class="f__l">Appointment Date</span>
                  <input class="f__i" type="date" [formControl]="c('appointmentDate')" /></label>
                <label class="f"><span class="f__l">Time Slot</span>
                  <input class="f__i" [formControl]="c('appointmentTimeSlot')" placeholder="e.g. 1:00-2:00" maxlength="20" /></label>
                <label class="f"><span class="f__l">Appointment Charge (no GST)</span>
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
            @if (isTbbMode()) {
              <p class="hint">Credit customer (TBB) — billed later, not charged at booking.</p>
            }
            <div [hidden]="isTbbMode()">
              @if (freightCalc(); as f) {
                <div class="factor">
                  <span class="f__l">Rate / KG <span class="hint">(min {{ f.ratePerKg | number: '1.2-2' }})</span></span>
                  <input class="factor__i" type="number" step="0.01" [min]="f.ratePerKg"
                         [value]="ratePerKgOverride() ?? f.ratePerKg" (input)="onRatePerKgInput($event)" />
                </div>
              } @else if (freightFactorApplicable()) {
                <div class="factor">
                  <span class="f__l">Freight Factor</span>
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
                  insuranceCharge: finalInsuranceCharge(),
                  applicableCharges: p.chargeBreakup.applicableCharges,
                  applicableChargeLines: p.chargeBreakup.applicableChargeLines,
                  gstAmount: p.chargeBreakup.gstAmount + gstOnOtherCharges() + gstOnOdaChargeDelta() + gstOnFreightDelta()
                    + gstOnInsuranceChargeDelta() + gstOnDoorDeliveryCharge() + gstOnToPayCharge(),
                  discountAmount: p.chargeBreakup.discount, roundOff: computedRoundOff(),
                  otherCharges: otherCharges(),
                  appointmentDeliveryCharge: c('appointmentDelivery').value ? appointmentDeliveryCharge() : undefined,
                  doorDeliveryCharge: c('deliveryType').value === 'DOOR' ? doorDeliveryCharge() : undefined,
                  toPayCharge: toPayCharge(),
                  netAmount: manualNetAmount() ?? computedNetAmount()
                }" [editable]="true" (netAmountChange)="onManualNetAmountChange($event)"
                  (otherChargesChange)="otherCharges.set($event)"
                  [minOdaCharge]="odaFloor()" (odaChargeChange)="odaChargeOverride.set($event)"
                  (appointmentDeliveryChargeChange)="appointmentDeliveryCharge.set($event)"
                  (doorDeliveryChargeChange)="doorDeliveryCharge.set($event)" />
              }
            </div>
          </aside>
        </div>
      </section>

      <!-- Invoice & Instructions + Insurance -->
      <section class="sec">
        <div class="split">
          <div class="split__main">
            <h2 class="sec__h">Invoice &amp; Instructions</h2>
            <div class="row row--3">
              <label class="f"><span class="f__l">Invoice Value</span>
                <input class="f__i" type="number" [value]="c('invoiceValue').value ?? 0" readonly title="Sum of every item's Value" /></label>
              <div class="f">
                <span class="f__l">E-Way Bill</span>
                @if (ewayBillMandatory()) { <span class="chip chip--bad">Mandatory</span> } @else { <span class="chip">Optional</span> }
              </div>
              @if (!ewayBillOpen()) {
                <div class="f f--btn"><app-button variant="stroked" (pressed)="addEwayBill()">+ Add Invoice / E-Way Bill</app-button></div>
              }
            </div>
            @if (ewayBillOpen()) {
              <div class="row row--3 gap-top">
                <label class="f"><span class="f__l">Invoice No.</span>
                  <input class="f__i" [formControl]="c('ewayBillInvoiceNumber')" placeholder="e.g. INV-1042" maxlength="50" /></label>
                <label class="f"><span class="f__l">Invoice Date</span>
                  <input class="f__i" type="date" [formControl]="c('ewayBillInvoiceDate')" /></label>
                <div class="f f--btn"><app-button variant="stroked" (pressed)="removeEwayBill()">Remove</app-button></div>
                <label class="f"><span class="f__l">Consignor GSTIN (optional)</span>
                  <input class="f__i" [formControl]="c('ewayBillConsignorGstin')" placeholder="e.g. 27AAAAA0000A1Z5" maxlength="15" /></label>
                <label class="f"><span class="f__l">Consignee GSTIN (optional)</span>
                  <input class="f__i" [formControl]="c('ewayBillConsigneeGstin')" placeholder="e.g. 27BBBBB0000B1Z5" maxlength="15" /></label>
              </div>
              <p class="hint gap-top">The E-Way Bill number is issued automatically after booking.</p>
            }
            @if (ewayBillReason(); as reason) { <p class="err gap-top">{{ reason }}</p> }
            <label class="f gap-top"><span class="f__l">Special Instructions</span>
              <textarea class="ta" rows="3" [formControl]="c('remarks')" placeholder="Handle with care, deliver before noon…" maxlength="500"></textarea></label>
          </div>
          <aside class="split__side">
            <h2 class="sec__h">Insurance Information</h2>
            <label class="chk">
              <input type="checkbox" [formControl]="c('insuranceApplicable')" />
              <span>FOV / insurance applicable</span>
            </label>
            <p class="hint">2% of Invoice Value, added to the charges.</p>
          </aside>
        </div>
      </section>

      <footer class="foot">
        @if (appointmentDeliveryReason(); as reason) { <p class="err">{{ reason }}</p> }
        @if (missingFields().length) {
          <p class="hint">Still needed: {{ missingFields().join(', ') }}</p>
        }
        <div class="foot__btns">
          <app-button icon="check" [loading]="submitting()"
            [disabled]="!pricing() || pricingLoading() || !freightCalc() || freightCalcLoading()
              || form.invalid || ewayBillReason() !== null || appointmentDeliveryReason() !== null
              || !c('declaredValue').value || busCrossingIncomplete()"
            (pressed)="book()">Save Consignment</app-button>
          <app-button variant="stroked" (pressed)="discard()">Discard</app-button>
        </div>
      </footer>
    </div>
  `,
  styles: [`
    .cb { display:flex; flex-direction:column; gap:14px; }
    .cb__title { margin:0; font:700 24px var(--font-sans); color:var(--content-fg); }
    .sec { background:var(--surface); border:1px solid var(--surface-border); border-radius:var(--r-card); padding:16px 20px; }
    .sec__h { margin:0 0 12px; padding-bottom:10px; border-bottom:1px solid var(--surface-border);
      font:700 18px var(--font-sans); color:var(--content-fg); }
    .row { display:grid; gap:12px 16px; align-items:start; }
    .row--2 { grid-template-columns:repeat(2,minmax(0,1fr)); }
    .row--3 { grid-template-columns:repeat(3,minmax(0,1fr)); }
    .row--4 { grid-template-columns:repeat(4,minmax(0,1fr)); }
    .row--5 { grid-template-columns:minmax(0,.8fr) minmax(0,1.6fr) minmax(0,.9fr) minmax(0,1fr) minmax(0,1fr); }
    /* The shared branch picker has its own 260px minimum, sized for page headers. */
    .f--branch ::ng-deep .act { min-width:0; max-width:none; }
    .gap-top { margin-top:12px; }
    .f { display:flex; flex-direction:column; gap:4px; min-width:0; }
    .f--wide { grid-column:1 / -1; }
    .f--sm { width:160px; }
    .f--btn { justify-content:flex-end; padding-top:22px; }
    .f__l { font:500 15px var(--font-sans); color:var(--content-fg); }
    .f__i { height:38px; padding:0 12px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 16px var(--font-sans); color:var(--content-fg); min-width:0; }
    .f__i:disabled, .f__i[readonly] { background:var(--surface-muted); }
    .f__i--hint { display:flex; align-items:center; color:var(--content-muted); background:var(--surface-muted); }
    .ta { width:100%; padding:8px 12px; background:var(--surface); border:1px solid var(--surface-border);
      border-radius:var(--r-field); font:400 16px var(--font-sans); color:var(--content-fg); resize:vertical; }
    .box { border:1px solid var(--surface-border); border-radius:var(--r-field); padding:12px 14px; background:var(--surface-muted); }
    .box__h { margin:0 0 10px; font:700 16px var(--font-sans); color:var(--content-fg); }
    .box .f__i, .box .ta { background:var(--surface); }
    .split { display:grid; grid-template-columns:minmax(0,1fr) 340px; gap:24px; align-items:start; }
    .split__side { border-left:1px solid var(--surface-border); padding-left:20px; }
    .split__main, .split__side { min-width:0; }
    /* The item grid has a fixed minimum width; on narrow screens it scrolls inside its column. */
    .split__main app-item-entry-grid { display:block; overflow-x:auto; }
    .factor { display:flex; align-items:center; justify-content:space-between; gap:8px; margin-bottom:10px; }
    .factor__i { width:96px; height:34px; text-align:right; font:700 16px var(--font-sans); color:var(--brand-600);
      background:var(--surface); border:1px solid var(--surface-border); border-radius:6px; padding:0 8px; }
    .chk { display:flex; gap:10px; align-items:center; font:400 16px var(--font-sans); color:var(--content-fg); cursor:pointer; }
    .chk input, .radio input { width:16px; height:16px; accent-color:var(--brand-600); }
    .chk--field { padding-top:26px; }
    .radios { display:flex; gap:16px; height:38px; align-items:center; }
    .radio { display:flex; gap:6px; align-items:center; font:400 16px var(--font-sans); color:var(--content-fg); cursor:pointer; }
    .hop { display:flex; align-items:flex-end; gap:8px; }
    .hop app-autocomplete { flex:1; }
    .hop__x { height:38px; width:38px; border:1px solid var(--surface-border); border-radius:var(--r-field);
      background:var(--surface); color:var(--content-muted); cursor:pointer; }
    .lookup { position:relative; }
    .lookup__list { position:absolute; top:100%; left:0; right:0; z-index:20; margin:2px 0 0; max-height:220px; overflow-y:auto;
      background:var(--surface); border:1px solid var(--surface-border); border-radius:var(--r-field);
      box-shadow:0 4px 14px rgba(0,0,0,.12); list-style:none; padding:4px; }
    .lookup__item { display:flex; justify-content:space-between; gap:8px; padding:7px 9px; border-radius:6px; cursor:pointer; font:400 15px var(--font-sans); }
    .lookup__item:hover { background:var(--brand-50); }
    .muted { color:var(--content-muted); }
    .chip { display:inline-flex; align-items:center; height:38px; padding:0 12px; border-radius:var(--r-field); width:fit-content;
      font:600 15px var(--font-sans); background:var(--brand-50); color:var(--brand-700); }
    .chip--bad { background:var(--danger-bg); color:var(--danger); }
    .hint { font:400 15px var(--font-sans); color:var(--content-muted); margin:0; }
    .err { font:500 15px var(--font-sans); color:var(--danger); padding:8px 12px; background:var(--danger-bg);
      border-radius:var(--r-field); margin:10px 0 0; }
    .foot { display:flex; flex-direction:column; gap:8px; padding:4px 0 12px; }
    .foot__btns { display:flex; gap:12px; }
    @media (max-width:1100px){ .row--5 { grid-template-columns:repeat(3,minmax(0,1fr)); } .split { grid-template-columns:minmax(0,1fr); }
      .split__side { border-left:0; padding-left:0; border-top:1px solid var(--surface-border); padding-top:14px; } }
    @media (max-width:760px){ .row--2, .row--3, .row--4, .row--5 { grid-template-columns:1fr; } }
  `]
})
export class ConsignmentBooking extends ShipmentCreate implements OnInit {
  private readonly cbRouter = inject(Router);
  private readonly cbBreadcrumb = inject(BreadcrumbService);

  override ngOnInit(): void {
    super.ngOnInit();
    this.cbBreadcrumb.set([{ label: 'Operations' }, { label: 'Consignment Booking' }]);
  }

  private static readonly FIELD_LABELS: Record<string, string> = {
    senderName: 'Consignor Name', senderAddress: 'Consignor Address', senderContact: 'Consignor Mobile',
    receiverName: 'Consignee Contact Person', receiverAddress: 'Consignee Address', receiverContact: 'Consignee Mobile',
    bookingBranchId: 'Branch', serviceTypeId: 'Service Type', paymentModeId: 'Mode of Payment', bookingDate: 'Date',
    destinationPincode: 'Destination Pincode', destinationAreaId: 'Destination Area',
    pickupPincode: 'Consignor Pincode', deliveryPincode: 'Consignee Pincode'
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
    return missing;
  }

  /** Discard clears the form by opening the page afresh. */
  protected discard(): void {
    this.cbRouter.navigateByUrl('/', { skipLocationChange: true })
      .then(() => this.cbRouter.navigate(['/shipments/consignment']));
  }
}
