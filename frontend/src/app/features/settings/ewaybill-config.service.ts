import { Injectable, inject } from '@angular/core';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';

export type EwayBillApiMode = 'SANDBOX' | 'PRODUCTION';

/** Mirrors backend `CompanyEwayBillConfigResponse`: never carries the password or client secret. */
export interface EwayBillConfigResponse {
  id: string;
  gstin: string;
  enabled: boolean;
  mode: EwayBillApiMode;
  gspProvider: string | null;
  transporterId: string | null;
  apiUsername: string | null;
  apiPasswordConfigured: boolean;
  clientId: string | null;
  clientSecretConfigured: boolean;
  remarks: string | null;
}

/** A blank `apiPassword` / `clientSecret` keeps the stored one. */
export interface EwayBillConfigRequest {
  gstin: string;
  enabled: boolean;
  mode: EwayBillApiMode;
  gspProvider?: string | null;
  transporterId?: string | null;
  apiUsername?: string | null;
  apiPassword?: string | null;
  clientId?: string | null;
  clientSecret?: string | null;
  remarks?: string | null;
}

@Injectable({ providedIn: 'root' })
export class EwayBillConfigService {
  private readonly api = inject(ApiService);

  list() { return this.api.get<EwayBillConfigResponse[]>(API.companyEwayBillConfig); }
  create(body: EwayBillConfigRequest) { return this.api.post<EwayBillConfigResponse>(API.companyEwayBillConfig, body); }
  update(id: string, body: EwayBillConfigRequest) {
    return this.api.put<EwayBillConfigResponse>(`${API.companyEwayBillConfig}/${id}`, body);
  }
}
