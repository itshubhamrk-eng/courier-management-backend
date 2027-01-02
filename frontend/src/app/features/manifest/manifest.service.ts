import { Injectable, inject } from '@angular/core';
import { HttpContext } from '@angular/common/http';
import { ApiService, SILENT_ERRORS } from '@core/services/api.service';
import { EwayBillWarning } from '@shared/utils/eway-bill-warning.util';
import { API } from '@core/config/api-endpoints';
import { PageQuery } from '@core/models/page.model';
import {
  Manifest, CreateManifestRequest, ManifestSearchRequest, ManifestSummaryStats, Shipment, UpdateManifestRequest
} from '@core/models/shipment.model';

/**
 * The minimal Manifest module Shipment Movement needs underneath it — see
 * MEMORY/modules/shipment-movement.md. Talks to /api/v1/manifests, mirroring
 * ManifestController one-to-one; no mock data.
 */
@Injectable({ providedIn: 'root' })
export class ManifestService {
  private readonly api = inject(ApiService);

  create(body: CreateManifestRequest) { return this.api.post<Manifest>(API.manifests, body); }
  /** Edits a manifest that has not left yet; `shipmentIds` is the full list it should carry. */
  update(id: string, body: UpdateManifestRequest) { return this.api.put<Manifest>(`${API.manifests}/${id}`, body); }
  get(id: string) { return this.api.get<Manifest>(`${API.manifests}/${id}`); }
  list(query: PageQuery) { return this.api.page<Manifest>(API.manifests, query); }
  /** Unpaged aggregates for the Manifest Finalization Report summary row — same filters as `list`, minus paging. */
  summary(filters: ManifestSearchRequest) {
    return this.api.get<ManifestSummaryStats>(`${API.manifests}/summary`, filters as Record<string, unknown>);
  }
  shipments(id: string) { return this.api.get<Shipment[]>(`${API.manifests}/${id}/shipments`); }
  /** Shipments that need an E-Way Bill and have no valid one. A failure here is never shown: dispatch goes on. */
  ewayBillWarnings(id: string) {
    return this.api.get<EwayBillWarning[]>(`${API.manifests}/${id}/eway-bill-warnings`, undefined, new HttpContext().set(SILENT_ERRORS, true));
  }
  /** Manifest Creation's own "which city am I creating this for" picker — every distinct
   *  destination city among this branch's own BOOKED/READY_FOR_MANIFEST shipments with no
   *  delivery branch resolved yet. */
  eligibleDestinations(bookingBranchId: string) {
    return this.api.get<string[]>(`${API.manifests}/eligible-destinations`, { bookingBranchId });
  }
  /** Deletes a still-CREATED manifest; its shipments go back to stock. */
  delete(id: string) {
    return this.api.delete<void>(`${API.manifests}/${id}`);
  }
  /** Takes back a manifest dispatched by mistake, while nothing on it was received (Company Admin). */
  cancelDispatched(id: string, reason: string) {
    return this.api.post<Manifest>(`${API.manifests}/${id}/cancel-dispatched`, { reason });
  }
  removeShipment(id: string, shipmentId: string) {
    return this.api.delete<void>(`${API.manifests}/${id}/shipments/${shipmentId}`);
  }
}
