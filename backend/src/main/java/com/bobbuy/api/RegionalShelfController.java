package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.RegionalShelfService;
import com.bobbuy.service.RegionalShelfService.ProductConfig;
import com.bobbuy.service.RegionalShelfService.TripConfig;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/merchant/regional-shelves")
public class RegionalShelfController {
    private final RegionalShelfService regions;

    public RegionalShelfController(RegionalShelfService regions) {
        this.regions = regions;
    }

    @GetMapping("/products/{id}")
    public ApiResponse<ProductConfig> product(@PathVariable String id) {
        return ApiResponse.success(regions.productConfig(id));
    }

    @PutMapping("/products/{id}")
    public ApiResponse<ProductConfig> product(@PathVariable String id, @RequestBody ProductConfig config) {
        return ApiResponse.success(regions.saveProduct(id, config));
    }

    @GetMapping("/suppliers/{id}")
    public ApiResponse<List<String>> supplier(@PathVariable String id) {
        return ApiResponse.success(regions.supplierAreas(id));
    }

    @PutMapping("/suppliers/{id}")
    public ApiResponse<List<String>> supplier(@PathVariable String id, @RequestBody List<String> areas) {
        return ApiResponse.success(regions.saveSupplier(id, areas));
    }

    @GetMapping("/trips/{id}")
    public ApiResponse<TripConfig> trip(@PathVariable long id) {
        return ApiResponse.success(regions.tripConfig(id));
    }

    @PutMapping("/trips/{id}")
    public ApiResponse<TripConfig> trip(@PathVariable long id, @RequestBody TripConfig config) {
        return ApiResponse.success(regions.saveTrip(id, config));
    }

}
