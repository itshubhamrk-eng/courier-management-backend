package com.courier.modules.customerpricing.application;

import com.courier.modules.customerpricing.application.CustomerBoxRateService.SaveCommand;
import com.courier.modules.customerpricing.application.CustomerBoxRateService.UpsertOutcome;
import com.courier.modules.customerpricing.domain.CustomerBoxRate;
import com.courier.modules.customerpricing.domain.CustomerBoxRateRepository;
import com.courier.modules.districtfreight.application.BoxRateImport;
import com.courier.modules.districtfreight.application.BoxRateSheet;
import com.courier.modules.districtfreight.domain.DistrictLookupPort;
import com.courier.modules.districtfreight.domain.PincodeCoverageLookupPort;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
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
import java.util.UUID;

/**
 * Sets up a per-box customer's rates from one chosen From district, from a spreadsheet with a Rate Per
 * Box column and a Pin Code or District column (the To district). Rows are grouped by To district: one
 * rate per district is saved (created, or updated if on file for that From district), a district with
 * differing rows is refused as a whole, and nothing is ever deleted (see {@link BoxRateImport}).
 *
 * <p>Neither method runs in a transaction, so each district's {@link CustomerBoxRateService#upsert}
 * commits or rolls back on its own.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerBoxRateExcelImportService {

    private static final String WRITE = "hasRole('" + Roles.COMPANY_ADMIN + "') "
            + "or hasAuthority('CUSTOMER_RATE_CREATE') or hasAuthority('CUSTOMER_RATE_UPDATE')";

    /** @param status OK (preview), CREATED, UPDATED or ERROR */
    public record RowResult(int rowNumber, String pincode, String districtName, BigDecimal ratePerBox,
                            String status, String message) {
    }

    public record ImportResult(int totalRows, int okDistricts, int failedRows, List<RowResult> rows) {
    }

    private final CustomerBoxRateService rateService;
    private final CustomerBoxRateRepository repository;
    private final PincodeCoverageLookupPort pincodeLookup;
    private final DistrictLookupPort districtLookup;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize(WRITE)
    public ImportResult preview(UUID customerId, UUID fromDistrictId, MultipartFile file) {
        return run(customerId, fromDistrictId, file, true);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize(WRITE)
    public ImportResult importRates(UUID customerId, UUID fromDistrictId, MultipartFile file) {
        return run(customerId, fromDistrictId, file, false);
    }

    public byte[] template() {
        return BoxRateSheet.template();
    }

    // -------------------------------------------------------------------- pipeline

    private ImportResult run(UUID customerId, UUID fromDistrictId, MultipartFile file, boolean dryRun) {
        UUID companyId = CompanyContext.requireCompanyId();
        rateService.requireBoxRateCustomer(customerId);
        requireFromDistrict(fromDistrictId);
        List<BoxRateSheet.Row> sheetRows = BoxRateSheet.read(file);

        BoxRateImport.Result result = new BoxRateImport(pincodeLookup, districtLookup)
                .run(sheetRows, target(companyId, customerId, fromDistrictId), dryRun);

        log.info("Customer box rate Excel import ({}) for customer {} from district {} in company {}: {} row(s), "
                        + "{} district(s) ok, {} row(s) failed",
                dryRun ? "preview" : "commit", customerId, fromDistrictId, companyId, sheetRows.size(),
                result.okDistricts(), result.failedRows());
        return new ImportResult(result.totalRows(), result.okDistricts(), result.failedRows(), result.rows().stream()
                .map(r -> new RowResult(r.rowNumber(), r.pincode(), r.districtName(), r.ratePerBox(), r.status(),
                        r.message()))
                .toList());
    }

    /** Checked before the file is read, so a bad From district never yields row results. */
    private void requireFromDistrict(UUID fromDistrictId) {
        if (fromDistrictId == null) {
            throw new BusinessRuleException("A From district is required.");
        }
        DistrictLookupPort.DistrictRef from = districtLookup.findDistrict(fromDistrictId)
                .orElseThrow(() -> new BusinessRuleException("From district is not on file."));
        if (!from.active()) {
            throw new BusinessRuleException(
                    "District %s is inactive and cannot be used as a From district.".formatted(from.code()));
        }
    }

    private BoxRateImport.Target target(UUID companyId, UUID customerId, UUID fromDistrictId) {
        return new BoxRateImport.Target() {
            @Override
            public BoxRateImport.Amounts stored(BigDecimal rate, BigDecimal odaCharge) {
                // The entity rounds to the stored scale and checks the limits.
                CustomerBoxRate probe = CustomerBoxRate.builder().ratePerBox(rate).build();
                if (odaCharge != null) {
                    probe.setOdaCharge(odaCharge);
                }
                probe.applyInvariants();
                return new BoxRateImport.Amounts(probe.getRatePerBox(), probe.getOdaCharge());
            }

            @Override
            public boolean isInactive(UUID districtId) {
                return repository.findByCustomerAndDistricts(companyId, customerId, fromDistrictId, districtId)
                        .map(r -> !r.isActive())
                        .orElse(false);
            }

            @Override
            public boolean upsert(BoxRateImport.Change change) {
                return rateService.upsert(new SaveCommand(customerId, fromDistrictId, change.districtId(),
                        change.rate(), change.odaApplicable(), change.odaCharge(), null)) == UpsertOutcome.CREATED;
            }
        };
    }
}
