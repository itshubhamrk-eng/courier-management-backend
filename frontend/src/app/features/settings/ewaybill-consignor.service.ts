import { Injectable, inject } from '@angular/core';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';

export interface EwayBillConsignorRequest {
  gstin: string;
  name: string;
  authorised: boolean;
  /** Needed when `authorised`. */
  authorisedOn: string | null;
  authorisedNote: string | null;
  eInvoiceEnabled: boolean;
}

/** Mirrors backend `EwayBillConsignorResponse`. */
export interface EwayBillConsignor extends EwayBillConsignorRequest { id: string; }

/** Customers whose E-Way Bills may be made automatically. COMPANY_ADMIN only. */
@Injectable({ providedIn: 'root' })
export class EwayBillConsignorService {
  private readonly api = inject(ApiService);

  list() { return this.api.get<EwayBillConsignor[]>(API.ewayBillConsignors); }
  create(body: EwayBillConsignorRequest) { return this.api.post<EwayBillConsignor>(API.ewayBillConsignors, body); }
  update(id: string, body: EwayBillConsignorRequest) { return this.api.put<EwayBillConsignor>(`${API.ewayBillConsignors}/${id}`, body); }
}
