package com.courier.modules.ewaybill.api;

import com.courier.modules.ewaybill.api.dto.CorrectEwayBillRequest;
import com.courier.modules.ewaybill.api.dto.CreateEwayBillRequest;
import com.courier.modules.ewaybill.api.dto.EwayBillDetailResponse;
import com.courier.modules.ewaybill.api.dto.EwayBillResponse;
import com.courier.modules.ewaybill.api.dto.UpdateEwayBillRequest;
import com.courier.modules.ewaybill.application.EwayBillPreflight;
import com.courier.modules.ewaybill.application.EwayBillService;
import com.courier.modules.ewaybill.application.command.CorrectEwayBillCommand;
import com.courier.modules.ewaybill.application.command.CreateEwayBillCommand;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.ewaybill.application.command.UpdateEwayBillCommand;
import com.courier.modules.ewaybill.domain.EwayBill;
import org.springframework.stereotype.Component;

import java.util.List;

/** Wire contract <-> application/domain types for E-Way Bill Management. */
@Component
public class EwayBillMapper {

    public CreateEwayBillCommand toCommand(CreateEwayBillRequest r) {
        return new CreateEwayBillCommand(r.shipmentId(), new EwayBillDataCommand(
                r.ewayBillNumber(), r.invoiceNumber(), r.invoiceDate(), r.invoiceValue(),
                r.documentType(), r.documentNumber(), r.documentDate(), r.transporterId(),
                r.vehicleNumber(), r.distance(), r.validFrom(), r.validUntil(),
                r.documentUrl(), r.remarks(), r.consignorGstin(), r.consigneeGstin()));
    }

    public UpdateEwayBillCommand toCommand(UpdateEwayBillRequest r) {
        return new UpdateEwayBillCommand(r.version(), new EwayBillDataCommand(
                r.ewayBillNumber(), r.invoiceNumber(), r.invoiceDate(), r.invoiceValue(),
                r.documentType(), r.documentNumber(), r.documentDate(), r.transporterId(),
                r.vehicleNumber(), r.distance(), r.validFrom(), r.validUntil(),
                r.documentUrl(), r.remarks(), r.consignorGstin(), r.consigneeGstin()));
    }

    public CorrectEwayBillCommand toCommand(CorrectEwayBillRequest r) {
        return new CorrectEwayBillCommand(r.version(), r.documentType(), r.documentNumber(), r.documentDate(),
                r.invoiceValue(), r.distance(), toParty(r.consignor()), toParty(r.consignee()),
                r.lines().stream().map(l -> new EwayBillService.GoodsLine(l.productName(), l.hsnCode(), l.quantity(),
                        l.quantityUnit() == null ? null : l.quantityUnit().name(), l.taxableValue(), l.cgstRate(),
                        l.sgstRate(), l.igstRate(), l.cessRate())).toList());
    }

    private static CorrectEwayBillCommand.Party toParty(CorrectEwayBillRequest.Party p) {
        return new CorrectEwayBillCommand.Party(p.gstin(), p.name(), p.address(), p.place(), p.pincode(),
                p.stateCode());
    }

    /** Shows the data as it is sent: the document number falls back to the invoice's, the name to the trade name. */
    public EwayBillDetailResponse toResponse(EwayBillService.EwayBillDetail detail) {
        EwayBill b = detail.bill();
        return new EwayBillDetailResponse(b.getId(), b.getShipmentId(), b.getVersion(), b.getStatus().name(),
                b.getEwayBillNumber(), b.getLastError(),
                b.getLastAttemptOutcome() == null ? null : b.getLastAttemptOutcome().name(),
                b.getDocumentType() == null ? null : b.getDocumentType().name(),
                orElse(b.getDocumentNumber(), b.getInvoiceNumber()),
                b.getDocumentDate() != null ? b.getDocumentDate() : b.getInvoiceDate(),
                b.getInvoiceValue(), b.getDistance(), b.getTaxableValue(), b.getCgstAmount(), b.getSgstAmount(),
                b.getIgstAmount(), b.getCessAmount(),
                new EwayBillDetailResponse.Party(b.getConsignorGstin(),
                        orElse(b.getConsignorTradeName(), b.getConsignorName()), b.getConsignorAddress(),
                        b.getConsignorPlace(), b.getConsignorPincode(), b.getConsignorStateCode()),
                new EwayBillDetailResponse.Party(b.getConsigneeGstin(),
                        orElse(b.getConsigneeTradeName(), b.getConsigneeName()), b.getConsigneeAddress(),
                        b.getConsigneePlace(), b.getConsigneePincode(), b.getConsigneeStateCode()),
                detail.lines().stream().map(l -> new EwayBillDetailResponse.Line(l.getProductName(), l.getHsnCode(),
                        l.getQuantity(), l.getQuantityUnit() == null ? null : l.getQuantityUnit().name(),
                        l.getTaxableValue(), l.getCgstRate(), l.getSgstRate(), l.getIgstRate(),
                        l.getCessRate())).toList(),
                toProblems(detail.checks().errors()), toProblems(detail.checks().warnings()));
    }

    private static List<EwayBillDetailResponse.Problem> toProblems(List<EwayBillPreflight.Problem> problems) {
        return problems.stream().map(p -> new EwayBillDetailResponse.Problem(p.field(), p.message())).toList();
    }

    private static String orElse(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    public EwayBillResponse toResponse(EwayBill b) {
        return new EwayBillResponse(
                b.getId(), b.getShipmentId(), b.getEwayBillNumber(),
                b.getInvoiceNumber(), b.getInvoiceDate(), b.getInvoiceValue(),
                b.getDocumentType() == null ? null : b.getDocumentType().name(),
                b.getDocumentNumber(), b.getDocumentDate(),
                b.getConsignorGstin(), b.getConsigneeGstin(),
                b.getTransporterId(), b.getVehicleNumber(), b.getTransportMode(), b.getDistance(),
                b.getValidFrom(), b.getValidUntil(),
                b.getStatus().name(),
                b.getProviderName(), b.getProviderReference(),
                b.getPartAGeneratedAt(), b.getPartBGeneratedAt(),
                b.getLastError(), b.getRetryCount(),
                b.getDocumentUrl(), b.getRemarks(),
                b.getCreatedBy(), b.getCreatedAt(), b.getUpdatedBy(), b.getUpdatedAt(), b.getVersion(),
                b.isTestBill());
    }
}
