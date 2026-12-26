/** Per-box customer rates — mirrors the backend `/customer-box-rates` contract one-to-one. */

/** One customer's rate per box from one district to another (`BoxRateResponse`); `districtId` is the To district. */
export interface BoxRate {
  id: string;
  customerId: string;
  /** Absent on a row saved before From districts existed ("From: not set"). */
  fromDistrictId?: string | null;
  fromDistrictName?: string | null;
  districtId: string;
  districtName?: string | null;
  stateName?: string | null;
  ratePerBox: number;
  odaApplicable: boolean;
  odaCharge: number;
  status: 'ACTIVE' | 'INACTIVE';
  version: number;
}

/** Body of POST and PUT (`SaveRequest`). `version` is used on update only. */
export interface SaveBoxRateRequest {
  customerId: string;
  fromDistrictId: string;
  districtId: string;
  ratePerBox: number;
  odaApplicable?: boolean;
  odaCharge?: number | null;
  version?: number;
}

/** `status`: OK on preview; CREATED or UPDATED on import; ERROR on either. */
export interface BoxRateRowResult {
  rowNumber: number;
  pincode: string | null;
  districtName: string | null;
  ratePerBox: number | null;
  status: 'OK' | 'CREATED' | 'UPDATED' | 'ERROR' | string;
  message: string | null;
}

export interface BoxRateImportResult {
  totalRows: number;
  okDistricts: number;
  failedRows: number;
  rows: BoxRateRowResult[];
}
