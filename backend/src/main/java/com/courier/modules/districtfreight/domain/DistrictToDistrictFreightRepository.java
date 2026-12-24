package com.courier.modules.districtfreight.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;
import java.util.UUID;

/** District-to-district rate rows, within a company. */
public interface DistrictToDistrictFreightRepository
        extends JpaRepository<DistrictToDistrictFreight, UUID>, JpaSpecificationExecutor<DistrictToDistrictFreight> {

    Optional<DistrictToDistrictFreight> findByCompanyIdAndFromDistrictIdAndToDistrictId(
            UUID companyId, UUID fromDistrictId, UUID toDistrictId);

    Optional<DistrictToDistrictFreight> findByCompanyIdAndFromDistrictIdAndToStateId(
            UUID companyId, UUID fromDistrictId, UUID toStateId);
}
