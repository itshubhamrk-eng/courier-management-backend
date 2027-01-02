import { Injectable, inject } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';

/** Toasts. Success/info/error styling via panelClass so the palette stays in SCSS. */
@Injectable({ providedIn: 'root' })
export class NotificationService {
  private readonly snack = inject(MatSnackBar);

  success(msg: string) { this.show(msg, 'toast-success'); }
  info(msg: string) { this.show(msg, 'toast-info'); }
  warn(msg: string) { this.show(msg, 'toast-warn', 5000); }
  /** Long reasons stay up longer, so they can be read. */
  error(msg: string) { this.show(msg, 'toast-error', Math.min(15000, Math.max(6000, msg.length * 80))); }

  private show(message: string, panelClass: string, duration = 3500) {
    this.snack.open(message, 'Dismiss', {
      duration, panelClass, horizontalPosition: 'right', verticalPosition: 'top'
    });
  }
}
