/**
 * TBB Customer pricing — mirrors backend `com.courier.modules.customerpricing`
 * (`PricingZoneDtos` / `CustomerRateDtos`) one-to-one. A pricing zone belongs to one
 * customer and groups districts/cities; a zone has at most one rate card (header charges
 * plus per-kg weight slabs).
 */

export type ZoneStatus = 'ACTIVE' | 'INACTIVE';
export type FallbackScope = 'REST_OF_STATE' | 'OUT_OF_STATE';

export interface ZoneLocation {
  id: string;
  districtId: string;
  districtName?: string | null;
  /** Null = the whole district. */
  cityId?: string | null;
  cityName?: string | null;
}

export interface PricingZone {
  id: string;
  customerId: string;
  customerName?: string | null;
  zoneName: string;
  description?: string | null;
  /** Catch-all zone (no locations): rest of Maharashtra, or everywhere outside it. Null = ordinary zone. */
  fallbackScope: FallbackScope | null;
  status: ZoneStatus;
  hasRate: boolean;
  locations: ZoneLocation[];
  createdDate?: string | null;
  updatedDate?: string | null;
  version: number;
}

export interface LocationRequest { districtId: string; cityId?: string | null; }

export interface CreateZoneRequest {
  customerId: string;
  zoneName: string;
  description?: string | null;
  fallbackScope?: FallbackScope | null;
  locations?: LocationRequest[];
}

export interface UpdateZoneRequest { zoneName: string; description?: string | null; version: number; }

export interface RateSlab {
  id?: string;
  minWeight: number;
  /** Null = no upper bound (only the last slab). */
  maxWeight?: number | null;
  ratePerKg: number;
}

export interface CustomerRate {
  id: string;
  zoneId: string;
  zoneName: string;
  customerId: string;
  customerName?: string | null;
  minChargeableWeight: number;
  docketCharge: number;
  mathadiCharge: number;
  packCharge: number;
  odaCharge: number;
  fuelSurchargePercent: number;
  fovPercent: number;
  effectiveFrom?: string | null;
  effectiveTo?: string | null;
  status: ZoneStatus;
  slabs: RateSlab[];
  createdDate?: string | null;
  updatedDate?: string | null;
  version: number;
}

/** Body of PUT /customer-rates/zone/{zoneId}; `version` only when a rate card already exists. */
export interface SaveRateRequest {
  minChargeableWeight?: number | null;
  docketCharge?: number | null;
  mathadiCharge?: number | null;
  packCharge?: number | null;
  odaCharge?: number | null;
  fuelSurchargePercent?: number | null;
  fovPercent?: number | null;
  effectiveFrom?: string | null;
  effectiveTo?: string | null;
  slabs: RateSlab[];
  version?: number | null;
}

export interface CalculateRateRequest {
  customerId: string;
  districtId: string;
  cityId?: string | null;
  actualWeight: number;
  declaredValue?: number | null;
  odaApplicable: boolean;
  bookingDate?: string | null;
}

export interface CalculateRateResponse {
  zoneId: string;
  zoneName: string;
  actualWeight: number;
  chargeableWeight: number;
  ratePerKg: number;
  freight: number;
  docketCharge: number;
  mathadiCharge: number;
  packCharge: number;
  odaCharge: number;
  fuelSurcharge: number;
  fovCharge: number;
  total: number;
}

/** Mirrors backend `BusinessCustomerDashboard` (GET /business-customers/dashboard). */
export interface RevenuePoint { month: string; amount: number; bookings: number; }

export interface BusinessDashboard {
  totals: {
    customers: number; activeCustomers: number; inactiveCustomers: number;
    bookingsThisMonth: number; bookingsTotal: number;
    totalQuantity: number; totalWeight: number; totalBusiness: number; paymentPending: number;
  };
  byPaymentMode: Record<string, number>;
  byBillingFrequency: Record<string, number>;
  customers: Array<{
    customerId: string; customerCode: string; displayName: string; mobile: string; status: string;
    paymentMode: string; billingFrequency: string;
    bookingsThisMonth: number; bookingsTotal: number;
    quantity: number; weight: number; businessAmount: number; monthAmount: number; pendingAmount: number; lastBookingAt?: string | null;
  }>;
}

/** Copy one TBB customer's whole pricing setup (zones, locations, rate cards) to one or more others. */
export interface CopyPricingSetupRequest { sourceCustomerId: string; targetCustomerIds: string[]; }
/** One entry per target: counts when copied, otherwise the reason it was refused. */
export interface CopyTargetResult {
  targetCustomerId: string; copied: boolean;
  zonesCreated: number; locationsCreated: number; ratesCopied: number; error?: string | null;
}
export interface CopyPricingSetupResponse { results: CopyTargetResult[]; }

/** One row of the zone + rate Excel import. outcome: WOULD_CREATE / WOULD_UPDATE (preview), CREATED / UPDATED, ERROR. */
export interface ZoneRateImportRow {
  source: string;
  customerCode: string;
  zoneName: string;
  outcome: string;
  message: string | null;
}

export interface ZoneRateImportSummary {
  dryRun: boolean;
  totalRows: number;
  succeeded: number;
  failed: number;
  rows: ZoneRateImportRow[];
}
