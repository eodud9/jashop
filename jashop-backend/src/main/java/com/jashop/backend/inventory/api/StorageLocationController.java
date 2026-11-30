package com.jashop.backend.inventory.api;

import java.net.URI;
import com.jashop.backend.global.security.UserPrincipal;
import com.jashop.backend.inventory.api.dto.*;
import com.jashop.backend.inventory.application.StorageLocationService;
import com.jashop.backend.inventory.domain.StorageLocationType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value = "/api/v1/storage-locations", produces = MediaType.APPLICATION_JSON_VALUE)
public class StorageLocationController {
    private final StorageLocationService locations;
    public StorageLocationController(StorageLocationService locations) { this.locations = locations; }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<StorageLocationResponse> create(Authentication auth, @Valid @RequestBody CreateStorageLocationRequest request) {
        var response = locations.create(UserPrincipal.requireUserId(auth), request);
        return ResponseEntity.created(URI.create("/api/v1/storage-locations/" + response.id())).body(response);
    }

    @PatchMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public StorageLocationResponse update(Authentication auth, @PathVariable @Positive Long id,
            @Valid @RequestBody UpdateStorageLocationRequest request) {
        return locations.update(UserPrincipal.requireUserId(auth), id, request);
    }

    @GetMapping
    public StorageLocationPageResponse list(Authentication auth, @RequestParam(required = false) StorageLocationType type,
            @RequestParam(required = false) @Positive Long storeId, @RequestParam(defaultValue = "false") boolean includeInactive,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return locations.list(UserPrincipal.requireUserId(auth), type, storeId, includeInactive, page, size);
    }

    @GetMapping("/{id}")
    public StorageLocationResponse get(Authentication auth, @PathVariable @Positive Long id,
            @RequestParam(defaultValue = "false") boolean includeInactive) {
        return locations.get(UserPrincipal.requireUserId(auth), id, includeInactive);
    }
}
