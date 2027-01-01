package com.jashop.backend.staffing.api;

import com.jashop.backend.global.security.UserPrincipal;
import com.jashop.backend.staffing.application.FieldOperationsService;
import com.jashop.backend.staffing.application.FieldOperationsService.Action;
import com.jashop.backend.staffing.application.StaffBoardService;
import com.jashop.backend.staffing.domain.FieldActivity;
import com.jashop.backend.staffing.domain.SupportRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/operations")
public class FieldOperationsController {
    private final StaffBoardService board;
    private final FieldOperationsService operations;

    public FieldOperationsController(StaffBoardService board, FieldOperationsService operations) {
        this.board = board;
        this.operations = operations;
    }

    public record TaskRequest(@Positive Long workerId, @NotBlank @Size(max = 100) String title,
            @NotBlank @Size(max = 100) String destination) {}
    public record TransitionRequest(@NotNull Action action) {}
    public record SupportInput(@NotNull @Positive Long requestingStoreId, @NotNull @Positive Long sourceStoreId,
            @Positive @Max(100) int headcount) {}
    public record Decision(@NotNull Boolean approve, @NotNull @Size(max = 100) List<@NotNull @Positive Long> workerIds) {}

    @GetMapping("/board")
    public ResponseEntity<StaffBoardService.Board> board(Authentication auth) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(board.board(UserPrincipal.requireUserId(auth)));
    }

    @PostMapping("/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    public FieldActivity task(Authentication auth, @Valid @RequestBody TaskRequest request) {
        Long actor = UserPrincipal.requireUserId(auth);
        return operations.create(actor, request.workerId() == null ? actor : request.workerId(),
                request.title(), request.destination());
    }

    @PostMapping("/activities/{id}/transition")
    public FieldActivity transition(Authentication auth, @PathVariable @Positive Long id,
            @Valid @RequestBody TransitionRequest request) {
        return operations.transition(UserPrincipal.requireUserId(auth), id, request.action());
    }

    @GetMapping("/support-requests")
    public List<SupportRequest> support(Authentication auth, @RequestParam(required = false) @Positive Long storeId) {
        return operations.supportRequests(UserPrincipal.requireUserId(auth), storeId);
    }

    @PostMapping("/support-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public SupportRequest support(Authentication auth, @Valid @RequestBody SupportInput request) {
        return operations.requestSupport(UserPrincipal.requireUserId(auth), request.requestingStoreId(),
                request.sourceStoreId(), request.headcount());
    }

    @PostMapping("/support-requests/{id}/decision")
    public SupportRequest decide(Authentication auth, @PathVariable @Positive Long id, @Valid @RequestBody Decision body) {
        return operations.decide(UserPrincipal.requireUserId(auth), id, body.approve(), body.workerIds());
    }
}
