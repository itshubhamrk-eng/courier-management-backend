package com.courier.modules.crossing.infrastructure;

import com.courier.modules.crossing.domain.HubReceivedQueries;
import com.courier.modules.shipment.domain.ShipmentStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** JPQL over the shipment timeline, joined to the shipment for its number, boxes and weight. */
@Repository
class JpaHubReceivedQueries implements HubReceivedQueries {

    /** A receive: the dispatched shipment arrived — final branch or crossing hub. */
    static final Set<ShipmentStatus> RECEIVED = Set.of(ShipmentStatus.IN_SCAN, ShipmentStatus.READY_FOR_MANIFEST);

    private static final String FROM_WHERE = """
             from ShipmentStatusHistory h join Shipment s on s.id = h.shipmentId
            where h.companyId = :companyId and s.companyId = :companyId and s.deleted = false
              and h.branchId = :hub and h.status in :received and h.previousStatus = :dispatched
              and h.changedAt >= :from and h.changedAt < :to
              and (:search is null
                   or lower(s.shipmentNumber) like :search escape '!'
                   or lower(s.trackingNumber) like :search escape '!'
                   or exists (select 1 from Manifest m where m.id = h.manifestId and m.companyId = :companyId
                              and lower(m.manifestNumber) like :search escape '!'))
            """;

    @PersistenceContext
    private EntityManager em;

    @Override
    public Page<ReceivedScan> received(Filter filter, Pageable pageable) {
        TypedQuery<ReceivedScan> rows = bind(em.createQuery("""
                select new com.courier.modules.crossing.domain.HubReceivedQueries$ReceivedScan(
                       h.id, h.changedAt, s.id, s.shipmentNumber, s.trackingNumber, h.manifestId,
                       s.toCity, s.deliveryBranchId, s.numberOfPackages, s.chargeableWeight, h.changedBy)
                """ + FROM_WHERE + " order by h.changedAt desc, h.id desc", ReceivedScan.class), filter);
        if (pageable.isPaged()) {
            rows.setFirstResult((int) pageable.getOffset());
            rows.setMaxResults(pageable.getPageSize());
        }
        List<ReceivedScan> content = rows.getResultList();
        long total = pageable.isPaged() ? totals(filter).count() : content.size();
        return new PageImpl<>(content, pageable, total);
    }

    @Override
    public Totals totals(Filter filter) {
        Object[] row = bind(em.createQuery("select count(h), sum(s.numberOfPackages), sum(s.chargeableWeight)"
                + FROM_WHERE, Object[].class), filter).getSingleResult();
        long count = row[0] == null ? 0 : ((Number) row[0]).longValue();
        long boxes = row[1] == null ? 0 : ((Number) row[1]).longValue();
        BigDecimal weight = row[2] == null ? BigDecimal.ZERO : new BigDecimal(row[2].toString());
        return new Totals(count, boxes, weight);
    }

    @Override
    public List<DispatchLeg> dispatchLegs(UUID companyId, Collection<UUID> shipmentIds) {
        if (shipmentIds.isEmpty()) {
            return List.of();
        }
        return em.createQuery("""
                        select new com.courier.modules.crossing.domain.HubReceivedQueries$DispatchLeg(
                               h.shipmentId, h.changedAt, h.branchId, h.manifestId)
                          from ShipmentStatusHistory h
                         where h.companyId = :companyId and h.shipmentId in :ids and h.status = :dispatched
                        """, DispatchLeg.class)
                .setParameter("companyId", companyId)
                .setParameter("ids", shipmentIds)
                .setParameter("dispatched", ShipmentStatus.DISPATCHED)
                .getResultList();
    }

    @Override
    public List<ManifestRef> manifests(UUID companyId, Collection<UUID> manifestIds) {
        if (manifestIds.isEmpty()) {
            return List.of();
        }
        return em.createQuery("""
                        select new com.courier.modules.crossing.domain.HubReceivedQueries$ManifestRef(
                               m.id, m.manifestNumber, m.bookingBranchId)
                          from Manifest m where m.companyId = :companyId and m.id in :ids
                        """, ManifestRef.class)
                .setParameter("companyId", companyId)
                .setParameter("ids", manifestIds)
                .getResultList();
    }

    private <T> TypedQuery<T> bind(TypedQuery<T> query, Filter filter) {
        return query.setParameter("companyId", filter.companyId())
                .setParameter("hub", filter.hubBranchId())
                .setParameter("received", RECEIVED)
                .setParameter("dispatched", ShipmentStatus.DISPATCHED)
                .setParameter("from", filter.from())
                .setParameter("to", filter.to())
                .setParameter("search", filter.search() == null ? null
                        : "%" + escapeLike(filter.search().toLowerCase()) + "%");
    }

    private static String escapeLike(String raw) {
        return raw.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
