import { toSignal } from '@angular/core/rxjs-interop';
import { SelectOption } from '@shared/components/ui-select/ui-select';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, Router } from '@angular/router';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { CustomerResponse, CreateCustomerRequest, UpdateCustomerRequest } from '@core/models/customer.model';
import { UiCard } from '@shared/components/ui-card/ui-card';
import { UiLoader } from '@shared/components/ui-loader/ui-loader';
import { CustomerForm } from './components/customer-form';
import { CustomerService } from './customer.service';
import { SettingsService } from '@features/settings/settings.service';
import { catchError, map, of } from 'rxjs';
import { withReason } from '@shared/utils/error-reason.util';

/** Edit Customer — loads the customer, PUTs a full replacement, handles 409. */
@Component({
  selector: 'app-customer-edit',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [UiCard, UiLoader, CustomerForm],
  template: `
    <div class="page">
      <header class="page__head">
        <div><h1 class="text-h1">Edit Customer</h1><p class="text-caption">Update the customer. The code can be changed if no other customer uses it; status has its own actions.</p></div>
      </header>
      @if (loading()) {
        <app-loader [minHeight]="280" caption="Loading…" />
      } @else if (!customer()) {
        <app-card><p class="empty">Customer not found or outside your scope.</p></app-card>
      } @else {
        <app-customer-form mode="edit" [companyMinWeightKg]="companyMinWeightKg()" [customer]="customer()" [parentOptions]="parentOptions()" [saving]="saving()" (saved)="save($event)" (cancelled)="cancel()" />
      }
    </div>
  `,
  styles: [`.empty{ font:400 17px var(--font-sans); color:var(--content-muted); text-align:center; padding:24px; }`]
})
export class CustomerEdit implements OnInit {
  private readonly service = inject(CustomerService);
  /** Business customers offered as this customer's parent. */
  protected readonly parentOptions = toSignal(this.service.parentCandidates(), { initialValue: [] as SelectOption[] });
  private readonly breadcrumb = inject(BreadcrumbService);
  /** Company Settings → Shipment → default chargeable weight, for the form's hint. */
  protected readonly companyMinWeightKg = toSignal(inject(SettingsService).get().pipe(
    map((d) => {
      const kg = (d as { shipment?: { defaultChargeableWeightKg?: number | null } })?.shipment?.defaultChargeableWeightKg;
      return kg == null ? null : Number(kg);
    }),
    catchError(() => of(null))), { initialValue: null as number | null });
  private readonly notify = inject(NotificationService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  readonly loading = signal(true);
  readonly saving = signal(false);
  readonly customer = signal<CustomerResponse | null>(null);
  private id = '';

  ngOnInit(): void {
    this.id = this.route.snapshot.paramMap.get('id') ?? '';
    this.load();
  }

  private load(): void {
    this.loading.set(true);
    this.service.get(this.id).subscribe({
      next: (c) => {
        this.customer.set(c);
        this.breadcrumb.set([{ label: 'Customers', route: '/customers' }, { label: c.displayName, route: `/customers/${this.id}` }, { label: 'Edit' }]);
        this.loading.set(false);
      },
      error: () => { this.customer.set(null); this.loading.set(false); }
    });
  }

  save(body: CreateCustomerRequest | UpdateCustomerRequest): void {
    this.saving.set(true);
    this.service.update(this.id, body as UpdateCustomerRequest).subscribe({
      next: () => { this.saving.set(false); this.notify.success('Customer updated.'); this.router.navigate(['/customers', this.id]); },
      error: (err: HttpErrorResponse) => {
        this.saving.set(false);
        // 409 is either a duplicate code/mobile (keep the form, show why) or a stale version (reload).
        if (err.status === 409 && err.error?.errorCode === 'DUPLICATE_RESOURCE') this.notify.error(err.error?.message ?? 'That code or mobile is already used by another customer.');
        else if (err.status === 409 && err.error?.errorCode === 'DUPLICATE_RESOURCE') this.notify.error(err.error.message);
 else if (err.status === 409) { this.notify.error('This customer changed since you opened it. Reloading the latest version.'); this.load(); }
        else if (err.status === 400 || err.status === 422) this.notify.error(err.error?.message ?? 'Please correct the highlighted fields.');
        else this.notify.error(withReason('Could not update the customer.', err));
      }
    });
  }

  cancel(): void { this.router.navigate(['/customers', this.id]); }
}
