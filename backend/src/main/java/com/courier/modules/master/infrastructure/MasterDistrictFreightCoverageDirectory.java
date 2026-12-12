package com.courier.modules.master.infrastructure;

import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.modules.master.domain.Area;
import com.courier.modules.master.domain.AreaRepository;
import com.courier.modules.master.domain.City;
import com.courier.modules.master.domain.CityRepository;
import com.courier.modules.master.domain.District;
import com.courier.modules.master.domain.DistrictRepository;
import com.courier.modules.master.domain.State;
import com.courier.modules.master.domain.StateRepository;
import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.Pincode;
import com.courier.modules.master.domain.PincodeArea;
import com.courier.modules.master.domain.PincodeAreaRepository;
import com.courier.modules.master.domain.PincodeRepository;
import com.courier.shared.company.CompanyContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Answers District Level Freight's "which District does this destination pincode belong
 * to" question by walking the existing global geography chain — {@code Pincode.areaId ->
 * Area.cityId -> City.districtId -> District} — the same masters {@code GeographyAutoResolver}
 * and the Pincode Areas card already maintain, crossed into via {@link CompanyContext#runAs}
 * exactly like {@code MasterDistrictFreightDistrictDirectory} does for a District looked up
 * by id alone.
 */
@Component
@RequiredArgsConstructor
public class MasterDistrictFreightCoverageDirectory implements PincodeCoverageLookupPort {

    private final PincodeRepository pincodeRepository;
    private final AreaRepository areaRepository;
    private final CityRepository cityRepository;
    private final DistrictRepository districtRepository;
    private final StateRepository stateRepository;
    private final PincodeAreaRepository pincodeAreaRepository;
    private final jakarta.persistence.EntityManager entityManager;

    /** Two queries for a whole page: pincode -> its own district, and pincode+Area -> that
     *  Area's district. Same chains as {@link #findByPincode} / {@link #findByPincodeAndArea}. */
    @Override
    @Transactional(readOnly = true)
    public java.util.Map<String, String> districtNames(java.util.Collection<DistrictQuery> queries) {
        java.util.Set<String> codes = new java.util.HashSet<>();
        for (DistrictQuery q : queries) {
            if (q.pincode() != null && !q.pincode().isBlank()) codes.add(q.pincode().trim());
        }
        java.util.Map<String, String> out = new java.util.HashMap<>();
        if (codes.isEmpty()) return out;
        UUID platform = GlobalMasters.PLATFORM_COMPANY_ID;
        return CompanyContext.runAs(platform, () -> {
            java.util.Map<String, String> byPincode = new java.util.HashMap<>();
            for (Object[] r : entityManager.createQuery(
                    "select p.code, d.name from Pincode p, Area a, City c, District d "
                            + "where a.id = p.areaId and c.id = a.cityId and d.id = c.districtId "
                            + "and p.companyId = :cid and a.companyId = :cid and c.companyId = :cid "
                            + "and d.companyId = :cid and p.code in :codes", Object[].class)
                    .setParameter("cid", platform).setParameter("codes", codes).getResultList()) {
                byPincode.put((String) r[0], (String) r[1]);
            }
            java.util.Map<String, String> byArea = new java.util.HashMap<>();
            for (Object[] r : entityManager.createQuery(
                    "select p.code, pa.areaId, d.name from Pincode p, PincodeArea pa, Area a, City c, District d "
                            + "where pa.pincodeId = p.id and a.id = pa.areaId and c.id = a.cityId "
                            + "and d.id = c.districtId and p.companyId = :cid and pa.companyId = :cid "
                            + "and a.companyId = :cid and c.companyId = :cid and d.companyId = :cid "
                            + "and p.code in :codes", Object[].class)
                    .setParameter("cid", platform).setParameter("codes", codes).getResultList()) {
                byArea.put(PincodeCoverageLookupPort.districtKey((String) r[0], (UUID) r[1]), (String) r[2]);
            }
            for (DistrictQuery q : queries) {
                if (q.pincode() == null || q.pincode().isBlank()) continue;
                String key = PincodeCoverageLookupPort.districtKey(q.pincode(), q.areaId());
                String name = q.areaId() != null ? byArea.get(key) : null;
                if (name == null) name = byPincode.get(q.pincode().trim());
                if (name != null) out.put(key, name);
            }
            return out;
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CoverageRef> findByPincode(String pincodeCode) {
        if (pincodeCode == null || pincodeCode.isBlank()) {
            return Optional.empty();
        }
        String trimmed = pincodeCode.trim();
        return CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID, () -> {
            Pincode pincode = pincodeRepository
                    .findByCodeWithinCompany(trimmed, GlobalMasters.PLATFORM_COMPANY_ID)
                    .orElse(null);
            if (pincode == null) {
                return Optional.empty();
            }
            Area area = areaRepository
                    .findByIdWithinCompany(pincode.getAreaId(), GlobalMasters.PLATFORM_COMPANY_ID)
                    .orElse(null);
            if (area == null) {
                return Optional.empty();
            }
            City city = cityRepository
                    .findByIdWithinCompany(area.getCityId(), GlobalMasters.PLATFORM_COMPANY_ID)
                    .orElse(null);
            if (city == null) {
                return Optional.empty();
            }
            District district = districtRepository
                    .findByIdWithinCompany(city.getDistrictId(), GlobalMasters.PLATFORM_COMPANY_ID)
                    .orElse(null);
            if (district == null) {
                return Optional.empty();
            }
            return Optional.of(new CoverageRef(pincode.getId(), pincode.getCode(), pincode.isServiceable(),
                    pincode.isOdaApplicable(), district.getId(), district.getCode(), district.getName(),
                    district.isActive(), placeName(pincode, area, district), city.getId(),
                    district.getStateId(), stateName(district), stateActive(district)));
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CoverageRef> findByPincodeAndArea(String pincodeCode, UUID areaId) {
        if (pincodeCode == null || pincodeCode.isBlank() || areaId == null) {
            return Optional.empty();
        }
        String trimmed = pincodeCode.trim();
        return CompanyContext.runAs(GlobalMasters.PLATFORM_COMPANY_ID, () -> {
            Pincode pincode = pincodeRepository
                    .findByCodeWithinCompany(trimmed, GlobalMasters.PLATFORM_COMPANY_ID)
                    .orElse(null);
            if (pincode == null) {
                return Optional.empty();
            }
            PincodeArea link = pincodeAreaRepository
                    .findByCompanyIdAndPincodeIdAndAreaId(GlobalMasters.PLATFORM_COMPANY_ID, pincode.getId(), areaId)
                    .orElse(null);
            if (link == null) {
                return Optional.empty();
            }
            Area area = areaRepository
                    .findByIdWithinCompany(areaId, GlobalMasters.PLATFORM_COMPANY_ID)
                    .orElse(null);
            if (area == null) {
                return Optional.empty();
            }
            City city = cityRepository
                    .findByIdWithinCompany(area.getCityId(), GlobalMasters.PLATFORM_COMPANY_ID)
                    .orElse(null);
            if (city == null) {
                return Optional.empty();
            }
            District district = districtRepository
                    .findByIdWithinCompany(city.getDistrictId(), GlobalMasters.PLATFORM_COMPANY_ID)
                    .orElse(null);
            if (district == null) {
                return Optional.empty();
            }
            return Optional.of(new CoverageRef(pincode.getId(), pincode.getCode(), pincode.isServiceable(),
                    link.isOdaApplicable(), district.getId(), district.getCode(), district.getName(),
                    // District, not City: City rows come from India Post's postal *Division*
                    // (Shahada's is "Dhule" though its district is Nandurbar).
                    district.isActive(), area.getName() + ", " + district.getName(), city.getId(),
                    district.getStateId(), stateName(district), stateActive(district)));
        });
    }

    /** Some pincode rows carry their own code as the name; "411005" is not a city, so those use the area. */
    private static String placeName(Pincode pincode, Area area, District district) {
        String name = pincode.getName();
        return name == null || name.isBlank() || name.trim().equals(pincode.getCode())
                ? area.getName() + ", " + district.getName()
                : name;
    }

    /** Called inside {@code runAs(PLATFORM)}: the state of a district, which every district has. */
    private String stateName(District district) {
        return state(district).map(State::getName).orElse(null);
    }

    private boolean stateActive(District district) {
        return state(district).map(State::isActive).orElse(false);
    }

    private Optional<State> state(District district) {
        return stateRepository.findByIdWithinCompany(district.getStateId(), GlobalMasters.PLATFORM_COMPANY_ID);
    }
}
