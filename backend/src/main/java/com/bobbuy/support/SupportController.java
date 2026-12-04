package com.bobbuy.support;

import com.bobbuy.api.response.ApiResponse;
import com.bobbuy.memory.MemoryService;
import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/support")
public class SupportController {
    private final SupportService support;
    public SupportController(SupportService support){this.support=support;}
    @GetMapping("/me") public ApiResponse<SupportService.Conversation> mine(Authentication a){return ApiResponse.success(support.mine(a));}
    @GetMapping("/conversations") public ApiResponse<List<SupportService.Conversation>> inbox(Authentication a,@RequestParam(required=false)String search){return ApiResponse.success(support.inbox(a,search));}
    @GetMapping("/conversations/{id}") public ApiResponse<SupportService.ThreadView> read(Authentication a,@PathVariable long id,@RequestParam(required=false)Long afterId){return ApiResponse.success(support.read(a,id,afterId));}
    @PostMapping("/conversations/{id}/messages") public ApiResponse<SupportService.Message> send(Authentication a,@PathVariable long id,@RequestBody SupportService.Send body){return ApiResponse.success(support.send(a,id,body));}
    @PostMapping("/conversations/{id}/read") public ApiResponse<SupportService.Conversation> read(Authentication a,@PathVariable long id,@RequestBody Read body){return ApiResponse.success(support.markRead(a,id,body.throughId()));}
    @GetMapping("/conversations/{id}/memories") public ApiResponse<List<MemoryService.Fact>> recall(Authentication a,@PathVariable long id,@RequestParam(defaultValue="")String query){return ApiResponse.success(support.recall(a,id,query));}
    public record Read(long throughId){}
}
