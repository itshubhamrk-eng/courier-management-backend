import { ComponentFixture, TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { MatDialogRef } from '@angular/material/dialog';
import { of } from 'rxjs';
import { NotificationService } from '@core/services/notification.service';
import { D2dFreightService } from '../d2d-freight.service';
import { D2dFreightImportDialog } from './d2d-freight-import-dialog';

describe('D2dFreightImportDialog', () => {
  let fixture: ComponentFixture<D2dFreightImportDialog>;
  let dialog: D2dFreightImportDialog;
  const summary = {
    dryRun: true, totalDataRows: 2, succeeded: 1, failed: 1,
    rows: [
      { rowNumber: 2, fromStation: 'Pune', district: 'Goa', state: 'Goa', outcome: 'WOULD_CREATE', message: null },
      { rowNumber: 3, fromStation: 'Pune', district: 'Atlantis', state: null, outcome: 'ERROR', message: 'No district or state matches "Atlantis".' }
    ]
  };
  const importPreview = vi.fn();
  const commit = vi.fn();
  const file = new File(['x'], 'rates.xlsx');
  const text = (selector: string) =>
    Array.from((fixture.nativeElement as HTMLElement).querySelectorAll(selector), (e) => e.textContent!.trim());

  beforeEach(() => {
    importPreview.mockReset().mockReturnValue(of(summary));
    commit.mockReset().mockReturnValue(of({ ...summary, dryRun: false }));
    TestBed.configureTestingModule({
      imports: [D2dFreightImportDialog],
      providers: [
        provideNoopAnimations(),
        { provide: MatDialogRef, useValue: { close: vi.fn() } },
        { provide: D2dFreightService, useValue: { importPreview, import: commit } },
        { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } }
      ]
    });
    fixture = TestBed.createComponent(D2dFreightImportDialog);
    dialog = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('showsRowErrorsFromPreview', () => {
    dialog.file.set(file);
    dialog.preview();
    fixture.detectChanges();

    expect(importPreview).toHaveBeenCalledWith(file);
    expect(text('thead th')).toEqual(['Row', 'From District', 'To', 'Outcome', 'Message']);
    expect(text('tbody tr.err td')).toEqual(['3', 'Pune', 'Atlantis', 'ERROR', 'No district or state matches "Atlantis".']);
  });

  it('commits the previewed file', () => {
    dialog.file.set(file);
    dialog.preview();
    dialog.commit();
    expect(commit).toHaveBeenCalledWith(file);
  });
});
