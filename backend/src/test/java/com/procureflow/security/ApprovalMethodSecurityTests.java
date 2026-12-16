package com.procureflow.security;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;

import com.procureflow.dto.AllocationInput;
import com.procureflow.dto.ApprovalInput;
import com.procureflow.dto.RejectionInput;
import com.procureflow.entity.Department;
import com.procureflow.entity.RequestStatus;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.exception.ReauthenticationRequiredException;
import com.procureflow.repository.ApprovalHistoryRepository;
import com.procureflow.repository.BudgetAdjustmentRepository;
import com.procureflow.repository.DepartmentBudgetRepository;
import com.procureflow.repository.PurchaseRequestRepository;
import com.procureflow.repository.UserRepository;
import com.procureflow.service.ApprovalService;
import com.procureflow.service.BudgetService;
import com.procureflow.service.CurrentUserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * The role checks on the service methods, with the real method security and mocked repositories.
 * Reaching ReauthenticationRequiredException means the role check passed (the mocked database has no
 * such account), so these tests need no database.
 */
@SpringJUnitConfig(ApprovalMethodSecurityTests.Config.class)
class ApprovalMethodSecurityTests {

    @Configuration
    @EnableMethodSecurity
    static class Config {

        @Bean
        UserRepository users() {
            return mock(UserRepository.class);
        }

        @Bean
        ApprovalService approvalService(UserRepository users) {
            return new ApprovalService(mock(PurchaseRequestRepository.class), mock(DepartmentBudgetRepository.class),
                    mock(ApprovalHistoryRepository.class), new CurrentUserService(users));
        }

        @Bean
        BudgetService budgetService(UserRepository users) {
            return new BudgetService(mock(DepartmentBudgetRepository.class), mock(BudgetAdjustmentRepository.class),
                    new CurrentUserService(users));
        }
    }

    @Autowired
    private ApprovalService approvals;
    @Autowired
    private BudgetService budgets;

    private final AuthenticatedUser someone = new AuthenticatedUser(
            new User("Someone", "someone@example.com", "unused", Role.EMPLOYEE, new Department("IT")));
    private final ApprovalInput approval = new ApprovalInput(RequestStatus.PENDING_MANAGER, null);
    private final RejectionInput rejection = new RejectionInput(RequestStatus.PENDING_MANAGER, "No");
    private final AllocationInput allocation = new AllocationInput(new BigDecimal("10.00"), "Reason");

    @Test
    @WithMockUser(roles = "EMPLOYEE")
    void employeesCannotUseTheApprovalEndpointsOrBudgetManagement() {
        assertThatThrownBy(() -> approvals.pending(someone)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> approvals.approve(someone, 1L, approval)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> approvals.reject(someone, 1L, rejection)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> budgets.adjustAllocation(someone, 1L, allocation))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> budgets.history(someone, 1L)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @WithMockUser(roles = "MANAGER")
    void managersMayDecideButNotManageBudgets() {
        assertThatThrownBy(() -> approvals.pending(someone)).isInstanceOf(ReauthenticationRequiredException.class);
        assertThatThrownBy(() -> approvals.approve(someone, 1L, approval))
                .isInstanceOf(ReauthenticationRequiredException.class);
        assertThatThrownBy(() -> approvals.reject(someone, 1L, rejection))
                .isInstanceOf(ReauthenticationRequiredException.class);
        assertThatThrownBy(() -> budgets.adjustAllocation(someone, 1L, allocation))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> budgets.history(someone, 1L)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @WithMockUser(roles = "FINANCE")
    void financeMayDecideAndManageBudgets() {
        assertThatThrownBy(() -> approvals.approve(someone, 1L, approval))
                .isInstanceOf(ReauthenticationRequiredException.class);
        assertThatThrownBy(() -> budgets.adjustAllocation(someone, 1L, allocation))
                .isInstanceOf(ReauthenticationRequiredException.class);
        assertThatThrownBy(() -> budgets.history(someone, 1L)).isInstanceOf(ReauthenticationRequiredException.class);
    }

    @Test
    @WithMockUser(roles = "EMPLOYEE")
    void everyoneLoggedInMayReadTheirOwnBudget() {
        assertThatThrownBy(() -> budgets.list(someone)).isInstanceOf(ReauthenticationRequiredException.class);
        assertThatThrownBy(() -> budgets.get(someone, 1L)).isInstanceOf(ReauthenticationRequiredException.class);
    }
}
