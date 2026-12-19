package com.courier.modules.master.infrastructure;

import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.State;
import com.courier.modules.master.domain.StateRepository;
import com.courier.modules.shipment.domain.GstStateLookupPort;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Pincode -> state (via the same chain {@link PincodeCoverageLookupPort} walks) -> GST state code. */
@Component
@RequiredArgsConstructor
public class MasterGstStateDirectory implements GstStateLookupPort {

    private final PincodeCoverageLookupPort coverage;
    private final StateRepository stateRepository;

    @Override
    public Optional<String> gstStateCodeForPincode(String pincode) {
        if (pincode == null || pincode.isBlank()) {
            return Optional.empty();
        }
        return coverage.findByPincode(pincode.trim())
                .map(PincodeCoverageLookupPort.CoverageRef::stateId)
                .flatMap(stateId -> CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID,
                        () -> stateRepository.findByIdWithinCompany(stateId, GlobalMasters.PLATFORM_COMPANY_ID)))
                .map(State::getGstStateCode)
                .map(String::trim)
                .filter(code -> code.matches("[0-9]{2}"));
    }
}
