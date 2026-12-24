import { Injectable, inject } from '@angular/core';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { PageQuery } from '@core/models/page.model';
import { D2dFreight, SaveDistrictToDistrictFreightRequest } from '@core/models/district-to-district-freight.model';
import { ImportSummaryResponse } from '@core/models/district-level-freight.model';

/** Talks to /api/v1/district-to-district-freight, one method per endpoint. */
@Injectable({ providedIn: 'root' })
export class D2dFreightService {
  private readonly api = inject(ApiService);

  list(params: PageQuery) { return this.api.page<D2dFreight>(API.districtToDistrictFreight, params); }
  get(id: string) { return this.api.get<D2dFreight>(`${API.districtToDistrictFreight}/${id}`); }

  create(body: SaveDistrictToDistrictFreightRequest) {
    return this.api.post<D2dFreight>(API.districtToDistrictFreight, body);
  }
  update(id: string, body: SaveDistrictToDistrictFreightRequest) {
    return this.api.put<D2dFreight>(`${API.districtToDistrictFreight}/${id}`, body);
  }
  remove(id: string) { return this.api.delete<void>(`${API.districtToDistrictFreight}/${id}`); }

  importPreview(file: File) {
    return this.api.post<ImportSummaryResponse>(API.districtToDistrictFreightImportPreview, this.form(file));
  }
  import(file: File) {
    return this.api.post<ImportSummaryResponse>(API.districtToDistrictFreightImport, this.form(file));
  }

  private form(file: File): FormData {
    const body = new FormData();
    body.append('file', file);
    return body;
  }
}
