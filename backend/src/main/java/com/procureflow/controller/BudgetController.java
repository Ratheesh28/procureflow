package com.procureflow.controller;

import java.util.List;

import com.procureflow.dto.AllocationInput;
import com.procureflow.dto.BudgetAdjustmentResponse;
import com.procureflow.dto.BudgetResponse;
import com.procureflow.security.AuthenticatedUser;
import com.procureflow.service.BudgetService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Every endpoint needs a login; PUT also needs the CSRF token. */
@RestController
@RequestMapping("/api/budgets")
public class BudgetController {

    private final BudgetService service;

    public BudgetController(BudgetService service) {
        this.service = service;
    }

    @GetMapping
    public List<BudgetResponse> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.list(user);
    }

    @GetMapping("/{departmentId}")
    public BudgetResponse get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long departmentId) {
        return service.get(user, departmentId);
    }

    @PutMapping("/{departmentId}/allocation")
    public BudgetResponse adjustAllocation(@AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long departmentId, @Valid @RequestBody AllocationInput input) {
        return service.adjustAllocation(user, departmentId, input);
    }

    @GetMapping("/{departmentId}/history")
    public List<BudgetAdjustmentResponse> history(@AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long departmentId) {
        return service.history(user, departmentId);
    }
}
