package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.TripPickup;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/procurement/{tripId}/pickup")
public class TripPickupController {
    private final TripPickup pickup;

    public TripPickupController(TripPickup pickup) { this.pickup = pickup; }

    @GetMapping
    public ResponseEntity<ApiResponse<TripPickup.Board>> read(@PathVariable long tripId) {
        return response(pickup.read(tripId));
    }

    @PutMapping
    public ResponseEntity<ApiResponse<TripPickup.Board>> save(@PathVariable long tripId, @RequestBody TripPickup.Input input) {
        return response(pickup.save(tripId, input));
    }

    private ResponseEntity<ApiResponse<TripPickup.Board>> response(TripPickup.Board board) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(board));
    }
}
