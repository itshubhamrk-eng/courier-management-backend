import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { UiSelectValue } from './ui-select-value';

@Component({
  standalone: true,
  imports: [UiSelectValue],
  template: `<app-select-value [value]="value()" [options]="opts" [allowEmpty]="true" (valueChange)="picked.push($event)" />`
})
class Host {
  value = signal<string | null>('B');
  opts = [{ value: 'A', label: 'Alpha' }, { value: 'B', label: 'Beta' }];
  picked: string[] = [];
}

describe('UiSelectValue', () => {
  function create() {
    TestBed.configureTestingModule({ providers: [provideNoopAnimations()] });
    const f = TestBed.createComponent(Host);
    f.detectChanges();
    return f;
  }
  const inner = (f: ReturnType<typeof create>) =>
    (f.debugElement.children[0].componentInstance as unknown as { ctl: { value: unknown; setValue(v: unknown): void } }).ctl;

  it('shows the given value without reporting a change', () => {
    const f = create();
    expect(inner(f).value).toBe('B');
    expect(f.componentInstance.picked).toEqual([]);
    expect((f.nativeElement.querySelector('input') as HTMLInputElement).value).toBe('Beta');
  });

  it('follows a new value from the parent, still without reporting', () => {
    const f = create();
    f.componentInstance.value.set('A');
    f.detectChanges();
    expect(inner(f).value).toBe('A');
    expect(f.componentInstance.picked).toEqual([]);
  });

  it("reports the user's pick, with '' for the empty choice", () => {
    const f = create();
    inner(f).setValue('A');
    inner(f).setValue(null);
    expect(f.componentInstance.picked).toEqual(['A', '']);
  });
});
