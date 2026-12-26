import { Injectable, inject } from '@angular/core';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { BoxRate, BoxRateImportResult, SaveBoxRateRequest } from '@core/models/customer-box-rate.model';

/** Per-box customer rate lists — mirrors CustomerBoxRateController one-to-one. */
@Injectable({ providedIn: 'root' })
export class CustomerBoxRateService {
  private readonly api = inject(ApiService);

  list(customerId: string) { return this.api.get<BoxRate[]>(API.customerBoxRates, { customerId }); }
  create(body: SaveBoxRateRequest) { return this.api.post<BoxRate>(API.customerBoxRates, body); }
  update(id: string, body: SaveBoxRateRequest) { return this.api.put<BoxRate>(`${API.customerBoxRates}/${id}`, body); }
  remove(id: string) { return this.api.delete<void>(`${API.customerBoxRates}/${id}`); }
  activate(id: string) { return this.api.patch<BoxRate>(`${API.customerBoxRates}/${id}/activate`, {}); }
  deactivate(id: string) { return this.api.patch<BoxRate>(`${API.customerBoxRates}/${id}/deactivate`, {}); }

  // ---- Excel import -------------------------------------------------------------
  template() { return this.api.getBlob(`${API.customerBoxRates}/template`); }
  preview(customerId: string, file: File) {
    return this.api.post<BoxRateImportResult>(`${API.customerBoxRates}/import/preview`, this.fileBody(customerId, file));
  }
  import(customerId: string, file: File) {
    return this.api.post<BoxRateImportResult>(`${API.customerBoxRates}/import`, this.fileBody(customerId, file));
  }
  private fileBody(customerId: string, file: File): FormData {
    const body = new FormData();
    body.append('file', file);
    body.append('customerId', customerId);
    return body;
  }
}
