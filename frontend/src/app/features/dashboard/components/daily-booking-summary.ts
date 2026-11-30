import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { ApiService } from '@core/services/api.service';
import { StatisticCard } from '@shared/components/statistic-card/statistic-card';

interface BookingSummary { bookings: number; qty: number; amount: number; deliveredInPeriod: number; }

/**
 * Booking tiles for the branch dashboard, shown right under the wallet/KPI row: shipments, packages
 * (qty) and amount booked, plus deliveries completed, today and then month to date. No date filter; the backend scopes it to the caller's own booking branch.
 */
@Component({
  selector: 'app-daily-booking-summary',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [StatisticCard],
  template: `
    <section class="dbs">
      <app-statistic-card label="Today's Bookings (Shipments)" icon="inventory_2" tone="info"
                          [loading]="loading()" [value]="today()?.bookings ?? 0" />
      <app-statistic-card label="Today's Packages (Qty)" icon="all_inbox" tone="brand"
                          [loading]="loading()" [value]="today()?.qty ?? 0" />
      <app-statistic-card label="Today's Booking Amount" icon="currency_rupee" tone="success" prefix="₹"
                          [loading]="loading()" [value]="fmt(today()?.amount)" />
      <app-statistic-card label="Delivered Today" icon="task_alt" tone="success"
                          [loading]="loading()" [value]="today()?.deliveredInPeriod ?? 0" />
    </section>
    <section class="dbs">
      <app-statistic-card label="This Month's Total Shipments" icon="inventory_2" tone="info"
                          [loading]="loading()" [value]="month()?.bookings ?? 0" />
      <app-statistic-card label="This Month's Total Packages (Qty)" icon="all_inbox" tone="brand"
                          [loading]="loading()" [value]="month()?.qty ?? 0" />
      <app-statistic-card label="This Month's Total Amount" icon="currency_rupee" tone="success" prefix="₹"
                          [loading]="loading()" [value]="fmt(month()?.amount)" />
      <app-statistic-card label="Delivered This Month" icon="task_alt" tone="success"
                          [loading]="loading()" [value]="month()?.deliveredInPeriod ?? 0" />
    </section>
  `,
  styles: [`
    :host { display:flex; flex-direction:column; gap:18px; }
    .dbs app-statistic-card { display:block; }
    .dbs app-statistic-card ::ng-deep .stat { height:100%; box-sizing:border-box; }
    .dbs { display:grid; grid-auto-rows:1fr; grid-template-columns:repeat(4, minmax(0,1fr)); gap:18px; }
    @media (max-width:1100px) { .dbs { grid-template-columns:repeat(2, 1fr); } }
    @media (max-width:560px) { .dbs { grid-template-columns:1fr; } }
  `]
})
export class DailyBookingSummary implements OnInit {
  private readonly api = inject(ApiService);

  protected readonly today = signal<BookingSummary | null>(null);
  protected readonly month = signal<BookingSummary | null>(null);
  protected readonly loading = signal(true);

  ngOnInit(): void {
    const now = new Date();
    const z = (n: number) => String(n).padStart(2, '0');
    const iso = (d: Date) => `${d.getFullYear()}-${z(d.getMonth() + 1)}-${z(d.getDate())}`;
    const todayIso = iso(now);
    const monthStart = iso(new Date(now.getFullYear(), now.getMonth(), 1));
    const empty: BookingSummary = { bookings: 0, qty: 0, amount: 0, deliveredInPeriod: 0 };
    let pending = 2;
    const done = () => { if (--pending === 0) { this.loading.set(false); } };
    this.api.get<BookingSummary>('/dashboard/booking-summary', { from: todayIso, to: todayIso }).subscribe({
      next: (s) => { this.today.set(s); done(); }, error: () => { this.today.set(empty); done(); }
    });
    this.api.get<BookingSummary>('/dashboard/booking-summary', { from: monthStart, to: todayIso }).subscribe({
      next: (s) => { this.month.set(s); done(); }, error: () => { this.month.set(empty); done(); }
    });
  }

  protected fmt(n: number | undefined): string {
    return (n ?? 0).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  }
}
