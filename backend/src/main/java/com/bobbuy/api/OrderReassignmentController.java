package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.OrderReassignment;
import java.util.List;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/merchant/orders")
public class OrderReassignmentController {
    public record Request(Long targetTripId, Boolean confirmBound, List<OrderReassignment.LineMove> lines) {}
    private final OrderReassignment reassignment;

    public OrderReassignmentController(OrderReassignment reassignment) {
        this.reassignment = reassignment;
    }

    @PostMapping("/{orderId}/reassignment")
    public ApiResponse<OrderReassignment.Result> move(@PathVariable Long orderId, @RequestBody Request input) {
        return ApiResponse.success(reassignment.move(orderId, input.targetTripId(), input.lines(), Boolean.TRUE.equals(input.confirmBound())));
    }
}
