import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormControl } from '@angular/forms';
import { UiSelect } from './ui-select';

@Component({
  standalone: true,
  imports: [UiSelect],
  template: `<app-select [control]="control" [options]="options" />`
})
class Host {
  control = new FormControl<string | null>(null);
  options = [
    { value: 'a', label: 'Akola' }, { value: 'm', label: 'Mumbai' },
    { value: 'n', label: 'Nagpur' }, { value: 'p', label: 'Pune' }
  ];
}

describe('UiSelect search and pick', () => {
  function setup() {
    const f = TestBed.createComponent(Host);
    f.detectChanges();
    const input = f.nativeElement.querySelector('input') as HTMLInputElement;
    const options = () => Array.from(document.querySelectorAll('mat-option')).map((o) => o.textContent!.trim());
    const type = (text: string) => {
      input.focus();
      input.dispatchEvent(new Event('focusin'));
      input.value = text;
      input.dispatchEvent(new Event('input'));
      f.detectChanges();
    };
    return { f, input, options, type };
  }

  it('keeps the filtered list while focus moves to the option being clicked', async () => {
    const { f, input, options, type } = setup();
    type('nag');
    await f.whenStable(); f.detectChanges();
    expect(options()).toEqual(['Nagpur']);

    // Pressing an option takes focus off the box before the click arrives.
    input.dispatchEvent(new Event('blur'));
    f.detectChanges();
    expect(options()).toEqual(['Nagpur']);

    (document.querySelector('mat-option') as HTMLElement).click();
    f.detectChanges();
    expect(f.componentInstance.control.value).toBe('n');
    expect(input.value).toBe('Nagpur');
  });

  it('puts the chosen label back when the box is left without picking', async () => {
    const { f, input, type } = setup();
    f.componentInstance.control.setValue('p');
    type('xyz');
    await f.whenStable();
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true }));
    input.blur();
    input.dispatchEvent(new Event('blur'));
    f.detectChanges();
    expect(input.value).toBe('Pune');
    expect(f.componentInstance.control.value).toBe('p');
  });

  it('locks and unlocks with the control, even when the form does it silently', () => {
    TestBed.configureTestingModule({ providers: [provideNoopAnimations()] });
    const f = TestBed.createComponent(Host);
    f.detectChanges();
    const input = f.nativeElement.querySelector('input') as HTMLInputElement;

    f.componentInstance.control.disable({ emitEvent: false });
    f.detectChanges();
    expect(input.disabled).toBe(true);

    f.componentInstance.control.enable({ emitEvent: false });
    f.detectChanges();
    expect(input.disabled).toBe(false);
  });
});
