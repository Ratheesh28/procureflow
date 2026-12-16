package com.procureflow.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.procureflow.dto.ApprovalInput;
import com.procureflow.dto.ApprovalQueueItem;
import com.procureflow.dto.PurchaseRequestResponse;
import com.procureflow.dto.RejectionInput;
import com.procureflow.entity.ApprovalHistory;
import com.procureflow.entity.Department;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.PurchaseRequest;
import com.procureflow.entity.RequestStatus;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.entity.WorkflowAction;
import com.procureflow.exception.BusinessRuleException;
import com.procureflow.exception.ForbiddenOperationException;
import com.procureflow.exception.InvalidInputException;
import com.procureflow.exception.ReauthenticationRequiredException;
import com.procureflow.exception.ResourceNotFoundException;
import com.procureflow.repository.ApprovalHistoryRepository;
import com.procureflow.repository.DepartmentBudgetRepository;
import com.procureflow.repository.PurchaseRequestRepository;
import com.procureflow.repository.UserRepository;
import com.procureflow.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/** Approval and rejection rules with the repositories mocked. No database needed. */
class ApprovalServiceTests {

    private static final Long REQUEST_ID = 100L;
    private static final RequestStatus MANAGER_STAGE = RequestStatus.PENDING_MANAGER;
    private static final RequestStatus FINANCE_STAGE = RequestStatus.PENDING_FINANCE;

    private final PurchaseRequestRepository requests = mock(PurchaseRequestRepository.class);
    private final DepartmentBudgetRepository budgets = mock(DepartmentBudgetRepository.class);
    private final ApprovalHistoryRepository history = mock(ApprovalHistoryRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ApprovalService service =
            new ApprovalService(requests, budgets, history, new CurrentUserService(users));

    private final Department it = department(1L, "IT");
    private final Department hr = department(2L, "HR");
    private final User employee = user(10L, Role.EMPLOYEE, it);
    private final User hrEmployee = user(11L, Role.EMPLOYEE, hr);
    private final User manager1 = user(12L, Role.MANAGER, it);
    private final User manager2 = user(13L, Role.MANAGER, it);
    private final User hrManager = user(14L, Role.MANAGER, hr);
    private final User finance = user(15L, Role.FINANCE, hr);
    private final User finance2 = user(16L, Role.FINANCE, hr);

    // --- Approval stages and the 10,000 limit ---

    @ParameterizedTest
    @ValueSource(strings = { "0.01", "5000.00", "9999.99", "10000.00" })
    void managerAloneApprovesUpToAndIncludingTheLimit(String total) {
        PurchaseRequest request = pending(employee, it, MANAGER_STAGE, total);
        DepartmentBudget budget = budget("50000.00", "1000.00");

        PurchaseRequestResponse response = service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE));

        assertThat(response.status()).isEqualTo(RequestStatus.APPROVED);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.APPROVED);
        assertThat(budget.getCommittedAmount()).isEqualByComparingTo(new BigDecimal("1000.00").add(new BigDecimal(total)));
        assertThat(budget.getAllocatedAmount()).isEqualByComparingTo("50000.00");
        assertSavedHistory(WorkflowAction.APPROVE, MANAGER_STAGE, RequestStatus.APPROVED, manager1, null);
    }

    @Test
    void aboveTheLimitManagerApprovalOnlyMovesToFinanceAndCommitsNothing() {
        PurchaseRequest request = pending(employee, it, MANAGER_STAGE, "10000.01");
        DepartmentBudget budget = budget("50000.00", "0.00");

        PurchaseRequestResponse response = service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE));

        assertThat(response.status()).isEqualTo(FINANCE_STAGE);
        assertThat(request.getStatus()).isEqualTo(FINANCE_STAGE);
        assertThat(budget.getCommittedAmount()).isEqualByComparingTo("0.00");
        verify(budgets, never()).findByDepartmentIdForUpdate(any()); // the budget is not even locked
        assertSavedHistory(WorkflowAction.APPROVE, MANAGER_STAGE, FINANCE_STAGE, manager1, null);
    }

    @Test
    void financeApprovalCommitsTheBudgetExactlyOnce() {
        PurchaseRequest request = pending(employee, it, FINANCE_STAGE, "10000.01");
        DepartmentBudget budget = budget("50000.00", "200.00");

        PurchaseRequestResponse response = service.approve(session(finance), REQUEST_ID,
                new ApprovalInput(FINANCE_STAGE, "  Looks fine  "));

        assertThat(response.status()).isEqualTo(RequestStatus.APPROVED);
        assertThat(budget.getCommittedAmount()).isEqualByComparingTo("10200.01");
        assertSavedHistory(WorkflowAction.APPROVE, FINANCE_STAGE, RequestStatus.APPROVED, finance, "Looks fine");

        // A second attempt is refused and changes nothing more.
        assertThatThrownBy(() -> service.approve(session(finance2), REQUEST_ID, approval(FINANCE_STAGE)))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(budget.getCommittedAmount()).isEqualByComparingTo("10200.01");
        verify(history, times(1)).save(any());
        assertThat(request.getStatus()).isEqualTo(RequestStatus.APPROVED);
    }

    @Test
    void theRequestIsLockedBeforeTheBudget() {
        pending(employee, it, MANAGER_STAGE, "100.00");
        budget("1000.00", "0.00");

        service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE));

        var order = inOrder(requests, budgets);
        order.verify(requests).findByIdForUpdate(REQUEST_ID);
        order.verify(budgets).findByDepartmentIdForUpdate(it.getId());
    }

    @Test
    void spendingExactlyTheAvailableBudgetIsAllowed() {
        pending(employee, it, MANAGER_STAGE, "400.00");
        DepartmentBudget budget = budget("1000.00", "600.00");

        service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE));

        assertThat(budget.getCommittedAmount()).isEqualByComparingTo("1000.00");
    }

    // --- Budget failures at final approval ---

    @Test
    void insufficientBudgetKeepsTheRequestPendingWithNoHistory() {
        PurchaseRequest request = pending(employee, it, MANAGER_STAGE, "400.01");
        DepartmentBudget budget = budget("1000.00", "600.00");

        assertThatThrownBy(() -> service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Insufficient departmental budget");

        assertThat(request.getStatus()).isEqualTo(MANAGER_STAGE);
        assertThat(budget.getCommittedAmount()).isEqualByComparingTo("600.00");
        verify(history, never()).save(any());
    }

    @Test
    void insufficientBudgetAtTheFinanceStageKeepsPendingFinance() {
        PurchaseRequest request = pending(employee, it, FINANCE_STAGE, "20000.00");
        budget("30000.00", "15000.00");

        assertThatThrownBy(() -> service.approve(session(finance), REQUEST_ID, approval(FINANCE_STAGE)))
                .isInstanceOf(BusinessRuleException.class);

        assertThat(request.getStatus()).isEqualTo(FINANCE_STAGE);
        verify(history, never()).save(any());
    }

    @Test
    void aMissingBudgetBlocksFinalApprovalButNotTheIntermediateOne() {
        PurchaseRequest small = pending(employee, it, MANAGER_STAGE, "100.00");
        assertThatThrownBy(() -> service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no budget");
        assertThat(small.getStatus()).isEqualTo(MANAGER_STAGE);
        verify(history, never()).save(any());

        PurchaseRequest large = pending(employee, it, MANAGER_STAGE, "20000.00");
        assertThat(service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE)).status())
                .isEqualTo(FINANCE_STAGE);
        assertThat(large.getStatus()).isEqualTo(FINANCE_STAGE);
    }

    // --- Rejection ---

    @Test
    void managerRejectsWithAReasonAndTheBudgetIsNeverTouched() {
        PurchaseRequest request = pending(employee, it, MANAGER_STAGE, "500.00");

        PurchaseRequestResponse response = service.reject(session(manager1), REQUEST_ID,
                new RejectionInput(MANAGER_STAGE, "  Not needed  "));

        assertThat(response.status()).isEqualTo(RequestStatus.REJECTED);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.REJECTED);
        assertSavedHistory(WorkflowAction.REJECT, MANAGER_STAGE, RequestStatus.REJECTED, manager1, "Not needed");
        verifyNoInteractions(budgets);
    }

    @Test
    void financeRejectsAtItsStage() {
        pending(employee, it, FINANCE_STAGE, "20000.00");

        assertThat(service.reject(session(finance), REQUEST_ID, new RejectionInput(FINANCE_STAGE, "Over plan"))
                .status()).isEqualTo(RequestStatus.REJECTED);
        assertSavedHistory(WorkflowAction.REJECT, FINANCE_STAGE, RequestStatus.REJECTED, finance, "Over plan");
        verifyNoInteractions(budgets);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   ", "\t\n" })
    void rejectionNeedsAReasonAndDoesNotEvenLockTheRequest(String reason) {
        pending(employee, it, MANAGER_STAGE, "500.00");

        assertThatThrownBy(() -> service.reject(session(manager1), REQUEST_ID, new RejectionInput(MANAGER_STAGE, reason)))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.reject(session(manager1), REQUEST_ID, new RejectionInput(MANAGER_STAGE, null)))
                .isInstanceOf(InvalidInputException.class);

        verify(requests, never()).findByIdForUpdate(any());
        verify(history, never()).save(any());
    }

    @Test
    void aRejectedRequestCannotBeRejectedOrApprovedAgain() {
        PurchaseRequest request = pending(employee, it, MANAGER_STAGE, "500.00");
        budget("5000.00", "0.00");
        service.reject(session(manager1), REQUEST_ID, new RejectionInput(MANAGER_STAGE, "No"));

        assertThatThrownBy(() -> service.reject(session(manager2), REQUEST_ID, new RejectionInput(MANAGER_STAGE, "Again")))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.approve(session(manager2), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(BusinessRuleException.class);

        assertThat(request.getStatus()).isEqualTo(RequestStatus.REJECTED);
        verify(history, times(1)).save(any());
    }

    // --- Who may decide ---

    @ParameterizedTest
    @EnumSource(value = RequestStatus.class, names = { "PENDING_MANAGER", "PENDING_FINANCE" })
    void nobodyDecidesOnTheirOwnRequest(RequestStatus stage) {
        // The manager's own request waiting for a manager, the finance user's own waiting for Finance.
        User requester = stage == MANAGER_STAGE ? manager1 : finance;
        pending(requester, requester.getDepartment(), stage, "100.00");
        budget("5000.00", "0.00");

        assertThatThrownBy(() -> service.approve(session(requester), REQUEST_ID, approval(stage)))
                .isInstanceOf(ForbiddenOperationException.class)
                .hasMessageContaining("own request");
        assertThatThrownBy(() -> service.reject(session(requester), REQUEST_ID, new RejectionInput(stage, "No")))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(history, never()).save(any());
    }

    @Test
    void anotherManagerOrFinanceUserCanDecideInsteadOfTheRequester() {
        pending(manager1, it, MANAGER_STAGE, "100.00");
        budget("5000.00", "0.00");
        assertThat(service.approve(session(manager2), REQUEST_ID, approval(MANAGER_STAGE)).status())
                .isEqualTo(RequestStatus.APPROVED);

        pending(finance, hr, FINANCE_STAGE, "20000.00");
        when(budgets.findByDepartmentIdForUpdate(hr.getId()))
                .thenReturn(Optional.of(new DepartmentBudget(hr, new BigDecimal("90000.00"))));
        assertThat(service.approve(session(finance2), REQUEST_ID, approval(FINANCE_STAGE)).status())
                .isEqualTo(RequestStatus.APPROVED);
    }

    @Test
    void aManagerFromAnotherDepartmentSeesNothing() {
        pending(employee, it, MANAGER_STAGE, "100.00");
        budget("5000.00", "0.00");

        assertThatThrownBy(() -> service.approve(session(hrManager), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.reject(session(hrManager), REQUEST_ID, new RejectionInput(MANAGER_STAGE, "No")))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(history, never()).save(any());
    }

    @Test
    void anEmployeeWhoReachesTheServiceStillSeesNothing() {
        // The role check on the method normally stops an Employee earlier; this is the second line.
        pending(employee, it, MANAGER_STAGE, "100.00");

        assertThatThrownBy(() -> service.approve(session(user(20L, Role.EMPLOYEE, it)), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void financeCannotSkipTheManagerStage() {
        PurchaseRequest request = pending(employee, it, MANAGER_STAGE, "50000.00");

        assertThatThrownBy(() -> service.approve(session(finance), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(ForbiddenOperationException.class)
                .hasMessageContaining("Manager");
        assertThatThrownBy(() -> service.reject(session(finance), REQUEST_ID, new RejectionInput(MANAGER_STAGE, "No")))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThat(request.getStatus()).isEqualTo(MANAGER_STAGE);
        verify(history, never()).save(any());
    }

    @Test
    void aManagerCannotDecideAtTheFinanceStage() {
        PurchaseRequest request = pending(employee, it, FINANCE_STAGE, "50000.00");

        assertThatThrownBy(() -> service.approve(session(manager1), REQUEST_ID, approval(FINANCE_STAGE)))
                .isInstanceOf(ForbiddenOperationException.class)
                .hasMessageContaining("Finance");
        assertThatThrownBy(() -> service.reject(session(manager1), REQUEST_ID, new RejectionInput(FINANCE_STAGE, "No")))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThat(request.getStatus()).isEqualTo(FINANCE_STAGE);
    }

    // --- Precedence of the checks ---

    @Test
    void aHiddenRequestGivesTheSameAnswerAsAMissingOne() {
        pending(employee, it, MANAGER_STAGE, "100.00");
        Throwable hidden = org.assertj.core.api.Assertions.catchThrowable(
                () -> service.approve(session(hrManager), REQUEST_ID, approval(MANAGER_STAGE)));
        Throwable missing = org.assertj.core.api.Assertions.catchThrowable(
                () -> service.approve(session(hrManager), 999L, approval(MANAGER_STAGE)));

        assertThat(hidden).isInstanceOf(ResourceNotFoundException.class);
        assertThat(missing).isInstanceOf(ResourceNotFoundException.class);
        assertThat(hidden.getMessage()).isEqualTo(missing.getMessage());
    }

    @Test
    void aDraftIsHiddenFromEveryoneButItsOwner() {
        pending(employee, it, RequestStatus.DRAFT, "100.00");

        assertThatThrownBy(() -> service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.approve(session(finance), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(ResourceNotFoundException.class);
        // The owner can see it, so the answer is "not yours to decide", never a hint about its content.
        assertThatThrownBy(() -> service.approve(session(employee), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void ownershipIsCheckedBeforeTheStateOfTheRequest() {
        pending(manager1, it, RequestStatus.APPROVED, "100.00");

        assertThatThrownBy(() -> service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @ParameterizedTest
    @EnumSource(value = RequestStatus.class, names = { "APPROVED", "REJECTED" })
    void finishedRequestsAreAConflictForAnyoneWhoCouldHaveDecided(RequestStatus finished) {
        pending(employee, it, finished, "100.00");

        assertThatThrownBy(() -> service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.reject(session(finance), REQUEST_ID, new RejectionInput(FINANCE_STAGE, "No")))
                .isInstanceOf(BusinessRuleException.class);
        verify(history, never()).save(any());
    }

    @Test
    void authorityIsCheckedBeforeStaleness() {
        // Finance looking at a manager-stage request with a stale expectation still gets 403, not 409.
        pending(employee, it, MANAGER_STAGE, "100.00");

        assertThatThrownBy(() -> service.approve(session(finance), REQUEST_ID, approval(FINANCE_STAGE)))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void anExpectedStageThatNoLongerMatchesIsAConflict() {
        PurchaseRequest request = pending(employee, it, FINANCE_STAGE, "20000.00");
        budget("90000.00", "0.00");

        assertThatThrownBy(() -> service.approve(session(finance), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no longer");
        assertThatThrownBy(() -> service.reject(session(finance), REQUEST_ID, new RejectionInput(MANAGER_STAGE, "No")))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(request.getStatus()).isEqualTo(FINANCE_STAGE);
        verify(history, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = RequestStatus.class, names = { "DRAFT", "APPROVED", "REJECTED" })
    void expectedStatusMustBeAPendingStage(RequestStatus notAStage) {
        pending(employee, it, MANAGER_STAGE, "100.00");

        assertThatThrownBy(() -> service.approve(session(manager1), REQUEST_ID, approval(notAStage)))
                .isInstanceOf(InvalidInputException.class);
        verify(requests, never()).findByIdForUpdate(any());
    }

    @Test
    void repeatedApprovalOfAnAboveLimitRequestByTheSameManagerIsRefused() {
        PurchaseRequest request = pending(employee, it, MANAGER_STAGE, "20000.00");
        service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE));
        assertThat(request.getStatus()).isEqualTo(FINANCE_STAGE);

        assertThatThrownBy(() -> service.approve(session(manager1), REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(history, times(1)).save(any());
    }

    // --- The acting account ---

    @Test
    void inactiveOrChangedAccountsMustSignInAgainBeforeAnythingIsLocked() {
        pending(employee, it, MANAGER_STAGE, "100.00");
        AuthenticatedUser loggedInEarlier = session(manager1);

        manager1.setActive(false);
        assertThatThrownBy(() -> service.approve(loggedInEarlier, REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(ReauthenticationRequiredException.class);

        manager1.setActive(true);
        manager1.setRole(Role.EMPLOYEE); // demoted since login
        assertThatThrownBy(() -> service.reject(loggedInEarlier, REQUEST_ID, new RejectionInput(MANAGER_STAGE, "No")))
                .isInstanceOf(ReauthenticationRequiredException.class);

        manager1.setRole(Role.MANAGER);
        manager1.setDepartment(hr); // moved since login
        assertThatThrownBy(() -> service.approve(loggedInEarlier, REQUEST_ID, approval(MANAGER_STAGE)))
                .isInstanceOf(ReauthenticationRequiredException.class);
        assertThatThrownBy(() -> service.pending(loggedInEarlier))
                .isInstanceOf(ReauthenticationRequiredException.class);

        verify(requests, never()).findByIdForUpdate(any());
        verify(history, never()).save(any());
    }

    @Test
    void aFinanceUserDemotedSinceLoginCannotApprove() {
        pending(employee, it, FINANCE_STAGE, "20000.00");
        AuthenticatedUser loggedInEarlier = session(finance);
        finance.setRole(Role.MANAGER);

        assertThatThrownBy(() -> service.approve(loggedInEarlier, REQUEST_ID, approval(FINANCE_STAGE)))
                .isInstanceOf(ReauthenticationRequiredException.class);
    }

    // --- Queues ---

    @Test
    void aManagerQueueIsTheirDepartmentsManagerStageRequestsExcludingTheirOwn() {
        PurchaseRequest waiting = new PurchaseRequest("Waiting", "Reason", employee, it);
        ReflectionTestUtils.setField(waiting, "id", 7L);
        waiting.setStatus(MANAGER_STAGE);
        waiting.setTotalAmount(new BigDecimal("300.00"));
        when(requests.findAwaitingManager(it.getId(), manager1.getId())).thenReturn(List.of(waiting));

        List<ApprovalQueueItem> queue = service.pending(session(manager1));

        assertThat(queue).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(7L);
            assertThat(item.requester().id()).isEqualTo(employee.getId());
            assertThat(item.department().name()).isEqualTo("IT");
            assertThat(item.totalAmount()).isEqualByComparingTo("300.00");
        });
        verify(requests, never()).findAwaitingFinance(any());
    }

    @Test
    void financeQueueIsOrganisationWideAndExcludesItsOwn() {
        when(requests.findAwaitingFinance(finance.getId())).thenReturn(List.of());

        assertThat(service.pending(session(finance))).isEmpty();

        verify(requests).findAwaitingFinance(finance.getId());
        verify(requests, never()).findAwaitingManager(any(), any());
    }

    // --- Helpers ---

    private void assertSavedHistory(WorkflowAction action, RequestStatus from, RequestStatus to, User actor,
            String comments) {
        ArgumentCaptor<ApprovalHistory> entry = ArgumentCaptor.forClass(ApprovalHistory.class);
        verify(history, times(1)).save(entry.capture());
        assertThat(entry.getValue().getAction()).isEqualTo(action);
        assertThat(entry.getValue().getPreviousStatus()).isEqualTo(from);
        assertThat(entry.getValue().getResultingStatus()).isEqualTo(to);
        assertThat(entry.getValue().getActingUser()).isSameAs(actor);
        assertThat(entry.getValue().getComments()).isEqualTo(comments);
    }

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

    private PurchaseRequest pending(User requester, Department department, RequestStatus status, String total) {
        PurchaseRequest request = new PurchaseRequest("Title", "Reason", requester, department);
        ReflectionTestUtils.setField(request, "id", REQUEST_ID);
        request.addItem("Thing", 1, new BigDecimal(total));
        request.setTotalAmount(new BigDecimal(total));
        request.setStatus(status);
        when(requests.findByIdForUpdate(REQUEST_ID)).thenReturn(Optional.of(request));
        return request;
    }

    private DepartmentBudget budget(String allocated, String committed) {
        DepartmentBudget budget = new DepartmentBudget(it, new BigDecimal(allocated));
        budget.setCommittedAmount(new BigDecimal(committed));
        when(budgets.findByDepartmentIdForUpdate(it.getId())).thenReturn(Optional.of(budget));
        return budget;
    }

    private static ApprovalInput approval(RequestStatus expected) {
        return new ApprovalInput(expected, null);
    }
}
