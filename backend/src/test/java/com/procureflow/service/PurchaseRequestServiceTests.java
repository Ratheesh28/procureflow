package com.procureflow.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.procureflow.dto.ItemInput;
import com.procureflow.dto.PurchaseRequestInput;
import com.procureflow.dto.PurchaseRequestResponse;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

/** Business rules, with the repositories mocked. No database needed. */
class PurchaseRequestServiceTests {

    private static final Long REQUEST_ID = 100L;

    private final PurchaseRequestRepository requests = mock(PurchaseRequestRepository.class);
    private final DepartmentBudgetRepository budgets = mock(DepartmentBudgetRepository.class);
    private final ApprovalHistoryRepository history = mock(ApprovalHistoryRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PurchaseRequestService service =
            new PurchaseRequestService(requests, budgets, history, new CurrentUserService(users));

    private final Department it = department(1L, "IT");
    private final Department hr = department(2L, "HR");
    private final User owner = user(10L, Role.EMPLOYEE, it);

    @BeforeEach
    void saveReturnsWhatItIsGiven() {
        when(requests.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
    }

    // --- Creating ---

    @ParameterizedTest
    @EnumSource(Role.class)
    void everyRoleCanCreateADraftOwnedByThemselves(Role role) {
        User creator = user(20L, role, hr);

        PurchaseRequestResponse created = service.create(session(creator), input(item("Pen", 1, "10")));

        assertThat(created.status()).isEqualTo(RequestStatus.DRAFT);
        assertThat(created.requester().id()).isEqualTo(20L);
        assertThat(created.department().name()).isEqualTo("HR");
        assertThat(created.submittedAt()).isNull();
    }

    @Test
    void totalIsTheExactSumOfAllLines() {
        PurchaseRequestResponse created = service.create(session(owner),
                input(item("Stand", 3, "1250.50"), item("Cable", 7, "0.10"), item("Hub", 1, "999.99")));

        // 3751.50 + 0.70 + 999.99
        assertThat(created.totalAmount()).isEqualTo(new BigDecimal("4752.19"));
        assertThat(created.items()).hasSize(3);
        assertThat(created.items().get(0).lineTotal()).isEqualByComparingTo("3751.50");
    }

    @Test
    void aDraftMayHaveNoItems() {
        assertThat(service.create(session(owner), input()).totalAmount()).isEqualByComparingTo("0");
    }

    @Test
    void largestStorableAmountIsAcceptedAndAnythingAboveRejected() {
        assertThat(service.create(session(owner), input(item("Max", 1, "99999999999999999.99"))).totalAmount())
                .isEqualByComparingTo(PurchaseRequestService.MAX_AMOUNT);

        // One line too big once multiplied, then two lines too big once added.
        assertThatThrownBy(() -> service.create(session(owner), input(item("A", 2, "99999999999999999.99"))))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.create(session(owner),
                input(item("A", 1, "99999999999999999.99"), item("B", 1, "0.01"))))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void pricesAreNeverRounded() {
        assertThatThrownBy(() -> service.create(session(owner), input(item("Pen", 1, "10.005"))))
                .isInstanceOf(ArithmeticException.class);
        verify(requests, never()).saveAndFlush(any());
    }

    // --- Reading ---

    @Test
    void ownerCanReadTheirDraftButNobodyElseCan() {
        existing(owner, it, RequestStatus.DRAFT);

        assertThat(service.get(session(owner), REQUEST_ID).id()).isEqualTo(REQUEST_ID);
        for (User other : List.of(user(11L, Role.EMPLOYEE, it), user(12L, Role.MANAGER, it),
                user(13L, Role.FINANCE, hr))) {
            assertThatThrownBy(() -> service.get(session(other), REQUEST_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> service.history(session(other), REQUEST_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @ParameterizedTest
    @EnumSource(value = RequestStatus.class, names = "DRAFT", mode = EnumSource.Mode.EXCLUDE)
    void submittedRequestsAreVisibleToTheDepartmentManagerAndFinanceOnly(RequestStatus status) {
        existing(owner, it, status);

        assertThat(service.get(session(user(12L, Role.MANAGER, it)), REQUEST_ID)).isNotNull();
        assertThat(service.get(session(user(13L, Role.FINANCE, hr)), REQUEST_ID)).isNotNull();
        for (User other : List.of(user(11L, Role.EMPLOYEE, it), user(14L, Role.MANAGER, hr))) {
            assertThatThrownBy(() -> service.get(session(other), REQUEST_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> service.history(session(other), REQUEST_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Test
    void aMissingRequestLooksTheSameAsAHiddenOne() {
        assertThatThrownBy(() -> service.get(session(owner), 999L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // --- Current account ---

    @Test
    void inactiveOrChangedAccountsMustSignInAgain() {
        existing(owner, it, RequestStatus.DRAFT);
        AuthenticatedUser loggedInEarlier = session(owner);

        owner.setActive(false);
        assertThatThrownBy(() -> service.get(loggedInEarlier, REQUEST_ID))
                .isInstanceOf(ReauthenticationRequiredException.class);

        owner.setActive(true);
        owner.setRole(Role.FINANCE);
        assertThatThrownBy(() -> service.submit(loggedInEarlier, REQUEST_ID))
                .isInstanceOf(ReauthenticationRequiredException.class);

        owner.setRole(Role.EMPLOYEE);
        owner.setDepartment(hr);
        assertThatThrownBy(() -> service.create(loggedInEarlier, input()))
                .isInstanceOf(ReauthenticationRequiredException.class);
    }

    @Test
    void aStaleManagerSessionGivesNoAccessAfterDemotion() {
        existing(owner, it, RequestStatus.PENDING_MANAGER);
        User manager = user(12L, Role.MANAGER, it);
        AuthenticatedUser managerSession = session(manager);

        manager.setRole(Role.EMPLOYEE);

        assertThatThrownBy(() -> service.get(managerSession, REQUEST_ID))
                .isInstanceOf(ReauthenticationRequiredException.class);
    }

    @Test
    void aDeletedAccountMustSignInAgain() {
        AuthenticatedUser session = session(owner);
        when(users.findWithDepartmentById(owner.getId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listOwn(session))
                .isInstanceOf(ReauthenticationRequiredException.class);
    }

    // --- Editing ---

    @Test
    void ownerCanReplaceTheItemsOfADraft() {
        PurchaseRequest draft = existing(owner, it, RequestStatus.DRAFT);

        PurchaseRequestResponse updated = service.update(session(owner), REQUEST_ID,
                new PurchaseRequestInput("New title", "New reason", List.of(item("Chair", 2, "3000"))));

        assertThat(updated.title()).isEqualTo("New title");
        assertThat(updated.items()).singleElement()
                .satisfies(line -> assertThat(line.itemName()).isEqualTo("Chair"));
        assertThat(draft.getTotalAmount()).isEqualByComparingTo("6000.00");
        verify(requests).findByIdForUpdate(REQUEST_ID); // the row is locked
    }

    @ParameterizedTest
    @EnumSource(value = RequestStatus.class, names = "DRAFT", mode = EnumSource.Mode.EXCLUDE)
    void onlyADraftCanBeEditedOrSubmitted(RequestStatus status) {
        existing(owner, it, status);

        assertThatThrownBy(() -> service.update(session(owner), REQUEST_ID, input()))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.submit(session(owner), REQUEST_ID))
                .isInstanceOf(BusinessRuleException.class);
        verify(history, never()).save(any());
    }

    @Test
    void someoneElsesDraftCannotBeChangedOrEvenSeen() {
        existing(owner, it, RequestStatus.DRAFT);
        User manager = user(12L, Role.MANAGER, it);

        assertThatThrownBy(() -> service.update(session(manager), REQUEST_ID, input()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.submit(session(manager), REQUEST_ID))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void aReaderWhoIsNotTheOwnerIsForbiddenFromChangingIt() {
        existing(owner, it, RequestStatus.PENDING_MANAGER);
        User manager = user(12L, Role.MANAGER, it);

        assertThatThrownBy(() -> service.update(session(manager), REQUEST_ID, input()))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> service.submit(session(manager), REQUEST_ID))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    // --- Submitting ---

    @ParameterizedTest
    @EnumSource(Role.class)
    void submissionMovesToPendingManagerAndRecordsHistory(Role role) {
        owner.setRole(role);
        PurchaseRequest draft = existing(owner, it, RequestStatus.DRAFT);
        draft.addItem("Laptop", 1, new BigDecimal("60000.00"));
        DepartmentBudget budget = budget("100000.00", "0.00");

        PurchaseRequestResponse submitted = service.submit(session(owner), REQUEST_ID);

        assertThat(submitted.status()).isEqualTo(RequestStatus.PENDING_MANAGER);
        assertThat(submitted.submittedAt()).isNotNull();
        // Recalculated from the items, not taken from the stored total.
        assertThat(submitted.totalAmount()).isEqualByComparingTo("60000.00");
        // Nothing is reserved or deducted.
        assertThat(budget.getAllocatedAmount()).isEqualByComparingTo("100000.00");
        assertThat(budget.getCommittedAmount()).isEqualByComparingTo("0.00");

        ArgumentCaptor<ApprovalHistory> entry = ArgumentCaptor.forClass(ApprovalHistory.class);
        verify(history).save(entry.capture());
        assertThat(entry.getValue().getAction()).isEqualTo(WorkflowAction.SUBMIT);
        assertThat(entry.getValue().getPreviousStatus()).isEqualTo(RequestStatus.DRAFT);
        assertThat(entry.getValue().getResultingStatus()).isEqualTo(RequestStatus.PENDING_MANAGER);
        assertThat(entry.getValue().getActingUser()).isSameAs(owner);
    }

    @Test
    void submittingTwiceCreatesOneHistoryEntry() {
        existing(owner, it, RequestStatus.DRAFT).addItem("Pen", 1, new BigDecimal("10.00"));
        budget("100.00", "0.00");

        service.submit(session(owner), REQUEST_ID);

        assertThatThrownBy(() -> service.submit(session(owner), REQUEST_ID))
                .isInstanceOf(BusinessRuleException.class);
        verify(history, times(1)).save(any());
    }

    @Test
    void anEmptyDraftCannotBeSubmitted() {
        PurchaseRequest draft = existing(owner, it, RequestStatus.DRAFT);
        budget("100.00", "0.00");

        assertThatThrownBy(() -> service.submit(session(owner), REQUEST_ID))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("at least one item");
        assertStillAnUnsubmittedDraft(draft);
    }

    @Test
    void aStoredInvalidItemBlocksSubmission() {
        PurchaseRequest draft = existing(owner, it, RequestStatus.DRAFT);
        draft.addItem("Pen", 0, new BigDecimal("10.00"));
        budget("100.00", "0.00");

        assertThatThrownBy(() -> service.submit(session(owner), REQUEST_ID))
                .isInstanceOf(BusinessRuleException.class);
        assertStillAnUnsubmittedDraft(draft);
    }

    @Test
    void aMissingBudgetBlocksSubmission() {
        PurchaseRequest draft = existing(owner, it, RequestStatus.DRAFT);
        draft.addItem("Pen", 1, new BigDecimal("10.00"));

        assertThatThrownBy(() -> service.submit(session(owner), REQUEST_ID))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no budget");
        assertStillAnUnsubmittedDraft(draft);
    }

    @Test
    void availableBudgetIsAllocatedMinusCommitted() {
        PurchaseRequest draft = existing(owner, it, RequestStatus.DRAFT);
        draft.addItem("Desk", 1, new BigDecimal("400.01"));
        budget("1000.00", "600.00");

        assertThatThrownBy(() -> service.submit(session(owner), REQUEST_ID))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Insufficient departmental budget");
        assertStillAnUnsubmittedDraft(draft);
    }

    @Test
    void spendingExactlyTheAvailableBudgetIsAllowed() {
        existing(owner, it, RequestStatus.DRAFT).addItem("Desk", 1, new BigDecimal("400.00"));
        budget("1000.00", "600.00");

        assertThat(service.submit(session(owner), REQUEST_ID).status())
                .isEqualTo(RequestStatus.PENDING_MANAGER);
    }

    // --- Helpers ---

    private void assertStillAnUnsubmittedDraft(PurchaseRequest request) {
        assertThat(request.getStatus()).isEqualTo(RequestStatus.DRAFT);
        assertThat(request.getSubmittedAt()).isNull();
        verify(history, never()).save(any());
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

    /** The session as it would be if the user logged in right now. */
    private static AuthenticatedUser session(User user) {
        return new AuthenticatedUser(user);
    }

    private PurchaseRequest existing(User requester, Department department, RequestStatus status) {
        PurchaseRequest request = new PurchaseRequest("Title", "Reason", requester, department);
        ReflectionTestUtils.setField(request, "id", REQUEST_ID);
        request.setStatus(status);
        when(requests.findById(REQUEST_ID)).thenReturn(Optional.of(request));
        when(requests.findByIdForUpdate(REQUEST_ID)).thenReturn(Optional.of(request));
        return request;
    }

    private DepartmentBudget budget(String allocated, String committed) {
        DepartmentBudget budget = new DepartmentBudget(it, new BigDecimal(allocated));
        budget.setCommittedAmount(new BigDecimal(committed));
        when(budgets.findByDepartmentId(it.getId())).thenReturn(Optional.of(budget));
        return budget;
    }

    private static ItemInput item(String name, int quantity, String unitPrice) {
        return new ItemInput(name, quantity, new BigDecimal(unitPrice));
    }

    private static PurchaseRequestInput input(ItemInput... items) {
        return new PurchaseRequestInput("Title", "Reason", List.of(items));
    }
}
