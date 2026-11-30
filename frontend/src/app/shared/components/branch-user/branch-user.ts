import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, of } from 'rxjs';
import { MasterDataService } from '@features/masters/master-data.service';

/** First and last name of a branch's own user, looked up by branch code (or id) from the
 *  cached branch directory — for screens whose own DTO carries only `branchName`/`branchCode`.
 *  Renders nothing when the branch is unknown (e.g. inactive, so absent from the directory). */
@Component({
  selector: 'app-branch-user',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `@if (name(); as n) { <span class="bu">{{ n }}</span> }`,
  styles: [`.bu { display:block; font:400 13px var(--font-sans); color:var(--content-muted); }`]
})
export class BranchUser {
  readonly code = input<string | null | undefined>(null);
  readonly id = input<string | null | undefined>(null);

  private readonly directory = toSignal(
    inject(MasterDataService).branchDirectory().pipe(catchError(() => of([]))),
    { initialValue: [] });

  protected readonly name = computed(() => {
    const code = this.code();
    const id = this.id();
    if (!code && !id) return null;
    const hit = this.directory().find((b) => (id ? b.id === id : b.branchCode === code));
    return hit?.branchUserName ?? null;
  });
}
