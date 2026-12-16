package com.procureflow.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.procureflow.dto.AllocationInput;
import com.procureflow.dto.BudgetAdjustmentResponse;
import com.procureflow.dto.BudgetResponse;
import com.procureflow.entity.BudgetAdjustment;
import com.procureflow.entity.Department;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.exception.BusinessRuleException;
import com.procureflow.exception.InvalidInputException;
import com.procureflow.exception.ReauthenticationRequiredException;
import com.procureflow.exception.ResourceNotFoundException;
import com.procureflow.repository.BudgetAdjustmentRepository;
import com.procureflow.repository.DepartmentBudgetRepository;
import com.procureflow.repository.UserRepository;
import com.procureflow.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/** Budget reading and allocation changes with the repositories mocked. No database needed. */
class BudgetServiceTests {

    private final DepartmentBudgetRepository budgets = mock(DepartmentBudgetRepository.class);
    private final BudgetAdjustmentRepository adjustments = mock(BudgetAdjustmentRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final BudgetService service = new BudgetService(budgets, adjustments, new CurrentUserService(users));

    private final Department it = department(1L, "IT");
    private final Department hr = department(2L, "HR");
    private final User itEmployee = user(10L, Role.EMPLOYEE, it);
    private final User itManager = user(12L, Role.MANAGER, it);
    private final User finance = user(15L, Role.FINANCE, hr);

    private final DepartmentBudget itBudget = budget(it, "1000.00", "600.00");
    private final DepartmentBudget hrBudget = budget(hr, "2000.00", "0.00");

    // --- Reading ---

    @Test
    void financeSeesEveryBudgetWithTheAvailableAmount() {
        when(budgets.findAllWithDepartment()).thenReturn(List.of(hrBudget, itBudget));

        List<BudgetResponse> all = service.list(session(finance));

        assertThat(all).extracting(BudgetResponse::departmentName).containsExactly("HR", "IT");
        assertThat(all.get(1).availableAmount()).isEqualByComparingTo("400.00");
        assertThat(all.get(1).allocatedAmount()).isEqualByComparingTo("1000.00");
        assertThat(all.get(1).committedAmount()).isEqualByComparingTo("600.00");
    }

    @Test
    void employeesAndManagersSeeOnlyTheirOwnDepartment() {
        for (User user : List.of(itEmployee, itManager)) {
            assertThat(service.list(session(user))).extracting(BudgetResponse::departmentName).containsExactly("IT");
        }
        verify(budgets, never()).findAllWithDepartment();
    }

    @Test
    void anotherDepartmentsBudgetLooksLikeAMissingOne() {
        Throwable other = org.assertj.core.api.Assertions.catchThrowable(() -> service.get(session(itManager), 2L));
        Throwable missing = org.assertj.core.api.Assertions.catchThrowable(() -> service.get(session(finance), 99L));

        assertThat(other).isInstanceOf(ResourceNotFoundException.class);
        assertThat(missing).isInstanceOf(ResourceNotFoundException.class);
        assertThat(other.getMessage()).isEqualTo(missing.getMessage());
        assertThat(service.get(session(itManager), 1L).departmentName()).isEqualTo("IT");
        assertThat(service.get(session(finance), 2L).departmentName()).isEqualTo("HR");
    }

    @Test
    void historyShowsWhoChangedWhat() {
        BudgetAdjustment adjustment = new BudgetAdjustment(itBudget, finance, new BigDecimal("900.00"),
                new BigDecimal("1000.00"), "Quarter top-up");
        when(adjustments.findHistory(itBudget.getId())).thenReturn(List.of(adjustment));

        List<BudgetAdjustmentResponse> history = service.history(session(finance), 1L);

        assertThat(history).singleElement().satisfies(entry -> {
            assertThat(entry.previousAllocatedAmount()).isEqualByComparingTo("900.00");
            assertThat(entry.newAllocatedAmount()).isEqualByComparingTo("1000.00");
            assertThat(entry.reason()).isEqualTo("Quarter top-up");
            assertThat(entry.actedBy().id()).isEqualTo(finance.getId());
        });
        assertThatThrownBy(() -> service.history(session(finance), 99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    // --- Changing the allocation ---

    @Test
    void financeRaisesTheAllocationAndAnAuditRowIsWritten() {
        BudgetResponse response = service.adjustAllocation(session(finance), 1L,
                new AllocationInput(new BigDecimal("1500.5"), "  Extra project  "));

        assertThat(response.allocatedAmount()).isEqualByComparingTo("1500.50");
        assertThat(response.availableAmount()).isEqualByComparingTo("900.50");
        assertThat(itBudget.getAllocatedAmount()).isEqualByComparingTo("1500.50");
        assertThat(itBudget.getCommittedAmount()).isEqualByComparingTo("600.00");

        ArgumentCaptor<BudgetAdjustment> audit = ArgumentCaptor.forClass(BudgetAdjustment.class);
        verify(adjustments).save(audit.capture());
        assertThat(audit.getValue().getPreviousAllocatedAmount()).isEqualByComparingTo("1000.00");
        assertThat(audit.getValue().getNewAllocatedAmount()).isEqualByComparingTo("1500.50");
        assertThat(audit.getValue().getReason()).isEqualTo("Extra project");
        assertThat(audit.getValue().getActingUser()).isSameAs(finance);
        assertThat(audit.getValue().getDepartmentBudget()).isSameAs(itBudget);
        verify(budgets).findByDepartmentIdForUpdate(1L); // the same locked row final approval uses
    }

    @Test
    void theAllocationMayDropToExactlyTheCommittedAmount() {
        service.adjustAllocation(session(finance), 1L, new AllocationInput(new BigDecimal("600.00"), "Trim"));

        assertThat(itBudget.getAllocatedAmount()).isEqualByComparingTo("600.00");
    }

    @ParameterizedTest
    @ValueSource(strings = { "599.99", "0.00", "-1.00" })
    void theAllocationCannotGoBelowTheCommittedAmount(String amount) {
        assertThatThrownBy(() -> service.adjustAllocation(session(finance), 1L,
                new AllocationInput(new BigDecimal(amount), "Cut")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("committed");

        assertThat(itBudget.getAllocatedAmount()).isEqualByComparingTo("1000.00");
        verify(adjustments, never()).save(any());
    }

    @Test
    void anUnchangedAllocationIsRefusedWithoutAnAuditRow() {
        assertThatThrownBy(() -> service.adjustAllocation(session(finance), 1L,
                new AllocationInput(new BigDecimal("1000"), "Same")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("unchanged");

        verify(adjustments, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   ", "\t" })
    void aReasonIsRequired(String reason) {
        assertThatThrownBy(() -> service.adjustAllocation(session(finance), 1L,
                new AllocationInput(new BigDecimal("2000.00"), reason)))
                .isInstanceOf(InvalidInputException.class);

        verify(budgets, never()).findByDepartmentIdForUpdate(any());
        verify(adjustments, never()).save(any());
    }

    @Test
    void aMissingBudgetIsNotFoundAndNothingIsWritten() {
        assertThatThrownBy(() -> service.adjustAllocation(session(finance), 99L,
                new AllocationInput(new BigDecimal("10.00"), "New")))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(adjustments, never()).save(any());
    }

    @Test
    void aFinanceUserDemotedOrDeactivatedSinceLoginCannotAdjust() {
        AuthenticatedUser loggedInEarlier = session(finance);

        finance.setRole(Role.MANAGER);
        assertThatThrownBy(() -> service.adjustAllocation(loggedInEarlier, 1L,
                new AllocationInput(new BigDecimal("2000.00"), "Sneaky")))
                .isInstanceOf(ReauthenticationRequiredException.class);

        finance.setRole(Role.FINANCE);
        finance.setActive(false);
        assertThatThrownBy(() -> service.adjustAllocation(loggedInEarlier, 1L,
                new AllocationInput(new BigDecimal("2000.00"), "Sneaky")))
                .isInstanceOf(ReauthenticationRequiredException.class);

        verify(budgets, never()).findByDepartmentIdForUpdate(any());
        assertThat(itBudget.getAllocatedAmount()).isEqualByComparingTo("1000.00");
    }

    // --- Helpers ---

    private static Department department(Long id, String name) {
        Department department = new Department(name);
        ReflectionTestUtils.setField(department, "id", id);
        return department;
    }

    private User user(Long id, Role role, Department department) {
        User user = new User("User " + id, "user" + id + "@example.com", "unused", role, department);
        ReflectionTestUtils.setField(user, "id", id);
        when(users.findWithDepartmentById(id)).thenReturn(Optional.of(user));
        return user;
    }

    private static AuthenticatedUser session(User user) {
        return new AuthenticatedUser(user);
    }

    private DepartmentBudget budget(Department department, String allocated, String committed) {
        DepartmentBudget budget = new DepartmentBudget(department, new BigDecimal(allocated));
        ReflectionTestUtils.setField(budget, "id", department.getId() + 100);
        budget.setCommittedAmount(new BigDecimal(committed));
        when(budgets.findByDepartmentIdForUpdate(department.getId())).thenReturn(Optional.of(budget));
        when(budgets.findWithDepartmentByDepartmentId(department.getId())).thenReturn(Optional.of(budget));
        when(budgets.findByDepartmentId(department.getId())).thenReturn(Optional.of(budget));
        return budget;
    }
}
