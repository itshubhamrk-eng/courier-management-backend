package com.courier.modules.districtfreight.application;

import com.courier.modules.districtfreight.api.dto.DistrictToDistrictFreightSearchRequest;
import com.courier.modules.districtfreight.api.dto.SaveDistrictToDistrictFreightRequest;
import com.courier.modules.districtfreight.domain.DistrictToDistrictFreight;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

/**
 * Use cases for District to District Freight rate setup: {@code COMPANY_ADMIN} writes,
 * {@code COMPANY_ADMIN} and {@code BRANCH_MANAGER} read.
 */
public interface DistrictToDistrictFreightService {

    DistrictToDistrictFreight create(SaveDistrictToDistrictFreightRequest request);

    DistrictToDistrictFreight update(UUID id, SaveDistrictToDistrictFreightRequest request);

    DistrictToDistrictFreight getById(UUID id);

    Page<DistrictToDistrictFreight> search(DistrictToDistrictFreightSearchRequest search, Pageable pageable);

    /** Soft delete. The deleted row keeps holding its From + To pair. */
    void delete(UUID id);
}
