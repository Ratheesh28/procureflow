package com.procureflow.controller;

import java.net.URI;
import java.util.List;

import com.procureflow.dto.HistoryEntryResponse;
import com.procureflow.dto.PurchaseRequestInput;
import com.procureflow.dto.PurchaseRequestResponse;
import com.procureflow.dto.PurchaseRequestSummary;
import com.procureflow.security.AuthenticatedUser;
import com.procureflow.service.PurchaseRequestService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Every endpoint needs a login (see SecurityConfig); POST and PUT also need the CSRF token. */
@RestController
@RequestMapping("/api/requests")
public class PurchaseRequestController {

    private final PurchaseRequestService service;

    public PurchaseRequestController(PurchaseRequestService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<PurchaseRequestResponse> create(@AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody PurchaseRequestInput input) {
        PurchaseRequestResponse created = service.create(user, input);
        return ResponseEntity.created(URI.create("/api/requests/" + created.id())).body(created);
    }

    @GetMapping
    public List<PurchaseRequestSummary> listOwn(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.listOwn(user);
    }

    @GetMapping("/{id}")
    public PurchaseRequestResponse get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id) {
        return service.get(user, id);
    }

    @PutMapping("/{id}")
    public PurchaseRequestResponse update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id,
            @Valid @RequestBody PurchaseRequestInput input) {
        return service.update(user, id, input);
    }

    @PostMapping("/{id}/submit")
    public PurchaseRequestResponse submit(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id) {
        return service.submit(user, id);
    }

    @GetMapping("/{id}/history")
    public List<HistoryEntryResponse> history(@AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id) {
        return service.history(user, id);
    }
}
