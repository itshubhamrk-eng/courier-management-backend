/**
 * District to District Freight — mirrors backend `SaveDistrictToDistrictFreightRequest` and
 * `DistrictToDistrictFreightResponse`. A rate runs from a District to either a District or a
 * whole State. Weight slabs, level and status are the same as District Level Freight's.
 */
import { DistrictFreightLevel, DistrictFreightStatus } from './district-level-freight.model';

export interface D2dFreight {
  id: string;
  companyId: string;
  fromDistrictId: string;
  fromDistrictName: string | null;
  /** Null on a State-level row. */
  toDistrictId: string | null;
  toDistrictName: string | null;
  /** Set only on a State-level row. */
  toStateId: string | null;
  toStateName: string | null;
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

/** Body of POST and PUT /district-to-district-freight. */
export interface SaveDistrictToDistrictFreightRequest {
  fromDistrictId: string;
  /** Exactly one of toDistrictId / toStateId is set. */
  toDistrictId: string | null;
  toStateId: string | null;
  rate1To15: number;
  rate16To50: number;
  rate51To100: number;
  rate101To1000: number;
  rate1001To1500: number;
  rate1501To2000: number;
  odaApplicable: boolean;
  odaCharge: number;
  status: DistrictFreightStatus;
  /** Required on PUT (the loaded row's version); not sent on create. */
  version?: number;
}
