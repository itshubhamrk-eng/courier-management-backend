import { ChangeDetectionStrategy, Component, inject, OnInit, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { NotificationService } from '@core/services/notification.service';
import { gstinError } from '@features/shipment/gst.util';
import { EwayBillApiMode, EwayBillConfigRequest, EwayBillConfigResponse, EwayBillConfigService } from '../ewaybill-config.service';

interface Draft extends EwayBillConfigRequest {
  id: string | null;
  apiPasswordConfigured: boolean;
  clientSecretConfigured: boolean;
  blockedReason: string | null;
  /** As last read from the server, to know whether anything is unsaved. */
  savedAs: string | null;
  test: { ok: boolean; message: string } | null;
}

/** What the card sends, as text. */
function content(d: EwayBillConfigRequest): string {
  return JSON.stringify([d.gstin, d.enabled, d.mode, d.gspProvider, d.transporterId, d.apiUsername, d.apiPassword, d.clientId, d.clientSecret]);
}

function blankDraft(): Draft {
  return { id: null, gstin: '', enabled: false, mode: 'PRODUCTION', gspProvider: '', transporterId: '', apiUsername: '',
    apiPassword: '', clientId: '', clientSecret: '', remarks: '', apiPasswordConfigured: false, clientSecretConfigured: false,
    blockedReason: null, savedAs: null, test: null };
}

function toDraft(r: EwayBillConfigResponse): Draft {
  const d: Draft = { id: r.id, gstin: r.gstin, enabled: r.enabled, mode: r.mode, gspProvider: r.gspProvider ?? '',
    transporterId: r.transporterId ?? '', apiUsername: r.apiUsername ?? '', apiPassword: '', clientId: r.clientId ?? '',
    clientSecret: '', remarks: r.remarks ?? '', apiPasswordConfigured: r.apiPasswordConfigured,
    clientSecretConfigured: r.clientSecretConfigured, blockedReason: r.blockedAt ? r.blockedReason || 'no reason given' : null,
    savedAs: null, test: null };
  return { ...d, savedAs: content(d) };
}

/**
 * The company's E-Way Bill GSP accounts, one per GSTIN (COMPANY_ADMIN only). Stored now;
 * live E-Way Bill generation through them comes with the GSP integration. Secrets are
 * write-only: the server only says whether each is set.
 */
@Component({
  selector: 'app-ewaybill-gsp-config',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="gsp">
      <div class="gsp__head">
        <span class="text-caption">E-Way Bill GSP accounts (one per GSTIN)</span>
        <button type="button" class="gsp__add" (click)="add()">+ Add GSTIN</button>
      </div>
      @if (!drafts().length) {
        <span class="text-caption">None yet. E-Way Bills stay in "pending" until an account is added and the GSP integration is live.</span>
      }
      @for (d of drafts(); track $index; let i = $index) {
        <div class="gsp__card">
          @if (d.blockedReason) {
            <p class="gsp__blocked" role="alert">The GSP refused this login ({{ d.blockedReason }}). No E-Way Bills are made until it is corrected.</p>
          }
          <div class="gsp__grid">
            <label>GSTIN<input class="gsp__i" maxlength="15" [value]="d.gstin" (input)="set(i, 'gstin', val($event))" placeholder="27AAPFU0939F1ZV" />
              @if (gstinErr(d.gstin); as e) { <span class="gsp__err">{{ e }}</span> }</label>
            <label>Mode
              <select class="gsp__i" (change)="set(i, 'mode', val($event))">
                <option value="SANDBOX" [selected]="d.mode === 'SANDBOX'">Sandbox</option>
                <option value="PRODUCTION" [selected]="d.mode === 'PRODUCTION'">Production</option>
              </select></label>
            <label>GSP provider<input class="gsp__i" maxlength="50" [value]="d.gspProvider" (input)="set(i, 'gspProvider', val($event))" /></label>
            <label>Transporter ID<input class="gsp__i" maxlength="15" [value]="d.transporterId" (input)="set(i, 'transporterId', val($event))" /></label>
            <label>API username<input class="gsp__i" maxlength="100" autocomplete="off" [value]="d.apiUsername" (input)="set(i, 'apiUsername', val($event))" /></label>
            <label>API password<input class="gsp__i" type="password" autocomplete="new-password" maxlength="200"
                   [placeholder]="d.apiPasswordConfigured ? 'Leave blank to keep existing' : ''" [value]="d.apiPassword" (input)="set(i, 'apiPassword', val($event))" /></label>
            <label>Client ID<input class="gsp__i" maxlength="255" autocomplete="off" [value]="d.clientId" (input)="set(i, 'clientId', val($event))" /></label>
            <label>Client secret<input class="gsp__i" type="password" autocomplete="new-password" maxlength="500"
                   [placeholder]="d.clientSecretConfigured ? 'Leave blank to keep existing' : ''" [value]="d.clientSecret" (input)="set(i, 'clientSecret', val($event))" /></label>
          </div>
          <label class="gsp__check"><input type="checkbox" [checked]="d.enabled" (change)="setEnabled(i, $event)" />
            <span>Enabled (needs username and password)</span></label>
          <div class="gsp__foot">
            <span class="text-caption">Password {{ d.apiPasswordConfigured ? 'saved' : 'not saved' }} · Client secret {{ d.clientSecretConfigured ? 'saved' : 'not saved' }}</span>
            <span class="gsp__btns">
            <button type="button" class="gsp__add" [disabled]="testing() !== null || unsaved(d)" [title]="unsaved(d) ? 'Save first' : ''" (click)="test(i)">
              {{ testing() === i ? 'Testing…' : 'Test connection' }}</button>
            <button type="button" class="dcw__save" [disabled]="saving() === i || !!gstinErr(d.gstin) || !d.gstin.trim()" (click)="save(i)">
              {{ saving() === i ? 'Saving…' : 'Save' }}</button>
            </span>
          </div>
          @if (d.test; as t) { <span [class.gsp__ok]="t.ok" [class.gsp__err]="!t.ok">{{ t.message }}</span> }
        </div>
      }
    </div>
  `,
  styles: [`
    .gsp{margin-top:12px;padding-top:12px;border-top:1px solid var(--surface-border);display:flex;flex-direction:column;gap:8px}
    .gsp__head{display:flex;justify-content:space-between;align-items:center}
    .gsp__add{border:1px dashed var(--surface-border);background:transparent;border-radius:8px;padding:4px 10px;cursor:pointer;color:var(--brand-600)}
    .gsp__card{border:1px solid var(--surface-border);border-radius:10px;padding:10px;display:flex;flex-direction:column;gap:8px}
    .gsp__grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:8px}
    .gsp__grid label{display:flex;flex-direction:column;gap:2px;font-size:13px;color:var(--content-muted)}
    .gsp__i{height:34px;padding:0 8px;border:1px solid var(--surface-border);border-radius:8px;background:var(--surface);color:var(--content-fg)}
    .gsp__err{color:var(--danger);font-size:12px}
    .gsp__add:disabled{opacity:.5;cursor:not-allowed}
    .gsp__ok{color:var(--success-700, #146c3c);font-size:14px}
    .gsp__blocked{margin:0;padding:8px 12px;border-radius:8px;background:var(--danger-bg);color:var(--danger)}
    .gsp__btns{display:flex;gap:8px;align-items:center}
    .gsp__check{display:flex;gap:8px;align-items:center}
    .gsp__foot{display:flex;justify-content:space-between;align-items:center;gap:8px}
    .dcw__save{height:34px;padding:0 14px;border-radius:8px;border:0;background:var(--brand-600);color:#fff;cursor:pointer}
    .dcw__save:disabled{opacity:.5;cursor:not-allowed}
  `]
})
export class EwayBillGspConfig implements OnInit {
  private readonly service = inject(EwayBillConfigService);
  private readonly notify = inject(NotificationService);

  protected readonly drafts = signal<Draft[]>([]);
  protected readonly saving = signal<number | null>(null);
  protected readonly testing = signal<number | null>(null);

  ngOnInit(): void {
    this.service.list().subscribe({
      next: (rows) => this.drafts.set(rows.map(toDraft)),
      error: () => { /* COMPANY_ADMIN only; nothing to show otherwise. */ }
    });
  }

  protected val(e: Event): string { return (e.target as HTMLInputElement | HTMLSelectElement).value; }
  protected gstinErr(v: string): string | null { return gstinError(v); }

  protected add(): void { this.drafts.update((ds) => [...ds, blankDraft()]); }

  protected set(i: number, key: keyof Draft, v: string): void {
    this.drafts.update((ds) => ds.map((d, j) => (j === i ? { ...d, [key]: key === 'mode' ? v as EwayBillApiMode : v } : d)));
  }

  protected setEnabled(i: number, e: Event): void {
    const on = (e.target as HTMLInputElement).checked;
    this.drafts.update((ds) => ds.map((d, j) => (j === i ? { ...d, enabled: on } : d)));
  }

  protected unsaved(d: Draft): boolean { return !d.id || content(d) !== d.savedAs; }

  protected test(i: number): void {
    const id = this.drafts()[i].id;
    if (!id) return;
    const show = (test: { ok: boolean; message: string }) => {
      this.testing.set(null);
      this.drafts.update((ds) => ds.map((x) => (x.id === id ? { ...x, test, blockedReason: test.ok ? null : x.blockedReason } : x)));
    };
    this.testing.set(i);
    this.service.test(id).subscribe({
      next: show,
      error: (err: HttpErrorResponse) => show({ ok: false, message: err.error?.message ?? 'Could not test the connection.' })
    });
  }

  protected save(i: number): void {
    const d = this.drafts()[i];
    const body: EwayBillConfigRequest = {
      gstin: d.gstin.trim().toUpperCase(), enabled: d.enabled, mode: d.mode,
      gspProvider: d.gspProvider?.trim() || null, transporterId: d.transporterId?.trim() || null,
      apiUsername: d.apiUsername?.trim() || null, apiPassword: d.apiPassword || null,
      clientId: d.clientId?.trim() || null, clientSecret: d.clientSecret || null, remarks: d.remarks?.trim() || null
    };
    this.saving.set(i);
    (d.id ? this.service.update(d.id, body) : this.service.create(body)).subscribe({
      next: (r) => {
        this.saving.set(null);
        this.drafts.update((ds) => ds.map((x, j) => (j === i ? toDraft(r) : x)));
        this.notify.success(`E-Way Bill settings saved for ${r.gstin}`);
      },
      error: (err: HttpErrorResponse) => {
        this.saving.set(null);
        this.notify.error(err.error?.message ?? 'Could not save the E-Way Bill settings.');
      }
    });
  }
}
