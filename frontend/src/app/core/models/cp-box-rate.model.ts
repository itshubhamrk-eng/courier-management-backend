/** Per-box CP rates — mirrors the backend `/cp-box-rates` contract one-to-one. */
import { BoxRateImportResult } from './customer-box-rate.model';

/** One CP's rate per box to one destination district (`BoxRateResponse`). */
export interface CpBoxRate {
  id: string;
  branchId: string;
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
export interface SaveCpBoxRateRequest {
  branchId: string;
  districtId: string;
  ratePerBox: number;
  odaApplicable?: boolean;
  odaCharge?: number | null;
  version?: number;
}

/** The import result has the same shape as the customer box rate import's. */
export type CpBoxRateImportResult = BoxRateImportResult;
