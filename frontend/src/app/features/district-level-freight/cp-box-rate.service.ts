import { Injectable, inject } from '@angular/core';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { CpBoxRate, CpBoxRateImportResult, SaveCpBoxRateRequest } from '@core/models/cp-box-rate.model';

/** Per-box CP rate lists — mirrors CpBoxRateController one-to-one. */
@Injectable({ providedIn: 'root' })
export class CpBoxRateService {
  private readonly api = inject(ApiService);

  list(branchId: string) { return this.api.get<CpBoxRate[]>(API.cpBoxRates, { branchId }); }
  create(body: SaveCpBoxRateRequest) { return this.api.post<CpBoxRate>(API.cpBoxRates, body); }
  update(id: string, body: SaveCpBoxRateRequest) { return this.api.put<CpBoxRate>(`${API.cpBoxRates}/${id}`, body); }
  remove(id: string) { return this.api.delete<void>(`${API.cpBoxRates}/${id}`); }
  activate(id: string) { return this.api.patch<CpBoxRate>(`${API.cpBoxRates}/${id}/activate`, {}); }
  deactivate(id: string) { return this.api.patch<CpBoxRate>(`${API.cpBoxRates}/${id}/deactivate`, {}); }

  // ---- Excel import -------------------------------------------------------------
  template() { return this.api.getBlob(`${API.cpBoxRates}/template`); }
  preview(branchId: string, file: File) {
    return this.api.post<CpBoxRateImportResult>(`${API.cpBoxRates}/import/preview`, this.fileBody(branchId, file));
  }
  import(branchId: string, file: File) {
    return this.api.post<CpBoxRateImportResult>(`${API.cpBoxRates}/import`, this.fileBody(branchId, file));
  }
  private fileBody(branchId: string, file: File): FormData {
    const body = new FormData();
    body.append('file', file);
    body.append('branchId', branchId);
    return body;
  }
}
