import { Injectable, inject } from '@angular/core';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import { PageQuery } from '@core/models/page.model';
import {
  EwayBill, CreateEwayBillRequest, UpdateEwayBillRequest, EwayBillCancelReason, EwayBillEvent,
  EwayBillDetail, CorrectEwayBillRequest, ExtendEwayBillRequest
} from '@core/models/shipment.model';
import { EwayBillMonitorRow, MonitorView } from '@features/reports/eway-bill-monitor.util';

/**
 * E-Way Bill Management — talks to /api/v1/eway-bills, mirroring `EwayBillController`
 * one-to-one. Auto-generation itself (Part-A at booking, Part-B at Manifest dispatch)
 * happens entirely on the backend; this service is for inspecting an already-created
 * E-Way Bill afterward, retrying a failed generation, uploading a document, or
 * cancelling it — from Shipment Details.
 */
@Injectable({ providedIn: 'root' })
export class EwayBillService {
  private readonly api = inject(ApiService);

  get(id: string) { return this.api.get<EwayBill>(`${API.ewayBills}/${id}`); }

  create(body: CreateEwayBillRequest) { return this.api.post<EwayBill>(API.ewayBills, body); }

  update(id: string, body: UpdateEwayBillRequest) {
    return this.api.put<EwayBill>(`${API.ewayBills}/${id}`, body);
  }

  /** Re-attempts whichever stage last failed — Part-A when no number was ever issued,
   *  Part-B otherwise (or a fresh Part-A when EXPIRED). Only legal from FAILED/EXPIRED. */
  retry(id: string, checkedOnPortal = false) {
    return this.api.post<EwayBill>(`${API.ewayBills}/${id}/retry`, {}, checkedOnPortal ? { checkedOnPortal } : undefined);
  }

  /** Part-A data, goods lines and what the checks say about them. */
  detail(id: string) { return this.api.get<EwayBillDetail>(`${API.ewayBills}/${id}/detail`); }

  /** Saves the correction and sends the bill again; the answer says whether it went through. */
  correct(id: string, body: CorrectEwayBillRequest) { return this.api.put<EwayBillDetail>(`${API.ewayBills}/${id}/part-a`, body); }

  /** The number of a bill made on the portal, onto a bill that has none. */
  enterNumber(id: string, ewayBillNumber: string, validUntil: string | null) {
    return this.api.post<EwayBill>(`${API.ewayBills}/${id}/number`, { ewayBillNumber, validUntil });
  }

  /** Part-B failed here, and a person put the vehicle on the bill on the portal. */
  vehicleOnPortal(id: string) { return this.api.post<EwayBill>(`${API.ewayBills}/${id}/vehicle-on-portal`, {}); }

  extend(id: string, body: ExtendEwayBillRequest) { return this.api.post<EwayBill>(`${API.ewayBills}/${id}/extend`, body); }

  monitor(query: PageQuery) { return this.api.page<EwayBillMonitorRow>(`${API.ewayBills}/monitor`, query); }

  monitorCounts(branchId?: string) {
    return this.api.get<{ counts: Partial<Record<MonitorView, number>>; accountBlockedReason?: string | null }>(
      `${API.ewayBills}/monitor/counts`, { branchId });
  }

  /** PDF, JPG or PNG only. */
  upload(id: string, file: File) {
    const body = new FormData();
    body.append('file', file);
    return this.api.post<{ url: string }>(`${API.ewayBills}/${id}/upload`, body);
  }

  /** A bill with an E-Way Bill number needs `reasonCode`; OTHERS also needs remarks. */
  cancel(id: string, remarks?: string, reasonCode?: EwayBillCancelReason | null, checkedOnPortal = false) {
    const params = new URLSearchParams();
    if (reasonCode) params.set('reasonCode', reasonCode);
    if (remarks) params.set('remarks', remarks);
    if (checkedOnPortal) params.set('checkedOnPortal', 'true');
    const query = params.toString() ? `?${params.toString()}` : '';
    return this.api.post<EwayBill>(`${API.ewayBills}/${id}/cancel${query}`, {});
  }

  /** Provider calls made for this bill, newest first. */
  events(id: string) { return this.api.get<EwayBillEvent[]>(`${API.ewayBills}/${id}/events`); }
}
