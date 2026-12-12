import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatIconModule } from '@angular/material/icon';
import {
  ActionState, CRUD_ACTIONS, CrudAction, MenuPermissionNode, TickBox, flattenLeaves, hasAction
} from '@core/models/menu-permission.model';

/** Bubbled up when a single leaf's single checkbox changes. */
export interface PermissionToggle { menuItemId: string; action: TickBox; checked: boolean; }
/** Bubbled up by a "select all" checkbox — every available action of every leaf under it. */
export interface PermissionToggleMany { menuItemIds: string[]; checked: boolean; }

/**
 * One node of the menu tree, recursive — unlimited depth, same component renders every
 * level. A grouping node (no module) shows only its title, chevron and a "select all"
 * checkbox that cascades to every leaf beneath it; a leaf shows the four CRUD checkboxes,
 * each disabled/blank when its module has no such action, and marked "Custom" the moment
 * its live value differs from the role default — the parent owns all state, this only
 * reflects it and emits what changed.
 */
@Component({
  selector: 'app-menu-permission-node',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatCheckboxModule, MatIconModule, MenuPermissionNodeComponent],
  template: `
    <li class="node" [style.--depth]="depth()">
      <div class="node__row" [class.node__row--group]="isGroup()">
        <mat-checkbox class="node__all" [checked]="locked() || allChecked()" [disabled]="locked()"
                      [indeterminate]="!locked() && someChecked()"
                      (change)="toggleMany.emit({ menuItemIds: leafIds(), checked: $event.checked })"
                      [attr.aria-label]="'Select all under ' + node().title" />

        @if (hasChildren()) {
          <button type="button" class="node__chevron" (click)="expandToggle.emit(node().id)"
                  [attr.aria-expanded]="isExpanded()">
            <mat-icon>{{ isExpanded() ? 'expand_more' : 'chevron_right' }}</mat-icon>
          </button>
        } @else {
          <span class="node__chevron node__chevron--spacer"></span>
        }

        <span class="node__title">{{ node().title }}</span>

        @if (!isGroup()) {
          <div class="node__actions">
            @for (action of actions; track action) {
              @if (available(action)) {
                <label class="node__action" [class.node__action--custom]="isCustom(action)">
                  <mat-checkbox [checked]="value(action)" [disabled]="locked()"
                                (change)="toggle.emit({ menuItemId: node().id, action, checked: $event.checked })" />
                  <span>{{ action }}</span>
                  @if (isCustom(action)) { <span class="node__custom-dot" title="Overrides the role default"></span> }
                </label>
              } @else {
                <span class="node__action node__action--na">{{ action }}</span>
              }
            }
            @if (hasDownload()) {
              <label class="node__action node__action--wide" [class.node__action--custom]="isCustom('DOWNLOAD')"
                     title="Excel / CSV export and file downloads. Printing follows Read.">
                <mat-checkbox [checked]="value('DOWNLOAD')" [disabled]="locked()"
                              (change)="toggle.emit({ menuItemId: node().id, action: 'DOWNLOAD', checked: $event.checked })" />
                <span>DOWNLOAD</span>
                @if (isCustom('DOWNLOAD')) { <span class="node__custom-dot" title="Overrides the role default"></span> }
              </label>
            }
          </div>
        }
      </div>

      @if (hasChildren() && isExpanded()) {
        <ul class="node__children">
          @for (child of node().children; track child.id) {
            <app-menu-permission-node [node]="child" [pending]="pending()" [expanded]="expanded()" [keyBy]="keyBy()"
                                       [locked]="locked()"
                                       [depth]="depth() + 1" (toggle)="toggle.emit($event)"
                                       (toggleMany)="toggleMany.emit($event)" (expandToggle)="expandToggle.emit($event)" />
          }
        </ul>
      }
    </li>
  `,
  styles: [`
    .node { list-style:none; }
    .node__row { display:flex; align-items:center; gap:6px; padding:6px 8px 6px calc(8px + var(--depth) * 22px);
      border-radius:8px; }
    .node__row:hover { background:var(--surface-muted); }
    .node__row--group { font-weight:600; }
    .node__all { flex:0 0 auto; }
    .node__chevron { flex:0 0 auto; width:24px; height:24px; border:0; background:transparent; cursor:pointer;
      display:grid; place-items:center; color:var(--content-muted); padding:0; }
    .node__chevron mat-icon { font-size:22px; width:19px; height:19px; }
    .node__chevron--spacer { visibility:hidden; }
    .node__title { flex:1; font:500 16px var(--font-sans); color:var(--content-fg); min-width:0;
      overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
    .node__actions { display:flex; align-items:center; gap:14px; flex:0 0 auto; }
    .node__action { display:flex; align-items:center; gap:2px; font:600 14px var(--font-sans);
      color:var(--content-muted); min-width:70px; position:relative; }
    .node__action--wide { min-width:112px; }
    .node__action--custom { color:var(--brand-700); }
    .node__action--na { min-width:70px; text-align:left; color:var(--surface-border); font:600 14px var(--font-sans); padding-left:26px; }
    .node__custom-dot { width:6px; height:6px; border-radius:50%; background:var(--brand-500); margin-left:2px; }
    .node__children { list-style:none; margin:0; padding:0; }
  `]
})
export class MenuPermissionNodeComponent {
  readonly node = input.required<MenuPermissionNode>();
  readonly pending = input.required<Map<string, ActionState>>();
  readonly expanded = input.required<ReadonlySet<string>>();
  readonly depth = input(0);
  /** 'menu' = state is per menu item (a user's ticks); 'module' = shared by every menu on a module (a role). */
  readonly keyBy = input<'module' | 'menu'>('module');

  /** Every box ticked and not editable (an admin always has everything). */
  readonly locked = input(false);

  readonly toggle = output<PermissionToggle>();
  readonly toggleMany = output<PermissionToggleMany>();
  readonly expandToggle = output<string>();

  readonly actions = CRUD_ACTIONS;

  readonly isGroup = computed(() => !this.node().module);
  readonly hasChildren = computed(() => this.node().children.length > 0);
  readonly isExpanded = computed(() => this.expanded().has(this.node().id));

  readonly leaves = computed(() => flattenLeaves(this.node()));
  readonly leafIds = computed(() => this.leaves().map((l) => l.id));

  private keyOf(n: MenuPermissionNode): string | null {
    return this.keyBy() === 'menu' ? (n.module ? n.id : null) : n.module;
  }

  private state(): ActionState | undefined {
    const key = this.keyOf(this.node());
    return key ? this.pending().get(key) : undefined;
  }

  available(action: CrudAction): boolean {
    return hasAction(this.node().roleDefault, action);
  }

  /** The Download box: a per-menu tick, so only where state is kept per menu. */
  readonly hasDownload = computed(() => this.keyBy() === 'menu' && !this.isGroup());

  value(action: TickBox): boolean {
    return this.locked() || (this.state()?.[action] ?? false);
  }

  isCustom(action: TickBox): boolean {
    const state = this.state();
    if (!state || this.locked()) return false;
    const roleDefault = action === 'DOWNLOAD'
      ? this.node().tickRoleDefault?.DOWNLOAD === true
      : this.node().roleDefault[action] === true;
    return (state[action] ?? false) !== roleDefault;
  }

  /** Every box of every leaf under this node, as ticked / not. */
  private cells(): boolean[] {
    const p = this.pending();
    const perMenu = this.keyBy() === 'menu';
    return this.leaves().flatMap((leaf) => {
      const key = this.keyOf(leaf);
      const state = key ? p.get(key) : undefined;
      const boxes: TickBox[] = this.actions.filter((a) => hasAction(leaf.roleDefault, a));
      if (perMenu) boxes.push('DOWNLOAD');
      return boxes.map((a) => state?.[a] === true);
    });
  }

  /** Across every leaf under this node, every available box currently checked. */
  readonly allChecked = computed(() => {
    const cells = this.cells();
    return cells.length > 0 && cells.every(Boolean);
  });

  readonly someChecked = computed(() => {
    const cells = this.cells();
    const checkedCount = cells.filter(Boolean).length;
    return checkedCount > 0 && checkedCount < cells.length;
  });
}
