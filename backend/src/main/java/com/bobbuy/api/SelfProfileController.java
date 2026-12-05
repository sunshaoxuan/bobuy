package com.bobbuy.api;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.service.SelfProfileService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth/profile")
public class SelfProfileController {
    private final SelfProfileService profiles;
    public SelfProfileController(SelfProfileService profiles) { this.profiles = profiles; }

    @GetMapping
    public ApiResponse<SelfProfileService.Profile> get(Authentication authentication) {
        return ApiResponse.success(profiles.get(authentication));
    }

    @PatchMapping
    public ApiResponse<SelfProfileService.Profile> patch(Authentication authentication, @RequestBody SelfProfileService.Patch request) {
        return ApiResponse.success(profiles.patch(authentication, request));
    }
    @GetMapping("/addresses")
    public ApiResponse<List<SelfProfileService.AddressEntry>> addresses(Authentication authentication) {
        return ApiResponse.success(profiles.addresses(authentication));
    }

    @PostMapping("/addresses")
    public ApiResponse<List<SelfProfileService.AddressEntry>> addAddress(Authentication authentication, @RequestBody JsonNode address) {
        return ApiResponse.success(profiles.saveAddress(authentication, null, address));
    }

    @PatchMapping("/addresses/{id}")
    public ApiResponse<List<SelfProfileService.AddressEntry>> updateAddress(Authentication authentication, @PathVariable UUID id, @RequestBody JsonNode address) {
        return ApiResponse.success(profiles.saveAddress(authentication, id, address));
    }

    @PutMapping("/addresses/{id}/primary")
    public ApiResponse<List<SelfProfileService.AddressEntry>> makePrimary(Authentication authentication, @PathVariable UUID id) {
        return ApiResponse.success(profiles.makePrimary(authentication, id));
    }

    @DeleteMapping("/addresses/{id}")
    public ApiResponse<List<SelfProfileService.AddressEntry>> deleteAddress(Authentication authentication, @PathVariable UUID id, @RequestParam(required = false) UUID replacement) {
        return ApiResponse.success(profiles.deleteAddress(authentication, id, replacement));
    }
}
