package com.bobbuy.api;

import com.bobbuy.api.response.*;
import com.bobbuy.service.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/admin/settings/ai")
public class AiSystemSettingsController {
 private final AiSystemSettingsService service;public AiSystemSettingsController(AiSystemSettingsService service){this.service=service;}
 @GetMapping public ApiResponse<AiSystemSettingsService.View> get(){return ApiResponse.success(service.view());}
 public record Discovery(@NotBlank @Size(max=2048) String endpoint,@Size(max=4096) String apiKey){@Override public String toString(){return "Discovery[REDACTED]";}}
 @PostMapping("/models") public ApiResponse<AiSystemSettingsService.Models> models(@Valid @RequestBody Discovery request){return ApiResponse.success(service.discover(request.endpoint(),request.apiKey()));}
 @PutMapping public ApiResponse<AiSystemSettingsService.View> save(@Valid @RequestBody AiSystemSettingsService.Candidate request,Authentication authentication){return ApiResponse.success(service.save(request,authentication));}
 public record Restore(@Min(0) long revision){}
 @PostMapping("/restore") public ApiResponse<AiSystemSettingsService.View> restore(@Valid @RequestBody Restore request,Authentication authentication){return ApiResponse.success(service.restore(request.revision(),authentication));}
 @ExceptionHandler(AiSystemSettingsService.Conflict.class) ResponseEntity<ApiError> conflict(){return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("CONFLICT","AI_SETTINGS_CONFLICT"));}
 @ExceptionHandler({OpenAiCompatibleClient.Failure.class,IllegalStateException.class}) ResponseEntity<ApiError> safe(RuntimeException error){String code=error instanceof OpenAiCompatibleClient.Failure failure?failure.code:"AI_SETTINGS_UNAVAILABLE";return ResponseEntity.badRequest().body(new ApiError("INVALID_REQUEST",code));}
}
