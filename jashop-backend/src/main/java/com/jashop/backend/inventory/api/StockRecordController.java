package com.jashop.backend.inventory.api;

import com.jashop.backend.global.security.UserPrincipal;
import com.jashop.backend.inventory.api.dto.StockRecordResponse;
import com.jashop.backend.inventory.application.StockRecordService;
import jakarta.validation.constraints.Positive;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value = "/api/v1/product-variants", produces = MediaType.APPLICATION_JSON_VALUE)
public class StockRecordController {
    private final StockRecordService records;

    public StockRecordController(StockRecordService records) { this.records = records; }

    @GetMapping("/{id}/stock-records")
    public StockRecordResponse get(Authentication authentication, @PathVariable @Positive Long id) {
        return records.get(UserPrincipal.requireUserId(authentication), id);
    }
}
