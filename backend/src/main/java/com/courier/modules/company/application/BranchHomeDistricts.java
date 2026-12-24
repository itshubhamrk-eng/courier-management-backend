package com.courier.modules.company.application;

import com.courier.modules.master.domain.District;
import com.courier.modules.master.domain.DistrictRepository;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * A branch's home district, read from the District master. District is global, so the read
 * crosses into {@link GlobalMasters#PLATFORM_COMPANY_ID} for the duration of the lookup.
 */
@Component
@RequiredArgsConstructor
public class BranchHomeDistricts {

    private final DistrictRepository districts;

    /** @return the district's name, or empty when there is no such district */
    @Transactional(readOnly = true)
    public Optional<String> nameOf(UUID districtId) {
        if (districtId == null) {
            return Optional.empty();
        }
        return CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID, () ->
                districts.findByIdWithinCompany(districtId, GlobalMasters.PLATFORM_COMPANY_ID)
                        .map(District::getName));
    }
}
