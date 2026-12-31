/**
 * District Level Freight models — mirror the backend `com.courier.modules.districtfreight`
 * module one-to-one. Rate setup: From Station (a branch) + Destination District + six
 * fixed weight-slab per-KG rates + a configurable ODA charge, plus the `/calculate`
 * live-preview endpoint Shipment Booking's own Freight Calculation section calls — the
 * same calculation the backend re-verifies authoritatively at Confirm Booking. No mock
 * shapes; every field is returned by, or accepted by, an endpoint.
 */

/** Which destination a rate row is keyed by. Booking tries DISTRICT first, then falls back to STATE. */
export type DistrictFreightLevel = 'DISTRICT' | 'STATE';
export const DISTRICT_FREIGHT_LEVELS: DistrictFreightLevel[] = ['DISTRICT', 'STATE'];

export type DistrictFreightStatus = 'ACTIVE' | 'INACTIVE';
export const DISTRICT_FREIGHT_STATUSES: DistrictFreightStatus[] = ['ACTIVE', 'INACTIVE'];

/** The six fixed weight slabs, in order — used to drive the form/table so the labels
 *  live in exactly one place. */
export const WEIGHT_SLABS: { key: WeightSlabKey; label: string }[] = [
  { key: 'rate1To15', label: '1 - 15 KG' },
  { key: 'rate16To50', label: '16 - 50 KG' },
  { key: 'rate51To100', label: '51 - 100 KG' },
  { key: 'rate101To1000', label: '101 - 1000 KG' },
  { key: 'rate1001To1500', label: '1001 - 1500 KG' },
  { key: 'rate1501To2000', label: '1501 - 2000 KG' }
];

export type WeightSlabKey =
  | 'rate1To15' | 'rate16To50' | 'rate51To100'
  | 'rate101To1000' | 'rate1001To1500' | 'rate1501To2000';

/** Full representation — mirrors backend `DistrictLevelFreightResponse`. Used for both
 *  the list (server-resolved branch/district labels included) and the detail view. */
export interface DistrictLevelFreight {
  id: string;
  companyId: string;
  branchId: string;
  branchCode: string | null;
  branchName: string | null;
  /** Null on a State-level row. */
  districtId: string | null;
  districtCode: string | null;
  districtName: string | null;
  /** Set only on a State-level row. */
  stateId: string | null;
  stateCode: string | null;
  stateName: string | null;
  level: DistrictFreightLevel;
  rate1To15: number;
  rate16To50: number;
  rate51To100: number;
  rate101To1000: number;
  rate1001To1500: number;
  rate1501To2000: number;
  odaApplicable: boolean;
  odaCharge: number;
  status: DistrictFreightStatus;
  createdBy?: string | null;
  createdDate?: string | null;
  updatedBy?: string | null;
  updatedDate?: string | null;
  version: number;
}

/** Fields shared by create and update. */
export interface DistrictLevelFreightFields {
  branchId: string;
  /** Exactly one of districtId / stateId is set. */
  districtId: string | null;
  stateId: string | null;
  rate1To15: number;
  rate16To50: number;
  rate51To100: number;
  rate101To1000: number;
  rate1001To1500: number;
  rate1501To2000: number;
  odaApplicable: boolean;
  odaCharge: number;
}

/** Body of POST /district-level-freight. A new row always starts ACTIVE. */
export type CreateDistrictLevelFreightRequest = DistrictLevelFreightFields;

/** Body of PUT /district-level-freight/{id}. */
export interface UpdateDistrictLevelFreightRequest extends DistrictLevelFreightFields {
  version: number;
}

/** Query params of GET /district-level-freight. No free-text search — station/district
 *  filtering is these two id lists, driven by the same picker dropdowns the form uses. */
export interface DistrictLevelFreightSearchRequest {
  branchId?: string[];
  districtId?: string[];
  stateId?: string[];
  level?: DistrictFreightLevel[];
  status?: DistrictFreightStatus[];
}

export interface ImportRowResult {
  rowNumber: number;
  fromStation: string;
  district: string;
  /** The State cell, when the row was a state-level rate. */
  state?: string | null;
  outcome: 'WOULD_CREATE' | 'WOULD_UPDATE' | 'CREATED' | 'UPDATED' | 'ERROR';
  message: string | null;
}

/** Body of POST /district-level-freight/copy. */
export interface CopyDistrictFreightRequest {
  sourceBranchId: string;
  targetBranchIds: string[];
}

export interface CopyDistrictFreightResponse {
  targets: { branchId: string; branchCode: string; copied: number; skipped: number }[];
}

export interface ImportSummaryResponse {
  dryRun: boolean;
  totalDataRows: number;
  succeeded: number;
  failed: number;
  rows: ImportRowResult[];
}

/** Body of POST /district-level-freight/calculate. */
export interface FreightCalculationRequest {
  bookingBranchId: string;
  destinationPincode: string;
  /** The specific Area of destinationPincode picked from its Area dropdown, if any —
   *  resolves District/ODA off that exact pincode-area link. */
  destinationAreaId?: string | null;
  chargeableWeight: number;
  /** A TBB Customer — when it has an ACTIVE pricing zone covering the destination,
   *  freight is priced from that zone's rate card instead. */
  businessCustomerId?: string | null;
  /** Basis of the zone rate's FOV %. */
  declaredValue?: number | null;
  /** Consignment Booking with no TBB customer: the Rate/KG the desk typed. */
  manualRatePerKg?: number | null;
  /** Boxes on the booking — prices a TBB customer charged per box; ignored otherwise. */
  numberOfPackages?: number;
}

/** Which rate table priced a booking: the branch's own (STATION_*), its home district's
 *  District to District rate (DISTRICT_*), a TBB customer zone, a typed rate, a per-box TBB
 *  customer's box rate (CUSTOMER_BOX) or a per-box CP's box rate (CP_BOX). */
export type FreightRateSource =
  | 'STATION_DISTRICT' | 'STATION_STATE' | 'DISTRICT_DISTRICT' | 'DISTRICT_STATE'
  | 'CUSTOMER_ZONE' | 'MANUAL' | 'CUSTOMER_BOX' | 'CP_BOX';

/** Mirrors backend `FreightCalculationResponse` — every field Shipment Booking's own
 *  Freight Calculation card displays. `totalFreight = baseFreight + odaCharge`. */
export interface FreightCalculationResponse {
  /** The server left this TBB customer's money out (only Company Admin sees it); amounts are null. */
  chargesHidden?: boolean;
  /** The TBB customer has no rate on this lane: money is zero, the booking is saved as Rate Not Setup. */
  rateNotSet?: boolean;
  matchedFreightId: string;
  bookingBranchId: string;
  bookingBranchCode: string;
  bookingBranchName: string;
  districtId: string;
  districtCode: string;
  districtName: string;
  destinationPincode: string;
  /** The destination pincode/area's resolved city — shown at booking instead of a
   *  Delivery Branch picker. */
  destinationCityName: string | null;
  chargeableWeight: number;
  weightSlabLabel: string;
  /** Absent when `rateSource` is CUSTOMER_BOX or CP_BOX. */
  ratePerKg?: number | null;
  baseFreight: number;
  odaApplicable: boolean;
  odaCharge: number;
  totalFreight: number;
  /** Which District Level Freight row priced the booking — the district's own, or the state fallback. */
  rateLevel?: DistrictFreightLevel;
  stateName?: string | null;
  /** Set when a TBB Customer pricing zone priced the booking; `weightSlabLabel` then names it. */
  customerZoneName?: string | null;
  /** Zone rate's docket + mathadi + pack + fuel + FOV — the minimum Other Charges. */
  customerExtraCharges?: number;
  /** `customerExtraCharges` line by line; null when District Level Freight priced it. */
  customerCharges?: CustomerChargeBreakup | null;
  rateSource?: FreightRateSource;
  /** The CP's home district — set only when `rateSource` is DISTRICT_*. */
  fromDistrictName?: string | null;
  /** Boxes charged and the rate per box — set only when `rateSource` is CUSTOMER_BOX (a per-box
   *  TBB customer) or CP_BOX (a walk-in booking at a per-box CP). */
  boxes?: number | null;
  ratePerBox?: number | null;
}

export interface CustomerChargeBreakup {
  docketCharge: number;
  mathadiCharge: number;
  packCharge: number;
  fuelSurcharge: number;
  fovCharge: number;
}
