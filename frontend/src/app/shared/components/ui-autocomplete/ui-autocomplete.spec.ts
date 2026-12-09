import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormControl } from '@angular/forms';
import { UiAutocomplete } from './ui-autocomplete';

@Component({
  standalone: true,
  imports: [UiAutocomplete],
  template: `<app-autocomplete [control]="control" [options]="options" />`
})
class Host {
  control = new FormControl<string | null>(null);
  options = [
    { value: 'a', label: 'Akola' }, { value: 'm', label: 'Mumbai' },
    { value: 'n', label: 'Nagpur' }, { value: 'p', label: 'Pune' }
  ];
}

describe('UiAutocomplete search and pick', () => {
  function setup() {
    const f = TestBed.createComponent(Host);
    f.detectChanges();
    const input = f.nativeElement.querySelector('input') as HTMLInputElement;
    const options = () => Array.from(document.querySelectorAll('mat-option')).map((o) => o.textContent!.trim());
    const type = async (text: string) => {
      input.focus();
      input.dispatchEvent(new Event('focus'));
      input.dispatchEvent(new Event('focusin'));
      input.value = text;
      input.dispatchEvent(new Event('input'));
      f.detectChanges();
      await f.whenStable(); f.detectChanges();
    };
    return { f, input, options, type };
  }

  it('picks the option clicked after searching', async () => {
    const { f, input, options, type } = setup();
    await type('nag');
    expect(options()).toEqual(['Nagpur']);
    input.dispatchEvent(new Event('blur'));
    f.detectChanges();
    expect(options()).toEqual(['Nagpur']);
    (document.querySelector('mat-option') as HTMLElement).click();
    f.detectChanges();
    expect(f.componentInstance.control.value).toBe('n');
    expect(input.value).toBe('Nagpur');
  });

  it('never keeps half-typed text as the value', async () => {
    const { f, input, type } = setup();
    f.componentInstance.control.setValue('p');
    await type('xyz');
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true }));
    input.blur();
    input.dispatchEvent(new Event('blur'));
    f.detectChanges();
    expect(f.componentInstance.control.value).toBe('p');
    expect(input.value).toBe('Pune');
  });
});
