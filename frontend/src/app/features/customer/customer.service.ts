import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { map } from 'rxjs/operators';
import { ApiService } from '@core/services/api.service';
import { API } from '@core/config/api-endpoints';
import {
  Customer, CustomerAddress, CustomerResponse, CreateCustomerRequest, UpdateCustomerRequest,
  CreateCustomerAddressRequest, UpdateCustomerAddressRequest, CustomerImportOptions, CustomerImportSummary
} from '@core/models/customer.model';
import { ALL_ROWS, PageQuery } from '@core/models/page.model';
import { SelectOption } from '@shared/components/ui-select/ui-select';

/** A geography row, reduced to what a cascading address picker needs. */
export interface GeographyOption { id: string; label: string; }

interface GeographyRow { id: string; code: string; name: string; }

/**
 * Customer administration — talks to /api/v1/customers via ApiService, mirroring the
 * backend endpoints one-to-one; no mock data. The optimistic-lock `version` travels in the
 * PUT body. Status (activate/deactivate) has its own endpoint, matching CustomerController.
 *
 * Address geography pickers read the shared global masters (`/global-masters/...`) rather
 * than anything company-scoped — country/state/district/city/area/pincode are one platform
 * catalogue, per decision 50 in AI_CONTEXT.md.
 */
@Injectable({ providedIn: 'root' })
export class CustomerService {
  private readonly api = inject(ApiService);

  // ---- reads ----------------------------------------------------------------
  list(query: PageQuery) { return this.api.page<Customer>(API.customers, query); }
  get(id: string) { return this.api.get<CustomerResponse>(`${API.customers}/${id}`); }

  // ---- writes -----------------------------------------------------------------
  create(body: CreateCustomerRequest) { return this.api.post<CustomerResponse>(API.customers, body); }

  // ---- location import (one firm's depots -> TBB customers) -------------------
  previewImport(file: File, options: CustomerImportOptions) {
    return this.api.post<CustomerImportSummary>(API.customersImportPreview, this.importBody(file, options));
  }

  commitImport(file: File, options: CustomerImportOptions) {
    return this.api.post<CustomerImportSummary>(API.customersImport, this.importBody(file, options));
  }

  // ---- full customer sheet (every row a complete TBB customer) ---------------
  downloadImportTemplate(): Observable<Blob> {
    return this.api.getBlob(API.customersImportTemplate);
  }

  previewFullImport(file: File) {
    return this.api.post<CustomerImportSummary>(API.customersImportFullPreview, this.fileBody(file));
  }

  commitFullImport(file: File) {
    return this.api.post<CustomerImportSummary>(API.customersImportFull, this.fileBody(file));
  }

  private fileBody(file: File): FormData {
    const body = new FormData();
    body.append('file', file);
    return body;
  }

  private importBody(file: File, o: CustomerImportOptions): FormData {
    const body = new FormData();
    body.append('file', file);
    body.append('companyName', o.companyName);
    body.append('codePrefix', o.codePrefix);
    body.append('mobile', o.mobile);
    body.append('paymentMode', o.paymentMode);
    body.append('billingFrequency', o.billingFrequency);
    return body;
  }
  update(id: string, body: UpdateCustomerRequest) {
    return this.api.put<CustomerResponse>(`${API.customers}/${id}`, body);
  }

  // ---- parent / child customers ----------------------------------------------------
  /** Every business customer (active only unless `includeInactive`), for the parent and child pickers. */
  businessCustomers(includeInactive = false): Observable<Customer[]> {
    return this.api.page<Customer>(API.customers, {
      page: 0, size: ALL_ROWS, sort: 'customerCode,asc',
      customerType: ['BUSINESS'] as unknown as string,
      ...(includeInactive ? {} : { status: ['ACTIVE'] as unknown as string })
    }).pipe(map((p) => p.content));
  }
  /** Business customers that can be a parent: those that are not themselves a child. Inactive ones
   *  are included, since deactivating a parent keeps its links and the edit form must still show it. */
  parentCandidates(): Observable<SelectOption[]> {
    return this.businessCustomers(true).pipe(map((rows) => rows
      .filter((c) => !c.parentCustomerId)
      .map((c) => ({ value: c.id, label: `${c.displayName} (${c.customerCode})` }))));
  }

  /** Customers that have at least one child, for the parent-customer pickers. */
  parents() { return this.api.get<Customer[]>(`${API.customers}/parents`); }
  children(parentId: string) { return this.api.get<Customer[]>(`${API.customers}/${parentId}/children`); }
  /** All or none: one refused customer adds nobody. Moves any that had another parent. */
  addChildren(parentId: string, childIds: string[]) {
    return this.api.post<Customer[]>(`${API.customers}/${parentId}/children`, { childIds });
  }
  removeChild(parentId: string, childId: string) {
    return this.api.delete<void>(`${API.customers}/${parentId}/children/${childId}`);
  }

  // ---- lifecycle (idempotent) -------------------------------------------------
  activate(id: string) { return this.api.patch<CustomerResponse>(`${API.customers}/${id}/activate`, {}); }
  deactivate(id: string) { return this.api.patch<CustomerResponse>(`${API.customers}/${id}/deactivate`, {}); }

  // ---- addresses ---------------------------------------------------------------
  addAddress(customerId: string, body: CreateCustomerAddressRequest) {
    return this.api.post<CustomerAddress>(`${API.customers}/${customerId}/addresses`, body);
  }
  updateAddress(customerId: string, addressId: string, body: UpdateCustomerAddressRequest) {
    return this.api.put<CustomerAddress>(`${API.customers}/${customerId}/addresses/${addressId}`, body);
  }
  removeAddress(customerId: string, addressId: string) {
    return this.api.delete<void>(`${API.customers}/${customerId}/addresses/${addressId}`);
  }

  // ---- geography pickers (global masters, cascading) --------------------------
  countries() { return this.geography('countries'); }
  states(countryId: string) { return this.geography('states', { countryId }); }
  districts(stateId: string) { return this.geography('districts', { stateId }); }
  cities(districtId: string) { return this.geography('cities', { districtId }); }
  areas(cityId: string) { return this.geography('areas', { cityId }); }
  pincodes(areaId: string) { return this.geography('pincodes', { areaId }); }

  private geography(path: string, filter?: Record<string, string>): Observable<GeographyOption[]> {
    return this.api
      .page<GeographyRow>(`${API.globalMasters}/${path}`, { page: 0, size: ALL_ROWS, status: 'ACTIVE', ...filter })
      .pipe(map((p) => p.content.map((r) => ({ id: r.id, label: `${r.name} (${r.code})` }))));
  }
}
