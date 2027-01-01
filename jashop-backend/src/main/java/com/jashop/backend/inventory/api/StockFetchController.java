package com.jashop.backend.inventory.api;
import java.net.URI;
import com.jashop.backend.global.security.UserPrincipal;
import com.jashop.backend.inventory.api.dto.*;
import com.jashop.backend.inventory.application.StockFetchService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping(value="/api/v1/stock-fetch-requests",produces=MediaType.APPLICATION_JSON_VALUE)
public class StockFetchController {
    private final StockFetchService fetch;
    public StockFetchController(StockFetchService fetch) { this.fetch=fetch; }
    @PostMapping(consumes=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<StockFetchResponse> create(Authentication auth,@Valid @RequestBody CreateStockFetchRequest body) {
        var response=fetch.create(UserPrincipal.requireUserId(auth),body);
        return ResponseEntity.created(URI.create("/api/v1/stock-fetch-requests/"+response.id())).body(response);
    }
    @GetMapping public StockFetchPageResponse list(Authentication auth,@RequestParam @Positive Long storeId,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return fetch.list(UserPrincipal.requireUserId(auth),storeId,page,size);
    }
    @GetMapping("/me") public StockFetchPageResponse mine(Authentication auth,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return fetch.mine(UserPrincipal.requireUserId(auth),page,size);
    }
    @GetMapping("/{id}") public StockFetchResponse get(Authentication auth,@PathVariable @Positive Long id) {
        return fetch.get(UserPrincipal.requireUserId(auth),id);
    }
    @PostMapping("/{id}/accept") public StockFetchResponse accept(Authentication auth,@PathVariable @Positive Long id) {
        return fetch.accept(UserPrincipal.requireUserId(auth),id);
    }
    @PostMapping(value="/{id}/pickup",consumes=MediaType.APPLICATION_JSON_VALUE)
    public StockFetchResponse pickup(Authentication auth,@PathVariable @Positive Long id,@Valid @RequestBody PickupStockFetchRequest body) {
        return fetch.pickup(UserPrincipal.requireUserId(auth),id,body);
    }
    @PostMapping("/{id}/depart")
    public StockFetchResponse depart(Authentication auth, @PathVariable @Positive Long id) {
        return fetch.depart(UserPrincipal.requireUserId(auth), id);
    }
    @PostMapping("/{id}/return")
    public StockFetchResponse confirmReturn(Authentication auth, @PathVariable @Positive Long id) {
        return fetch.confirmReturn(UserPrincipal.requireUserId(auth), id);
    }
    public record ReleaseRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=250) String reason) {}
    @PostMapping("/{id}/release")
    public StockFetchResponse release(Authentication auth, @PathVariable @Positive Long id, @Valid @RequestBody ReleaseRequest body) {
        return fetch.release(UserPrincipal.requireUserId(auth), id, body.reason());
    }
    @PostMapping("/{id}/complete") public StockFetchResponse complete(Authentication auth,@PathVariable @Positive Long id) {
        return fetch.complete(UserPrincipal.requireUserId(auth),id);
    }
}
