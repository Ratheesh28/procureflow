package com.procureflow.controller;

import java.util.List;

import com.procureflow.dto.ApprovalInput;
import com.procureflow.dto.ApprovalQueueItem;
import com.procureflow.dto.PurchaseRequestResponse;
import com.procureflow.dto.RejectionInput;
import com.procureflow.security.AuthenticatedUser;
import com.procureflow.service.ApprovalService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Approval queue and decisions. Every endpoint needs a login; POST also needs the CSRF token. */
@RestController
@RequestMapping("/api")
public class ApprovalController {

    private final ApprovalService service;

    public ApprovalController(ApprovalService service) {
        this.service = service;
    }

    @GetMapping("/approvals/pending")
    public List<ApprovalQueueItem> pending(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.pending(user);
    }

    @PostMapping("/requests/{id}/approve")
    public PurchaseRequestResponse approve(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id,
            @Valid @RequestBody ApprovalInput input) {
        return service.approve(user, id, input);
    }

    @PostMapping("/requests/{id}/reject")
    public PurchaseRequestResponse reject(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id,
            @Valid @RequestBody RejectionInput input) {
        return service.reject(user, id, input);
    }
}
