import { DestroyRef, Directive, ElementRef, inject, output } from '@angular/core';

/** Fires `appScrollEnd` each time its element scrolls into view — put it on an empty marker
 *  after a list to load the next page as the user reaches the end. Does nothing where the
 *  browser has no IntersectionObserver (pair it with a "Show more" button). */
@Directive({ selector: '[appScrollEnd]', standalone: true })
export class ScrollEndDirective {
  readonly appScrollEnd = output<void>();

  constructor() {
    if (typeof IntersectionObserver === 'undefined') return;
    const observer = new IntersectionObserver(
      (entries) => { if (entries.some((e) => e.isIntersecting)) this.appScrollEnd.emit(); },
      { rootMargin: '200px' }
    );
    observer.observe(inject(ElementRef).nativeElement);
    inject(DestroyRef).onDestroy(() => observer.disconnect());
  }
}
