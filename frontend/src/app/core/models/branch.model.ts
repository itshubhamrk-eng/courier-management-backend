/**
 * Branch Management models — mirror the backend `branches` module one-to-one (see
 * MEMORY/modules/branch.md). A branch is a company's booking / delivery office (the UI-10
 * spec frames it as a "vendor / franchise"; the backend field for that classification is
 * `branchType`). No mock shapes: every field is returned by, or accepted by, an endpoint.
 */

export type BranchStatus = 'ACTIVE' | 'INACTIVE';

/** The branch classification — the backend's stand-in for "vendor type". 4 values. */
export type BranchType = 'CP' | 'BRANCH' | 'HUB' | 'PICKUP_DELIVERY_PARTNER';

export const BRANCH_TYPES: BranchType[] = ['CP', 'BRANCH', 'HUB', 'PICKUP_DELIVERY_PARTNER'];

/** Which rate table prices a CP. DISTRICT: its own rates first, then its home district's
 *  District to District rates. Every other branch type is always SELF. */
export type BranchRateLevel = 'SELF' | 'DISTRICT';

/** How a branch's walk-in bookings are priced: by weight, or per box from its CP Box Rates.
 *  Only a CP can be PER_BOX; every other branch type is always PER_KG. */
export type BranchRateType = 'PER_KG' | 'PER_BOX';

/**
 * List projection — mirrors backend `BranchSummaryResponse` (GET /branches). Compact: it
 * carries `managerId` (a UUID, resolved to a name via the users lookup) and only the two
 * headline capability flags. The full contact/address/hours live on {@link BranchResponse}.
 */
export interface Branch {
  id: string;
  companyId: string;
  branchCode: string;
  branchName: string;
  branchType: BranchType;
  status: BranchStatus;
  city?: string | null;
  state?: string | null;
  postalCode?: string | null;
  managerId?: string | null;
  assignedHubId?: string | null;
  directTransferAllowed?: boolean;
  mobile?: string | null;
  /** First + last name of the branch's own user (its BRANCH_MANAGER account). */
  branchUserName?: string | null;
  allowBooking: boolean;
  allowDelivery: boolean;
  createdDate?: string | null;
  version: number;
}

/** Full representation — mirrors backend `BranchResponse` (GET /branches/{id}). */
export interface BranchResponse {
  branchUserName?: string | null;
  id: string;
  companyId: string;
  branchCode: string;
  branchName: string;
  branchType: BranchType;
  status: BranchStatus;
  email?: string | null;
  mobile?: string | null;
  alternateMobile?: string | null;
  managerId?: string | null;
  addressLine1?: string | null;
  addressLine2?: string | null;
  country?: string | null;
  state?: string | null;
  city?: string | null;
  district?: string | null;
  taluka?: string | null;
  postalCode?: string | null;
  latitude?: number | null;
  longitude?: number | null;
  openingTime?: string | null;
  closingTime?: string | null;
  workingDays?: string | null;
  allowBooking: boolean;
  allowDelivery: boolean;
  allowPickup: boolean;
  allowManifest: boolean;
  allowCashCollection: boolean;
  allowWallet: boolean;
  instantCommission: boolean;
  remarks?: string | null;
  gstNumber?: string | null;
  panNumber?: string | null;
  gstPercentage: number;
  commissionOnOtherCharges: number;
  commissionOnBasicFreight: number;
  companyServiceChargePercentage: number;
  /** DRS charge per item quantity, debited on delivery (drsCharge = drsChargePerQty * qty). */
  drsChargePerQty: number;
  /** Delivery commission per kg, credited on delivery (deliveryCommission = rate *
   *  max(actual weight, deliveryCommissionMinWeightKg)). Independent of drsChargePerQty. */
  deliveryCommissionRatePerKg: number;
  /** Minimum weight (kg) for deliveryCommissionRatePerKg. */
  deliveryCommissionMinWeightKg: number;
  /** ODA charge credited to this branch's wallet per delivered shipment that carries an ODA charge. */
  odaChargeAmount: number;
  /** Admin approval: this CP may send shipments directly to another CP (not only to a hub). */
  directTransferAllowed?: boolean;
  createdBy?: string | null;
  createdDate?: string | null;
  updatedBy?: string | null;
  updatedDate?: string | null;
  version: number;
  rateLevel?: BranchRateLevel;
  homeDistrictId?: string | null;
  homeDistrictName?: string | null;
  rateType?: BranchRateType;
  /** Only on the create response — never on a read. See BranchUserResponse. */
  branchUser?: BranchUserResponse | null;
}

/**
 * Body of POST /branches — mirrors backend `CreateBranchRequest`. `branchCode` is
 * uppercased / spaces→underscores on save, then immutable. `status` is not accepted (a new
 * branch starts ACTIVE). `managerId` optional here; it also has its own assign endpoint.
 */
/**
 * The branch's login account, filled in on the same form as the branch. Every field is
 * optional: omit the block entirely and the backend derives `<branch-code>@<company>.local`
 * with a generated password. Mirrors backend `BranchUserRequest`.
 */
export interface BranchUserRequest {
  email?: string | null;
  firstName?: string | null;
  lastName?: string | null;
  mobile?: string | null;
  /** Blank means "generate one and return it once" — see BranchUserResponse. */
  password?: string | null;
}

/**
 * The account created with a branch. Present only on the POST /branches response.
 * `temporaryPassword` is populated only when the server generated it, is returned exactly
 * once and can never be read back — show it, then it is gone.
 *
 * `roleId`/`roleCode` are the company role the account was granted (`BRANCH_MANAGER`),
 * created from the default catalogue if the company had none. Distinct from the JWT role
 * authority the token carries: this one is the row the Roles screen manages.
 */
export interface BranchUserResponse {
  userId: string;
  email: string;
  temporaryPassword?: string | null;
  assignedAsManager: boolean;
  roleId?: string | null;
  roleCode?: string | null;
}

export interface CreateBranchRequest {
  branchCode: string;
  branchName: string;
  branchType: BranchType;
  email?: string | null;
  mobile?: string | null;
  alternateMobile?: string | null;
  managerId?: string | null;
  addressLine1?: string | null;
  addressLine2?: string | null;
  country?: string | null;
  state?: string | null;
  city?: string | null;
  district?: string | null;
  taluka?: string | null;
  postalCode?: string | null;
  /** Optional manual override; left null the backend geocodes the address on save. */
  latitude?: number | null;
  /** Optional manual override; left null the backend geocodes the address on save. */
  longitude?: number | null;
  openingTime?: string | null;
  closingTime?: string | null;
  workingDays?: string | null;
  allowBooking?: boolean;
  allowDelivery?: boolean;
  allowPickup?: boolean;
  allowManifest?: boolean;
  allowCashCollection?: boolean;
  allowWallet?: boolean;
  /** Omitted defaults to true on the backend. */
  instantCommission?: boolean;
  remarks?: string | null;
  /** Branch's GSTIN. Optional. */
  gstNumber?: string | null;
  /** Branch's PAN. Optional. */
  panNumber?: string | null;
  /** Omitted defaults to 18 on the backend. */
  gstPercentage?: number | null;
  /** Omitted defaults to 20 on the backend. */
  commissionOnOtherCharges?: number | null;
  /** Omitted defaults to 10 on the backend. */
  commissionOnBasicFreight?: number | null;
  /** Omitted defaults to 10 on the backend. */
  companyServiceChargePercentage?: number | null;
  /** Omitted defaults to 2 on the backend. */
  drsChargePerQty?: number | null;
  /** Omitted defaults to 1.5 on the backend. */
  deliveryCommissionRatePerKg?: number | null;
  /** Omitted defaults to 10 on the backend. */
  deliveryCommissionMinWeightKg?: number | null;
  /** Omitted defaults to 0 on the backend. */
  odaChargeAmount?: number | null;
  /** CP only; COMPANY_ADMIN only. */
  rateLevel?: BranchRateLevel | null;
  homeDistrictId?: string | null;
  /** CP only can be PER_BOX; COMPANY_ADMIN only. */
  rateType?: BranchRateType | null;
  /** Optional; a branch always gets a user, this only says who it is. */
  branchUser?: BranchUserRequest | null;
}

/**
 * Body of PUT /branches/{id} — mirrors backend `UpdateBranchRequest`. Full replacement of
 * the editable fields; carries `version`. `status` and `managerId` are changed through
 * their own endpoints, not here.
 */
export interface UpdateBranchRequest {
  branchCode: string;
  branchName: string;
  branchType: BranchType;
  email?: string | null;
  mobile?: string | null;
  alternateMobile?: string | null;
  addressLine1?: string | null;
  addressLine2?: string | null;
  country?: string | null;
  state?: string | null;
  city?: string | null;
  district?: string | null;
  taluka?: string | null;
  postalCode?: string | null;
  /** Optional manual override; left null the backend geocodes the address on save. */
  latitude?: number | null;
  /** Optional manual override; left null the backend geocodes the address on save. */
  longitude?: number | null;
  openingTime?: string | null;
  closingTime?: string | null;
  workingDays?: string | null;
  allowBooking?: boolean;
  allowDelivery?: boolean;
  allowPickup?: boolean;
  allowManifest?: boolean;
  allowCashCollection?: boolean;
  allowWallet?: boolean;
  instantCommission?: boolean;
  remarks?: string | null;
  gstNumber?: string | null;
  panNumber?: string | null;
  gstPercentage: number;
  commissionOnOtherCharges: number;
  commissionOnBasicFreight: number;
  companyServiceChargePercentage: number;
  drsChargePerQty: number;
  deliveryCommissionRatePerKg: number;
  deliveryCommissionMinWeightKg: number;
  odaChargeAmount: number;
  version: number;
  /** CP only; COMPANY_ADMIN only. Omitted or null keeps the stored value. */
  rateLevel?: BranchRateLevel | null;
  /** Omitted or null keeps the stored value; it cannot be cleared. */
  homeDistrictId?: string | null;
  /** COMPANY_ADMIN only; only a CP can be PER_BOX. Omitted or null keeps the stored value. */
  rateType?: BranchRateType | null;
}

/** Advanced-filter criteria for GET /branches. All optional; merged into the page query. */
export interface BranchSearchRequest {
  branchType?: BranchType[];
  status?: BranchStatus[];
  managerId?: string;
  city?: string;
  state?: string;
  postalCode?: string;
  allowBooking?: boolean;
  allowDelivery?: boolean;
  allowPickup?: boolean;
  search?: string;
}

/**
 * Pincode Branch Mapping — mirrors backend `BranchPincodeResponse`/`AddBranchPincodesResponse`
 * (GET/POST/DELETE `/branches/{id}/pincodes`). A pincode is served by exactly one branch per
 * company, enforced server-side; `conflicts` names the branch already holding it.
 */
export interface BranchPincode {
  id: string;
  pincodeId: string;
  pincodeCode: string;
  pincodeName?: string | null;
}

export interface BranchPincodeConflict {
  pincodeId: string;
  pincodeCode: string;
  branchId: string;
  branchCode: string;
}

export interface AddBranchPincodesResult {
  added: BranchPincode[];
  alreadyMapped: string[];
  conflicts: BranchPincodeConflict[];
}
