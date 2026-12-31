package com.courier.modules.customerbilling.application;

import com.courier.modules.customer.domain.BillingFrequency;
import com.courier.modules.customerbilling.domain.BillingFirm;
import com.courier.modules.customerbilling.domain.BillingFirmRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLineRepository;
import com.courier.modules.customerbilling.domain.CustomerInvoiceRepository;
import com.courier.modules.customerbilling.domain.InvoiceSource;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.audit.domain.AuditAction;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Builds one invoice for one TBB customer from every non-cancelled booking that is not
 * already on a live invoice. No authorisation of its own — callers are the admin service
 * (COMPANY_ADMIN) and the billing-cycle job (no user at all) — but the company must be bound
 * in {@link CompanyContext}: every query is scoped to it explicitly, since native SQL bypasses
 * the Hibernate company filter.
 *
 * <p>Shipments are matched to the customer on the consignor's mobile (a shipment stores plain
 * sender values, never a customer id). A booking on payment mode PAID is listed but counted as
 * {@code prepaid} — it was settled at the counter.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerInvoiceGenerator {

    private static final int NUMBER_ATTEMPTS = 20;

    private final CustomerInvoiceRepository invoices;
    private final CustomerInvoiceLineRepository lines;
    private final BillingFirmRepository firms;
    private final AuditService auditService;

    @PersistenceContext
    private EntityManager em;

    /** An unbilled booking, as read from {@code shipments}. */
    public record Unbilled(UUID shipmentId, String shipmentNumber, LocalDate bookingDate, String consignee,
                           String destinationPincode, int quantity, BigDecimal weight, String paymentMode,
                           boolean prepaid, BigDecimal gst, BigDecimal amount) {
    }

    public record CustomerBillingInfo(UUID id, String mobile, String type, String status, BillingFrequency frequency) {
    }

    @Transactional(readOnly = true)
    public CustomerBillingInfo customerInfo(UUID customerId) {
        UUID company = requireCompany();
        @SuppressWarnings("unchecked")
        List<Object[]> r = em.createNativeQuery("SELECT mobile, customer_type, status, billing_frequency FROM customers "
                        + "WHERE id = :id AND company_id = :c AND deleted = 0")
                .setParameter("id", TimeOrderedUuid.toBytes(customerId))
                .setParameter("c", TimeOrderedUuid.toBytes(company)).getResultList();
        if (r.isEmpty()) {
            throw new BusinessRuleException("No such customer: " + customerId);
        }
        Object[] row = r.get(0);
        return new CustomerBillingInfo(customerId, String.valueOf(row[0]), String.valueOf(row[1]),
                String.valueOf(row[2]), BillingFrequency.valueOf(String.valueOf(row[3])));
    }

    /** Every booking of the customer, booked on or before {@code upTo}, not cancelled and not on a live invoice.
     *  A "Rate Not Setup" booking is held back until its rate is added and it is priced: billed now it
     *  would go out at zero. */
    @Transactional(readOnly = true)
    public List<Unbilled> unbilled(UUID customerId, LocalDate upTo) {
        UUID company = requireCompany();
        CustomerBillingInfo c = customerInfo(customerId);
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery(
                "SELECT s.id, s.shipment_number, s.created_at, s.receiver_name, s.delivery_pincode, "
                        + "s.number_of_packages, s.actual_weight, pm.name, pm.code, sc.gst_amount, sc.net_amount "
                        + "FROM shipments s LEFT JOIN shipment_charges sc ON sc.shipment_id = s.id AND sc.deleted = 0 "
                        + "LEFT JOIN master_payment_modes pm ON pm.id = s.payment_mode_id "
                        + "WHERE s.company_id = :c AND s.deleted = 0 AND s.status <> 'CANCELLED' "
                        + "AND s.rate_not_set = 0 "
                        + "AND s.sender_contact = :mobile AND s.created_at < :before "
                        + "AND NOT EXISTS (SELECT 1 FROM customer_invoice_lines l WHERE l.shipment_id = s.id AND l.deleted = 0) "
                        + "ORDER BY s.created_at, s.shipment_number")
                .setParameter("c", TimeOrderedUuid.toBytes(company))
                .setParameter("mobile", c.mobile())
                .setParameter("before", Timestamp.from(upTo.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)))
                .getResultList();
        List<Unbilled> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(new Unbilled(uuid(r[0]), String.valueOf(r[1]), ((Timestamp) r[2]).toLocalDateTime().toLocalDate(),
                    r[3] == null ? null : r[3].toString(), r[4] == null ? null : r[4].toString(),
                    r[5] == null ? 0 : ((Number) r[5]).intValue(), dec(r[6], 3), r[7] == null ? null : r[7].toString(),
                    "PAID".equals(r[8]), dec(r[9], 2), dec(r[10], 2)));
        }
        return out;
    }

    /** Builds (not saves) the invoice line for one unbilled booking. */
    public static CustomerInvoiceLine lineFor(UUID invoiceId, Unbilled u) {
        return CustomerInvoiceLine.builder().invoiceId(invoiceId).shipmentId(u.shipmentId())
                .shipmentNumber(u.shipmentNumber()).bookingDate(u.bookingDate()).consignee(u.consignee())
                .destinationPincode(u.destinationPincode()).quantity(u.quantity()).actualWeight(u.weight())
                .paymentMode(u.paymentMode()).prepaid(u.prepaid()).gstAmount(u.gst()).amount(u.amount()).build();
    }

    /**
     * Invoices everything unbilled up to {@code periodTo} under the Company Profile. Empty when there is nothing to bill.
     */
    @Transactional
    public Optional<CustomerInvoice> generate(UUID customerId, LocalDate periodTo, InvoiceSource source) {
        return generate(customerId, periodTo, source, null);
    }

    /**
     * Invoices everything unbilled up to {@code periodTo} under billing firm {@code firmId}
     * (null = the Company Profile). The firm must be active; the invoice keeps a snapshot of it and
     * takes the next number in that firm's own series. Empty when there is nothing to bill.
     */
    @Transactional
    public Optional<CustomerInvoice> generate(UUID customerId, LocalDate periodTo, InvoiceSource source, UUID firmId) {
        UUID company = requireCompany();
        BillingFirm firm = null;
        if (firmId != null) {
            firm = firms.findOne(firmId, company).orElseThrow(() -> new BusinessRuleException("No such billing firm."));
            if (!firm.isActive()) {
                throw new BusinessRuleException("Billing firm " + firm.getFirmName() + " is inactive. Activate it or choose another.");
            }
        }
        CustomerBillingInfo customer = customerInfo(customerId);
        List<Unbilled> items = unbilled(customerId, periodTo);
        if (items.isEmpty()) {
            return Optional.empty();
        }
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        BigDecimal gst = BigDecimal.ZERO, total = BigDecimal.ZERO, prepaid = BigDecimal.ZERO, weight = BigDecimal.ZERO;
        int qty = 0;
        for (Unbilled u : items) {
            gst = gst.add(u.gst()); total = total.add(u.amount()); weight = weight.add(u.weight()); qty += u.quantity();
            if (u.prepaid()) prepaid = prepaid.add(u.amount());
        }
        CustomerInvoice invoice = CustomerInvoice.builder()
                .customerId(customerId).invoiceNumber(nextNumber(company, firm, today)).invoiceDate(today)
                .billingFirmId(firm == null ? null : firm.getId())
                .firmName(firm == null ? null : firm.getFirmName())
                .firmGstin(firm == null ? null : firm.getGstNumber())
                .firmAddress(firm == null ? null : firm.getAddress())
                .firmContact(firm == null ? null : firm.contactLine())
                .periodFrom(items.get(0).bookingDate()).periodTo(periodTo)
                .billingFrequency(customer.frequency()).source(source)
                .shipmentsCount(items.size()).totalQuantity(qty).totalWeight(weight)
                .gstAmount(gst).totalAmount(total).prepaidAmount(prepaid).build();
        invoice.refreshStatus();
        CustomerInvoice saved = invoices.save(invoice);
        for (Unbilled u : items) {
            lines.save(CustomerInvoiceLine.builder().invoiceId(saved.getId()).shipmentId(u.shipmentId())
                    .shipmentNumber(u.shipmentNumber()).bookingDate(u.bookingDate()).consignee(u.consignee())
                    .destinationPincode(u.destinationPincode()).quantity(u.quantity()).actualWeight(u.weight())
                    .paymentMode(u.paymentMode()).prepaid(u.prepaid()).gstAmount(u.gst()).amount(u.amount()).build());
        }
        log.info("Customer invoice {} ({}) generated for customer {} in company {} under {}: {} shipment(s), total {}",
                saved.getInvoiceNumber(), source, customerId, company, firm == null ? "the company profile" : firm.getFirmName(),
                items.size(), total);
        auditService.record(AuditAction.CUSTOMER_INVOICE_GENERATED, "CustomerInvoice", saved.getId(),
                Map.of("invoiceNumber", saved.getInvoiceNumber(), "customerId", customerId.toString(),
                        "source", source.name(), "shipments", items.size(), "total", total.toPlainString(),
                        "firm", firm == null ? "COMPANY_PROFILE" : firm.getFirmName()));
        return Optional.of(saved);
    }

    /** Number prefix of a series for a date: {@code BI2612-} for the Company Profile, {@code <firm prefix>2612-} for a firm. */
    public static String numberPrefix(String seriesPrefix, LocalDate date) {
        return "%s%02d%02d-".formatted(seriesPrefix, date.getYear() % 100, date.getMonthValue());
    }

    private String nextNumber(UUID company, BillingFirm firm, LocalDate date) {
        byte[] c = TimeOrderedUuid.toBytes(company);
        long seq = invoices.countEverIssuedInSeries(c, firm == null ? null : TimeOrderedUuid.toBytes(firm.getId()));
        String prefix = numberPrefix(firm == null ? BillingFirm.DEFAULT_PREFIX : firm.getInvoicePrefix(), date);
        for (int i = 0; i < NUMBER_ATTEMPTS; i++) {
            String candidate = prefix + "%04d".formatted(++seq);
            if (invoices.countNumber(c, candidate) == 0) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not allocate an invoice number");
    }

    private UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException(
                "No company is bound to this request. Invoices belong to a company."));
    }

    private static UUID uuid(Object bytes) {
        ByteBuffer b = ByteBuffer.wrap((byte[]) bytes);
        return new UUID(b.getLong(), b.getLong());
    }

    private static BigDecimal dec(Object o, int scale) {
        return o == null ? BigDecimal.ZERO.setScale(scale) : new BigDecimal(o.toString()).setScale(scale, RoundingMode.HALF_UP);
    }
}
