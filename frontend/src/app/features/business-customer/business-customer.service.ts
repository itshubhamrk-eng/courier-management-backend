import { ZoneRateImportSummary } from '@core/models/pricing-zone.model';
import { Injectable, inject } from '@angular/core';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { Customer } from '@core/models/customer.model';
import {
  CalculateRateRequest, CalculateRateResponse, CopyPricingSetupRequest, CopyPricingSetupResponse, CreateZoneRequest, CustomerRate, LocationRequest,
  BusinessDashboard, RevenuePoint, PricingZone, SaveRateRequest, UpdateZoneRequest, ZoneStatus
} from '@core/models/pricing-zone.model';
import { ALL_ROWS } from '@core/models/page.model';

/** Pricing zones and per-zone rate cards — mirrors the backend endpoints one-to-one. */
@Injectable({ providedIn: 'root' })
export class BusinessCustomerService {
  private readonly api = inject(ApiService);

  // ---- customers (pickers) ---------------------------------------------------
  /** Active BUSINESS customers for the customer dropdowns. */
  businessCustomers() {
    return this.api.page<Customer>(API.customers, {
      page: 0, size: ALL_ROWS, sort: 'customerCode,asc',
      customerType: ['BUSINESS'] as unknown as string, status: ['ACTIVE'] as unknown as string
    });
  }

  revenueTrend(months: number, customerId?: string) {
    return this.api.get<RevenuePoint[]>(API.businessRevenueTrend, { months, customerId });
  }
  dashboard() { return this.api.get<BusinessDashboard>(API.businessDashboard); }

  // ---- zones --------------------------------------------------------------------
  zones(filter: { customerId?: string; status?: ZoneStatus; search?: string } = {}) {
    return this.api.get<PricingZone[]>(API.pricingZones, filter);
  }
  zone(id: string) { return this.api.get<PricingZone>(`${API.pricingZones}/${id}`); }

  // ---- zone + rate Excel import ------------------------------------------------
  downloadZoneRateTemplate() { return this.api.getBlob(API.pricingZonesImportTemplate); }
  previewZoneRateImport(file: File) {
    return this.api.post<ZoneRateImportSummary>(API.pricingZonesImportPreview, this.fileBody(file));
  }
  commitZoneRateImport(file: File) {
    return this.api.post<ZoneRateImportSummary>(API.pricingZonesImport, this.fileBody(file));
  }
  private fileBody(file: File): FormData {
    const body = new FormData();
    body.append('file', file);
    return body;
  }
  createZone(body: CreateZoneRequest) { return this.api.post<PricingZone>(API.pricingZones, body); }
  copySetup(body: CopyPricingSetupRequest) {
    return this.api.post<CopyPricingSetupResponse>(`${API.pricingZones}/copy`, body);
  }
  updateZone(id: string, body: UpdateZoneRequest) { return this.api.put<PricingZone>(`${API.pricingZones}/${id}`, body); }
  addLocation(zoneId: string, body: LocationRequest) {
    return this.api.post<PricingZone>(`${API.pricingZones}/${zoneId}/locations`, body);
  }
  /** Copies another zone's districts/cities into {@code zoneId}; ones its customer already covers are skipped. */
  copyLocations(zoneId: string, sourceZoneId: string) {
    return this.api.post<{ added: number; skipped: string[]; zone: PricingZone }>(
      `${API.pricingZones}/${zoneId}/locations/copy`, { sourceZoneId });
  }
  removeLocation(zoneId: string, locationId: string) {
    return this.api.delete<PricingZone>(`${API.pricingZones}/${zoneId}/locations/${locationId}`);
  }
  activateZone(id: string) { return this.api.patch<PricingZone>(`${API.pricingZones}/${id}/activate`, {}); }
  deactivateZone(id: string) { return this.api.patch<PricingZone>(`${API.pricingZones}/${id}/deactivate`, {}); }
  deleteZone(id: string) { return this.api.delete<void>(`${API.pricingZones}/${id}`); }

  // ---- rates ---------------------------------------------------------------------
  rates(customerId?: string) { return this.api.get<CustomerRate[]>(API.customerRates, { customerId }); }
  /** Emits `undefined` when the zone has no rate card yet (the backend omits `data`). */
  rate(zoneId: string) { return this.api.get<CustomerRate | undefined>(`${API.customerRates}/zone/${zoneId}`); }
  saveRate(zoneId: string, body: SaveRateRequest) { return this.api.put<CustomerRate>(`${API.customerRates}/zone/${zoneId}`, body); }
  activateRate(zoneId: string) { return this.api.patch<CustomerRate>(`${API.customerRates}/zone/${zoneId}/activate`, {}); }
  deactivateRate(zoneId: string) { return this.api.patch<CustomerRate>(`${API.customerRates}/zone/${zoneId}/deactivate`, {}); }
  deleteRate(zoneId: string) { return this.api.delete<void>(`${API.customerRates}/zone/${zoneId}`); }
  calculate(body: CalculateRateRequest) { return this.api.post<CalculateRateResponse>(`${API.customerRates}/calculate`, body); }
}
