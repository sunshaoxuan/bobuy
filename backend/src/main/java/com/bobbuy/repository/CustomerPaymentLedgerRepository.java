package com.bobbuy.repository;

import com.bobbuy.model.CustomerPaymentLedger;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CustomerPaymentLedgerRepository extends JpaRepository<CustomerPaymentLedger, Long> {
  List<CustomerPaymentLedger> findByTripIdOrderByCreatedAtAscIdAsc(Long tripId);

  List<CustomerPaymentLedger> findByTripIdAndBusinessIdOrderByCreatedAtAscIdAsc(Long tripId, String businessId);

  @org.springframework.data.jpa.repository.Query("select p from CustomerPaymentLedger p where p.tripId is null and p.businessId = :businessId order by p.createdAt asc, p.id asc")
  List<CustomerPaymentLedger> findUnassignedByBusinessId(@org.springframework.data.repository.query.Param("businessId") String businessId);

  List<CustomerPaymentLedger> findByCustomerIdOrderByCreatedAtAscIdAsc(Long customerId);
}
