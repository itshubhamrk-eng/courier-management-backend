import { TestBed } from '@angular/core/testing';
import { describe, expect, it, vi } from 'vitest';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { ActivatedRoute, Router } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { of } from 'rxjs';
import { PermissionService } from '@core/auth/permission.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { BranchView } from './branch-view';
import { BranchService } from './branch.service';

describe('BranchView — CP rate level', () => {
  function rows(branch: object): string[] {
    TestBed.configureTestingModule({
      imports: [BranchView],
      providers: [
        provideNoopAnimations(),
        { provide: BranchService, useValue: {
          get: () => of({ id: 'b-1', branchName: 'Pune CP', status: 'ACTIVE', ...branch }),
          managers: () => of([])
        } },
        { provide: PermissionService, useValue: { canAccess: () => false } },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: NotificationService, useValue: {} },
        { provide: DialogService, useValue: {} },
        { provide: MatDialog, useValue: {} },
        { provide: Router, useValue: {} },
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => 'b-1' } } } }
      ]
    });
    const fixture = TestBed.createComponent(BranchView);
    fixture.detectChanges();
    return Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('.kv dt'),
      (dt) => `${dt.textContent?.trim()}: ${dt.nextElementSibling?.textContent?.trim()}`);
  }

  it('shows rate level and home district for a CP', () => {
    const shown = rows({ branchType: 'CP', rateLevel: 'DISTRICT', homeDistrictName: 'Pune' });
    expect(shown).toContain('Rate level: District');
    expect(shown).toContain('Home district: Pune');
  });

  it('hides them for other branch types', () => {
    const shown = rows({ branchType: 'HUB', rateLevel: 'SELF' });
    expect(shown.filter((r) => r.startsWith('Rate level') || r.startsWith('Home district'))).toEqual([]);
  });

  it('shows the rate type for a per-box CP', () => {
    expect(rows({ branchType: 'CP', rateType: 'PER_BOX' })).toContain('Rate type: Per Box');
  });

  it('shows Per Kg for a per-kg CP', () => {
    expect(rows({ branchType: 'CP', rateType: 'PER_KG' })).toContain('Rate type: Per Kg');
  });

  it('hides the rate type for other branch types', () => {
    const shown = rows({ branchType: 'BRANCH', rateType: 'PER_KG' });
    expect(shown.filter((r) => r.startsWith('Rate type'))).toEqual([]);
  });
});
