package com.courier.modules.districtfreight.application;

import com.courier.modules.districtfreight.application.CpBoxRateService.SaveCommand;
import com.courier.modules.districtfreight.application.CpBoxRateService.UpsertOutcome;
import com.courier.modules.districtfreight.domain.CpBoxRate;
import com.courier.modules.districtfreight.domain.CpBoxRateRepository;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Sets up a per-box CP's rates from a spreadsheet with a Rate Per Box column and a Pin Code or
 * District column. Rows are grouped by district: one rate per district is saved (created, or updated
 * if on file for that CP), a district with differing rows is refused as a whole, and nothing is ever
 * deleted (see {@link BoxRateImport}).
 *
 * <p>Neither method runs in a transaction, so each district's {@link CpBoxRateService#upsert}
 * commits or rolls back on its own.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CpBoxRateExcelImportService {

    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "')";

    /** @param status OK (preview), CREATED, UPDATED or ERROR */
    public record RowResult(int rowNumber, String pincode, String districtName, BigDecimal ratePerBox,
                            String status, String message) {
    }

    public record ImportResult(int totalRows, int okDistricts, int failedRows, List<RowResult> rows) {
    }

    private final CpBoxRateService rateService;
    private final CpBoxRateRepository repository;
    private final PincodeCoverageLookupPort pincodeLookup;
    private final DistrictLookupPort districtLookup;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize(WRITE)
    public ImportResult preview(UUID branchId, MultipartFile file) {
        return run(branchId, file, true);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize(WRITE)
    public ImportResult importRates(UUID branchId, MultipartFile file) {
        return run(branchId, file, false);
    }

    public byte[] template() {
        return BoxRateSheet.template();
    }

    private ImportResult run(UUID branchId, MultipartFile file, boolean dryRun) {
        UUID companyId = CompanyContext.requireCompanyId();
        rateService.requireBoxRateCp(branchId);
        List<BoxRateSheet.Row> sheetRows = BoxRateSheet.read(file);

        BoxRateImport.Result result = new BoxRateImport(pincodeLookup, districtLookup)
                .run(sheetRows, target(companyId, branchId), dryRun);

        log.info("CP box rate Excel import ({}) for branch {} in company {}: {} row(s), {} district(s) ok, "
                        + "{} row(s) failed",
                dryRun ? "preview" : "commit", branchId, companyId, sheetRows.size(), result.okDistricts(),
                result.failedRows());
        return new ImportResult(result.totalRows(), result.okDistricts(), result.failedRows(), result.rows().stream()
                .map(r -> new RowResult(r.rowNumber(), r.pincode(), r.districtName(), r.ratePerBox(), r.status(),
                        r.message()))
                .toList());
    }

    private BoxRateImport.Target target(UUID companyId, UUID branchId) {
        // A plain read: findByBranchAndDistrict locks, which needs a transaction and there is none here.
        Set<UUID> inactive = repository.findByBranch(companyId, branchId).stream()
                .filter(r -> !r.isActive())
                .map(CpBoxRate::getDistrictId)
                .collect(Collectors.toSet());
        return new BoxRateImport.Target() {
            @Override
            public BoxRateImport.Amounts stored(BigDecimal rate, BigDecimal odaCharge) {
                // The entity rounds to the stored scale and checks the limits.
                CpBoxRate probe = CpBoxRate.builder().ratePerBox(rate).build();
                if (odaCharge != null) {
                    probe.setOdaCharge(odaCharge);
                }
                probe.applyInvariants();
                return new BoxRateImport.Amounts(probe.getRatePerBox(), probe.getOdaCharge());
            }

            @Override
            public boolean isInactive(UUID districtId) {
                return inactive.contains(districtId);
            }

            @Override
            public boolean upsert(BoxRateImport.Change change) {
                return rateService.upsert(new SaveCommand(branchId, change.districtId(), change.rate(),
                        change.odaApplicable(), change.odaCharge(), null)) == UpsertOutcome.CREATED;
            }
        };
    }
}
