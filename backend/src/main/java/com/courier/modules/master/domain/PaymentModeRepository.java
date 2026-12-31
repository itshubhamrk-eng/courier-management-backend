package com.courier.modules.master.domain;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/** Payment modes. */
public interface PaymentModeRepository extends MasterDataRepository<PaymentMode> {

    /** TO_PAY-shaped modes for a company — collects at delivery, but is not cash-on-delivery
     *  (the consignee's amount). Used by the dashboard's "TO_PAY awaiting delivery" count,
     *  which needs the actual ids to filter shipments on rather than a fixed code. */
    List<PaymentMode> findByCompanyIdAndCollectAtDeliveryTrueAndCashOnDeliveryFalse(UUID companyId);

    /** TBB modes of a company: billed to a credit account, or coded {@code TBB}. Backs
     *  {@code TbbChargeVisibility}, which hides their money from everyone but Company Admin. */
    @Query("select e.id from PaymentMode e where e.companyId = :companyId "
            + "and (e.requiresCreditAccount = true or upper(e.code) = 'TBB')")
    List<UUID> findTbbModeIds(@Param("companyId") UUID companyId);
}
