import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { vi } from 'vitest';
import { ScrollEndDirective } from './scroll-end.directive';

@Component({ standalone: true, imports: [ScrollEndDirective], template: `<div (appScrollEnd)="hits = hits + 1"></div>` })
class Host { hits = 0; }

describe('ScrollEndDirective', () => {
  let callback: (entries: { isIntersecting: boolean }[]) => void;
  const disconnect = vi.fn();

  beforeEach(() => {
    disconnect.mockClear();
    vi.stubGlobal('IntersectionObserver', class {
      constructor(cb: typeof callback) { callback = cb; }
      observe() { /* noop */ }
      disconnect() { disconnect(); }
    });
  });
  afterEach(() => vi.unstubAllGlobals());

  it('fires when the element scrolls into view, not when it leaves', () => {
    const f = TestBed.createComponent(Host);
    f.detectChanges();
    callback([{ isIntersecting: false }]);
    expect(f.componentInstance.hits).toBe(0);
    callback([{ isIntersecting: true }]);
    expect(f.componentInstance.hits).toBe(1);
  });

  it('stops watching when the element goes away', () => {
    const f = TestBed.createComponent(Host);
    f.detectChanges();
    f.destroy();
    expect(disconnect).toHaveBeenCalled();
  });
});
