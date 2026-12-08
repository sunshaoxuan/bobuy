package com.bobbuy.repository;

import com.bobbuy.model.OrderReassignmentLog;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderReassignmentLogRepository extends JpaRepository<OrderReassignmentLog, Long> {
}
