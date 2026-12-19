import { Injectable, inject } from '@angular/core';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { BulkBookingRequest, BulkMode, BulkParseResponse, BulkRowCheck, BulkRowResult } from './bulk-booking.model';

/** Calls of `/shipments/bulk`: template, read the file, check rows, book rows. */
@Injectable({ providedIn: 'root' })
export class BulkBookingService {
  private readonly api = inject(ApiService);
  private readonly base = `${API.shipments}/bulk`;

  template(mode: BulkMode) {
    return this.api.getBlob(`${this.base}/template`, { mode });
  }

  parse(file: File, mode: BulkMode) {
    const body = new FormData();
    body.append('file', file);
    body.append('mode', mode);
    return this.api.post<BulkParseResponse>(`${this.base}/parse`, body);
  }

  validate(request: BulkBookingRequest) {
    return this.api.post<BulkRowCheck[]>(`${this.base}/validate`, request);
  }

  book(request: BulkBookingRequest) {
    return this.api.post<BulkRowResult[]>(`${this.base}/book`, request);
  }
}
