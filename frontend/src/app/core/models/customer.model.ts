/**
 * Customer Management models — mirror the backend `com.courier.modules.customer` module
 * one-to-one (see MEMORY/modules/customer.md). A customer is reusable master data,
 * independent of Shipment Order; it can carry many addresses. No mock shapes: every
 * field is returned by, or accepted by, an endpoint.
 */

export type CustomerType = 'INDIVIDUAL' | 'BUSINESS';
export type CustomerStatus = 'ACTIVE' | 'INACTIVE';
export type AddressType = 'HOME' | 'OFFICE' | 'WAREHOUSE';
export type AddressUsage = 'PICKUP' | 'DELIVERY' | 'BOTH';
/** Default payment mode of a customer — separate from the master-data PaymentMode. */
export type CustomerPaymentMode = 'CREDIT' | 'PAID' | 'TOPAY';
/** How a business customer's freight is priced: by weight, or per box by destination district. */
export type CustomerRateType = 'PER_KG' | 'PER_BOX';
/** Invoice cycle. `FIFTEEN_DAYS` is the backend's name for "15DAYS" (enum constants can't start with a digit). */
export type BillingFrequency = 'WEEKLY' | 'FIFTEEN_DAYS' | 'MONTHLY';

export const CUSTOMER_TYPES: CustomerType[] = ['INDIVIDUAL', 'BUSINESS'];
export const ADDRESS_TYPES: AddressType[] = ['HOME', 'OFFICE', 'WAREHOUSE'];
export const ADDRESS_USAGES: AddressUsage[] = ['PICKUP', 'DELIVERY', 'BOTH'];
export const CUSTOMER_PAYMENT_MODES: CustomerPaymentMode[] = ['CREDIT', 'PAID', 'TOPAY'];
export const BILLING_FREQUENCIES: BillingFrequency[] = ['WEEKLY', 'FIFTEEN_DAYS', 'MONTHLY'];

/** Shared settings of a location import (POST /customers/import). */
export interface CustomerImportOptions {
  companyName: string;
  codePrefix: string;
  mobile: string;
  paymentMode: CustomerPaymentMode;
  billingFrequency: BillingFrequency;
}

export interface CustomerImportRowResult {
  source: string;
  locationCode: string;
  customerCode: string;
  customerName: string;
  city: string;
  pincode: string;
  outcome: 'WOULD_CREATE' | 'CREATED' | 'SKIPPED' | 'ERROR';
  message: string | null;
}

export interface CustomerImportSummary {
  dryRun: boolean;
  totalLocations: number;
  succeeded: number;
  skipped: number;
  failed: number;
  rows: CustomerImportRowResult[];
}
export const BILLING_FREQUENCY_LABELS: Record<BillingFrequency, string> = {
  WEEKLY: 'Weekly', FIFTEEN_DAYS: '15 Days', MONTHLY: 'Monthly'
};
export const PAYMENT_MODE_LABELS: Record<CustomerPaymentMode, string> = {
  CREDIT: 'Credit', PAID: 'Paid', TOPAY: 'To Pay'
};

/** Business fields shared by the create/update request and the full response. */
export interface CustomerBusinessFields {
  contactPerson?: string | null;
  defaultPaymentMode?: CustomerPaymentMode | null;
  billingFrequency?: BillingFrequency | null;
  /** CFT (kg per cubic foot) for this TBB customer's bookings: volumetric weight = cubic
   *  feet x CFT. Null uses the standard volumetric divisor. */
  cft?: number | null;
  /** Minimum chargeable weight (kg) for this business customer's bookings: replaces the
   *  company default when set (lower or higher). Null keeps the company default. */
  minChargeableWeightKg?: number | null;
  rateType?: CustomerRateType;
  billingAddressLine1?: string | null;
  billingAddressLine2?: string | null;
  billingCity?: string | null;
  billingState?: string | null;
  billingPincode?: string | null;
}

/** List projection — mirrors backend `CustomerSummaryResponse` (GET /customers). */
export interface Customer {
  id: string;
  customerCode: string;
  customerType: CustomerType;
  displayName: string;
  mobile: string;
  email?: string | null;
  contactPerson?: string | null;
  defaultPaymentMode?: CustomerPaymentMode | null;
  billingFrequency?: BillingFrequency | null;
  status: CustomerStatus;
  createdDate?: string | null;
  version: number;
  /** Parent business customer (a head office over this depot); null for none. */
  parentCustomerId?: string | null;
  parentCustomerName?: string | null;
}

/** One address on a customer — mirrors backend `CustomerAddressResponse`. */
export interface CustomerAddress {
  id: string;
  companyId: string;
  customerId: string;
  addressType: AddressType;
  addressUsage: AddressUsage;
  countryId?: string | null;
  stateId?: string | null;
  districtId?: string | null;
  cityId?: string | null;
  areaId?: string | null;
  pincodeId?: string | null;
  addressLine1: string;
  addressLine2?: string | null;
  landmark?: string | null;
  latitude?: number | null;
  longitude?: number | null;
  isDefaultPickup: boolean;
  isDefaultDelivery: boolean;
  status: CustomerStatus;
  createdBy?: string | null;
  createdDate?: string | null;
  updatedBy?: string | null;
  updatedDate?: string | null;
  version: number;
}

/** Full representation, with every address on file — mirrors backend `CustomerResponse`. */
export interface CustomerResponse extends CustomerBusinessFields {
  id: string;
  companyId: string;
  customerCode: string;
  customerType: CustomerType;
  companyName?: string | null;
  firstName: string;
  middleName?: string | null;
  lastName: string;
  displayName: string;
  mobile: string;
  alternateMobile?: string | null;
  email?: string | null;
  gstNumber?: string | null;
  panNumber?: string | null;
  /** Communication Center preferences — see MEMORY/modules/communication.md. Opt-out,
   *  not opt-in: a new customer starts with all three enabled. */
  whatsappEnabled: boolean;
  smsEnabled: boolean;
  emailEnabled: boolean;
  status: CustomerStatus;
  createdBy?: string | null;
  createdDate?: string | null;
  updatedBy?: string | null;
  updatedDate?: string | null;
  version: number;
  addresses: CustomerAddress[];
  parentCustomerId?: string | null;
  parentCustomerName?: string | null;
  /** How many child customers this customer has. */
  childCount?: number;
}

/**
 * Body of POST /customers — mirrors backend `CreateCustomerRequest`. `customerCode` is
 * optional; blank has the backend generate one. `status` is not accepted (a new customer
 * starts ACTIVE). GST is mandatory only when `customerType` is `BUSINESS` — enforced
 * server-side because it depends on another field.
 */
export interface CreateCustomerRequest extends CustomerBusinessFields {
  customerCode?: string | null;
  customerType: CustomerType;
  companyName?: string | null;
  firstName: string;
  middleName?: string | null;
  lastName: string;
  mobile: string;
  alternateMobile?: string | null;
  email?: string | null;
  gstNumber?: string | null;
  panNumber?: string | null;
  /** Parent business customer; null for none. */
  parentCustomerId?: string | null;
  /** Defaults to true server-side when omitted. */
  whatsappEnabled?: boolean;
  smsEnabled?: boolean;
  emailEnabled?: boolean;
}

/**
 * Body of PUT /customers/{id} — mirrors backend `UpdateCustomerRequest`. Full replacement
 * of the editable fields; carries `version`. `customerCode` is immutable and omitted;
 * `status` has its own lifecycle endpoints.
 */
export interface UpdateCustomerRequest extends CustomerBusinessFields {
  customerType: CustomerType;
  companyName?: string | null;
  firstName: string;
  middleName?: string | null;
  lastName: string;
  mobile: string;
  alternateMobile?: string | null;
  email?: string | null;
  gstNumber?: string | null;
  panNumber?: string | null;
  whatsappEnabled: boolean;
  smsEnabled: boolean;
  emailEnabled: boolean;
  version: number;
  /** New code; null/blank keeps the current one. */
  customerCode?: string | null;
  /** Parent business customer; null removes the link. Always send it: omitted also unlinks. */
  parentCustomerId?: string | null;
}

/** Advanced-filter criteria for GET /customers. All optional; merged into the page query. */
export interface CustomerSearchRequest {
  customerType?: CustomerType[];
  status?: CustomerStatus[];
  paymentMode?: CustomerPaymentMode[];
  billingFrequency?: BillingFrequency[];
  /** Only this parent business customer and its child customers. */
  parentCustomerId?: string;
  search?: string;
}

/** Body of POST /customers/{id}/addresses — mirrors backend `CreateCustomerAddressRequest`. */
export interface CreateCustomerAddressRequest {
  addressType: AddressType;
  /** Defaults to BOTH server-side when omitted. */
  addressUsage?: AddressUsage;
  countryId?: string | null;
  stateId?: string | null;
  districtId?: string | null;
  cityId?: string | null;
  areaId?: string | null;
  pincodeId?: string | null;
  addressLine1: string;
  addressLine2?: string | null;
  landmark?: string | null;
  latitude?: number | null;
  longitude?: number | null;
  isDefaultPickup?: boolean;
  isDefaultDelivery?: boolean;
}

/**
 * Body of PUT /customers/{id}/addresses/{addressId}. Full replacement; carries `version`.
 * Mirrors backend `UpdateCustomerAddressRequest`.
 */
export interface UpdateCustomerAddressRequest extends CreateCustomerAddressRequest {
  version: number;
}
