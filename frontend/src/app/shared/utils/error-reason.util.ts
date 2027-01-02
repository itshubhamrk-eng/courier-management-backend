import { HttpErrorResponse } from '@angular/common/http';
import { AbstractControl, FormArray, FormControl, FormGroup } from '@angular/forms';

/** What to tell the user when the server gave no reason of its own. */
function fallbackReason(status: number, saving: boolean): string {
  // The request may have reached the server before the answer was lost: a blind retry could save it twice.
  if (saving && (status === 0 || status === 502 || status === 504)) {
    return 'No answer from the server. It may already be saved: check the list before trying again.';
  }
  if (status === 0) return 'Cannot reach the server. Check your internet connection and try again.';
  if (status === 401) return 'Your session has ended. Please sign in again.';
  if (status === 403) return 'You do not have permission to perform this action. Ask your company admin for access.';
  if (status === 404) return 'This record was not found. It may have been deleted.';
  if (status === 408 || status === 504) return 'The server took too long to answer. Check whether it was saved before trying again.';
  if (status === 413) return 'The file is too large. Choose a smaller file.';
  if (status === 429) return 'Too many tries. Wait a minute and try again.';
  if (status === 502 || status === 503) return 'The server is restarting. Try again in a few minutes.';
  if (status >= 500) return 'Something went wrong on the server. Try again; if it repeats, tell support.';
  return `The server refused this request (${status}).`;
}

interface Envelope { message?: unknown; errors?: unknown; requestId?: unknown }

/** One clear reason for a failed request. Never empty. `saving`: the request could have changed data. */
export function describeHttpError(err: HttpErrorResponse, body: unknown = err.error, saving = false): string {
  const env: Envelope = body && typeof body === 'object' ? body as Envelope : {};
  let message = typeof env.message === 'string' ? env.message.trim() : '';
  const fields = Array.isArray(env.errors) ? env.errors as { field: string; message: string }[] : [];
  // The server names the field itself; only its old bare message needs the field list added.
  if (fields.length && (!message || message === 'Request validation failed')) {
    message = fields.map((e) => /^[A-Z]/.test(e.message) ? e.message : `${fieldLabel(e.field)} ${e.message}`).join('; ');
  }
  const reason = message || fallbackReason(err.status, saving);
  // The reference finds the exact line in the server log.
  const ref = err.status >= 500 && typeof env.requestId === 'string' && !reason.includes('(Reference ') ? ` (Reference ${env.requestId.slice(0, 8)})` : '';
  return reason + ref;
}

/** The reason carried by a failed request, or null when `err` is not one. */
export function reasonOf(err: unknown): string | null {
  if (!(err instanceof HttpErrorResponse)) {
    const message = (err as { error?: { message?: unknown } } | null)?.error?.message;
    return typeof message === 'string' && message ? message : null;
  }
  return describeHttpError(err);
}

/** "Export failed. Cannot reach the server…" */
export function withReason(what: string, err: unknown): string {
  const reason = reasonOf(err);
  return reason ? `${what} ${reason}` : what;
}

/** `missing` when the server says the record does not exist, otherwise the real reason. */
export function notFoundOr(missing: string, err: unknown): string {
  return err instanceof HttpErrorResponse && err.status !== 404 ? describeHttpError(err) : missing;
}

/** `bookingBranchId` gives "Booking branch". */
export function fieldLabel(name: string): string {
  const last = name.split('.').pop() ?? name;
  const words = last.replace(/\[\d*]/g, '').replace(/([a-z0-9])([A-Z])/g, '$1 $2').replace(/ ids?$/i, '').toLowerCase().trim();
  return words ? words[0].toUpperCase() + words.slice(1) : name;
}

function problemOf(control: AbstractControl): string {
  const e = control.errors ?? {};
  if (e['required']) return 'is required';
  if (e['email']) return 'is not a valid email';
  if (e['minlength']) return `needs at least ${e['minlength'].requiredLength} characters`;
  if (e['maxlength']) return `can have at most ${e['maxlength'].requiredLength} characters`;
  if (e['min']) return `must be ${e['min'].min} or more`;
  if (e['max']) return `must be ${e['max'].max} or less`;
  return 'is not valid';
}

function collect(control: AbstractControl, name: string, out: string[], labels: Record<string, string>, row = ''): void {
  if (control.disabled || control.valid) return;
  if (control instanceof FormGroup || control instanceof FormArray) {
    for (const [key, child] of Object.entries(control.controls) as [string, AbstractControl][]) {
      if (control instanceof FormArray) collect(child, name, out, labels, ` (row ${Number(key) + 1})`);
      else collect(child, key, out, labels, row);
    }
    // A rule across fields (e.g. "to must be after from") that wrote its own sentence.
    for (const v of Object.values(control.errors ?? {})) if (typeof v === 'string') out.push(v + row);
    return;
  }
  const own = Object.values(control.errors ?? {}).find((v) => typeof v === 'string') as string | undefined;
  out.push(own ? own + row : `${labels[name] ?? fieldLabel(name)}${row} ${problemOf(control as FormControl)}`);
}

/** Controls whose name in the code is not the name on the screen. */
const SCREEN_NAMES: Record<string, string> = {
  deliveryPersonName: 'Driver name', deliveryPersonMobile: 'Driver contact no.', trackingNumber: 'Shipment No.',
  subTransactionType: 'Reason', targetStatus: 'New status', cft: 'CFT', minChargeableWeightKg: 'Minimum chargeable weight (kg)',
  planType: 'Tier', gstNumber: 'GST number', gstin: 'GSTIN', panNumber: 'PAN number'
};

/** Why a form cannot be saved: "Name is required; Mobile is not valid". */
export function formProblems(form: AbstractControl, labels: Record<string, string> = {}): string {
  const out: string[] = [];
  collect(form, 'Form', out, { ...SCREEN_NAMES, ...labels });
  const unique = [...new Set(out.map((t) => t.replace(/\.$/, '')))];
  if (!unique.length) return 'Check the highlighted fields.';
  return unique.slice(0, 4).join('; ') + (unique.length > 4 ? `; and ${unique.length - 4} more` : '') + '.';
}
