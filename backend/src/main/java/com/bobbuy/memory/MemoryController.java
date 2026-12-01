package com.bobbuy.memory;
import com.bobbuy.api.response.ApiResponse;import java.util.List;import org.springframework.security.core.Authentication;import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/memories")
public class MemoryController {private final MemoryCoordinator c;public MemoryController(MemoryCoordinator c){this.c=c;}
 @GetMapping("/me") public ApiResponse<List<MemoryService.Fact>> mine(Authentication a){return ApiResponse.success(c.mine(a));}
 @GetMapping("/me/deletion-status") public ApiResponse<MemoryCoordinator.Deletion> status(Authentication a){return ApiResponse.success(c.status(a));}
 @DeleteMapping("/me") public ApiResponse<MemoryCoordinator.Deletion> clear(Authentication a,@RequestBody Confirm x){return ApiResponse.success(c.requestMine(a,x.confirmation(),false));}
 @DeleteMapping("/me/account") public ApiResponse<MemoryCoordinator.Deletion> account(Authentication a,@RequestBody Confirm x){return ApiResponse.success(c.requestMine(a,x.confirmation(),true));}
 @GetMapping("/admin/buyers/{id}") public ApiResponse<List<MemoryService.Fact>> list(Authentication a,@PathVariable long id){return ApiResponse.success(c.adminList(a,id));}
 @DeleteMapping("/admin/buyers/{id}") public ApiResponse<MemoryCoordinator.Deletion> clear(Authentication a,@PathVariable long id,@RequestBody Confirm x){return ApiResponse.success(c.requestAdmin(a,id,x.confirmation()));}
 public record Confirm(String confirmation){}
}
