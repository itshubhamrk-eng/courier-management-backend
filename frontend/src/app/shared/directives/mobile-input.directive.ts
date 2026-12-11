import { Directive, ElementRef, HostListener, inject } from '@angular/core';
import { NgControl } from '@angular/forms';
import { cleanMobile } from '../utils/mobile.util';

/** On a plain `<input>`: a mobile number field — digits only, at most 10, numeric keypad on
 *  phones. Typed or pasted text is cleaned as it arrives and the form control kept in step. */
@Directive({
  selector: 'input[appMobile]',
  standalone: true,
  // No maxlength: the browser would cut a paste like "+91 98765 43210" to its first 10
  // characters before the clean-up runs. The clean-up itself stops at 10 digits.
  host: { inputmode: 'numeric', autocomplete: 'off' }
})
export class MobileInputDirective {
  private readonly el = inject<ElementRef<HTMLInputElement>>(ElementRef);
  private readonly ngControl = inject(NgControl, { optional: true, self: true });

  @HostListener('input')
  onInput(): void {
    const el = this.el.nativeElement;
    const clean = cleanMobile(el.value);
    if (clean === el.value) return;
    el.value = clean;
    this.ngControl?.control?.setValue(clean);
  }
}
