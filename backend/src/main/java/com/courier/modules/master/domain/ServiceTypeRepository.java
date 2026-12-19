package com.courier.modules.master.domain;

import java.util.List;
import java.util.UUID;

/** Service types. */
public interface ServiceTypeRepository extends MasterDataRepository<ServiceType> {

    /** By name, case ignored — Bulk Booking lets a file name the service type instead of its code. */
    List<ServiceType> findByCompanyIdAndNameIgnoreCase(UUID companyId, String name);
}
