import { ChangeDetectionStrategy, Component, inject, input, signal } from '@angular/core';
import { FormControl } from '@angular/forms';
import { UiSelect, SelectOption } from '@shared/components/ui-select/ui-select';
import { CustomerService } from '@features/customer/customer.service';

/** "Parent customer" filter for the shipment and customer reports: every business customer
 *  that has child customers. Picking one shows that customer and all its children; the empty
 *  choice ("All customers") means no filter. Binds to the caller's FormControl, like `app-select`. */
@Component({
  selector: 'app-parent-customer-picker',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [UiSelect],
  template: `
    <app-select [control]="control()" label="Parent Customer" [options]="options()"
      [allowEmpty]="true" emptyLabel="All customers" placeholder="All customers" />
  `
})
export class ParentCustomerPicker {
  private readonly customers = inject(CustomerService);
  readonly control = input.required<FormControl>();
  readonly options = signal<SelectOption[]>([]);

  constructor() {
    this.customers.parents().subscribe((rows) =>
      this.options.set(rows.map((c) => ({ value: c.id, label: `${c.displayName} (${c.customerCode})` }))));
  }

  /** The control's value as a request parameter: blank ("All customers") is no filter. */
  static filterValue(value: string | null | undefined): string | undefined {
    return value ? value : undefined;
  }
}
