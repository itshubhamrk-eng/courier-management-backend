import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { ActingBranchService } from '@core/services/acting-branch.service';
import { MasterDataService } from '@features/masters/master-data.service';
import { ActAsBranch } from './act-as-branch';

describe('ActAsBranch', () => {
  it('acts only on a picked branch or a cleared field, never on typed text', () => {
    const set = vi.fn();
    TestBed.configureTestingModule({
      providers: [
        { provide: ActingBranchService, useValue: { canAct: () => true, acting: () => null, set } },
        { provide: MasterDataService, useValue: { branchDirectory: () => of([{ id: 'b1', branchName: 'Pune', branchCode: 'PUN', branchType: 'BRANCH' }]) } }
      ]
    });
    const f = TestBed.createComponent(ActAsBranch);
    f.detectChanges();
    f.componentInstance.control.setValue('Pun');
    expect(set).not.toHaveBeenCalled();
    f.componentInstance.control.setValue('b1');
    expect(set).toHaveBeenLastCalledWith('b1');
    f.componentInstance.control.setValue('');
    expect(set).toHaveBeenLastCalledWith(null);
  });
});
