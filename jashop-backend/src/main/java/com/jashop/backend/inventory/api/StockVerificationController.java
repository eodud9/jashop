package com.jashop.backend.inventory.api;
import com.jashop.backend.global.security.UserPrincipal;
import com.jashop.backend.inventory.api.dto.*;
import com.jashop.backend.inventory.application.StockVerificationService;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping(value="/api/v1/stock-verifications",produces=MediaType.APPLICATION_JSON_VALUE)
public class StockVerificationController {
    private final StockVerificationService verification;
    public StockVerificationController(StockVerificationService verification) { this.verification=verification; }
    @PostMapping(consumes=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<StockVerificationResponse> create(Authentication auth,@Valid @RequestBody CreateStockVerificationRequest body) {
        var response=verification.verify(UserPrincipal.requireUserId(auth),body);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}
