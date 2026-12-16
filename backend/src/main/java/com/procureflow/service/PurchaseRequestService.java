package com.procureflow.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.procureflow.dto.HistoryEntryResponse;
import com.procureflow.dto.ItemInput;
import com.procureflow.dto.PurchaseRequestInput;
import com.procureflow.dto.PurchaseRequestResponse;
import com.procureflow.dto.PurchaseRequestSummary;
import com.procureflow.entity.ApprovalHistory;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.PurchaseRequest;
import com.procureflow.entity.PurchaseRequestItem;
import com.procureflow.entity.RequestStatus;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.entity.WorkflowAction;
import com.procureflow.exception.BusinessRuleException;
import com.procureflow.exception.ForbiddenOperationException;
import com.procureflow.exception.InvalidInputException;
import com.procureflow.exception.ResourceNotFoundException;
import com.procureflow.repository.ApprovalHistoryRepository;
import com.procureflow.repository.DepartmentBudgetRepository;
import com.procureflow.repository.PurchaseRequestRepository;
import com.procureflow.security.AuthenticatedUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creating, editing, reading and submitting purchase requests.
 *
 * <p>Editing and submitting lock the request row first, so two of them on the same request run one
 * after the other. They use READ_COMMITTED: with MySQL's default isolation, an operation that had to
 * wait for the lock could still read the items as they were before the other one changed them.
 *
 * <p>Lock order, for later milestones that also lock the budget: request row first, then budget row.
 */
@Service
public class PurchaseRequestService {

    /** The largest value a DECIMAL(19,2) column can hold. */
    static final BigDecimal MAX_AMOUNT = new BigDecimal("99999999999999999.99");

    private final PurchaseRequestRepository requests;
    private final DepartmentBudgetRepository budgets;
    private final ApprovalHistoryRepository history;
    private final CurrentUserService currentUsers;

    public PurchaseRequestService(PurchaseRequestRepository requests, DepartmentBudgetRepository budgets,
            ApprovalHistoryRepository history, CurrentUserService currentUsers) {
        this.requests = requests;
        this.budgets = budgets;
        this.history = history;
        this.currentUsers = currentUsers;
    }

    @Transactional
    public PurchaseRequestResponse create(AuthenticatedUser sessionUser, PurchaseRequestInput input) {
        User actor = currentUsers.require(sessionUser);
        PurchaseRequest request = new PurchaseRequest(input.title().strip(), input.justification().strip(),
                actor, actor.getDepartment());
        replaceItems(request, input.items());
        return PurchaseRequestResponse.from(requests.saveAndFlush(request));
    }

    @Transactional(readOnly = true)
    public List<PurchaseRequestSummary> listOwn(AuthenticatedUser sessionUser) {
        User actor = currentUsers.require(sessionUser);
        return requests.findByRequesterIdOrderByCreatedAtDesc(actor.getId()).stream()
                .map(PurchaseRequestSummary::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public PurchaseRequestResponse get(AuthenticatedUser sessionUser, Long id) {
        User actor = currentUsers.require(sessionUser);
        return PurchaseRequestResponse.from(findReadable(actor, id));
    }

    @Transactional(readOnly = true)
    public List<HistoryEntryResponse> history(AuthenticatedUser sessionUser, Long id) {
        User actor = currentUsers.require(sessionUser);
        PurchaseRequest request = findReadable(actor, id);
        return history.findByPurchaseRequestIdOrderByActedAtAsc(request.getId()).stream()
                .map(HistoryEntryResponse::from)
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PurchaseRequestResponse update(AuthenticatedUser sessionUser, Long id, PurchaseRequestInput input) {
        User actor = currentUsers.require(sessionUser);
        PurchaseRequest request = lockOwnDraft(actor, id);

        request.setTitle(input.title().strip());
        request.setJustification(input.justification().strip());
        // A draft follows its owner if they have moved department. It is fixed once submitted.
        request.setDepartment(actor.getDepartment());
        replaceItems(request, input.items());
        request.markUpdated();
        requests.flush(); // so the response includes the new item IDs
        return PurchaseRequestResponse.from(request);
    }

    /**
     * Moves a draft to PENDING_MANAGER. The budget is only checked: nothing is reserved or deducted.
     * Any exception rolls the whole transaction back, leaving the request a draft.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PurchaseRequestResponse submit(AuthenticatedUser sessionUser, Long id) {
        User actor = currentUsers.require(sessionUser);
        PurchaseRequest request = lockOwnDraft(actor, id);

        if (request.getItems().isEmpty()) {
            throw new BusinessRuleException("Add at least one item before submitting");
        }
        request.getItems().forEach(PurchaseRequestService::requireValid);
        BigDecimal total = totalOf(request.getItems());

        DepartmentBudget budget = budgets.findByDepartmentId(actor.getDepartment().getId())
                .orElseThrow(() -> new BusinessRuleException("Your department has no budget"));
        BigDecimal available = budget.getAllocatedAmount().subtract(budget.getCommittedAmount());
        if (total.compareTo(available) > 0) {
            throw new BusinessRuleException("Insufficient departmental budget");
        }

        request.setDepartment(actor.getDepartment());
        request.setTotalAmount(total);
        request.setStatus(RequestStatus.PENDING_MANAGER);
        request.setSubmittedAt(Instant.now().truncatedTo(ChronoUnit.MICROS));
        history.save(new ApprovalHistory(request, actor, WorkflowAction.SUBMIT,
                RequestStatus.DRAFT, RequestStatus.PENDING_MANAGER, null));
        requests.flush();
        return PurchaseRequestResponse.from(request);
    }

    /** Own requests are always readable. Drafts are private; others depend on role and department. */
    static boolean canRead(User actor, PurchaseRequest request) {
        if (isOwner(actor, request)) {
            return true;
        }
        if (request.getStatus() == RequestStatus.DRAFT) {
            return false;
        }
        return actor.getRole() == Role.FINANCE
                || (actor.getRole() == Role.MANAGER
                        && request.getDepartment().getId().equals(actor.getDepartment().getId()));
    }

    private static boolean isOwner(User actor, PurchaseRequest request) {
        return request.getRequester().getId().equals(actor.getId());
    }

    private PurchaseRequest findReadable(User actor, Long id) {
        return requests.findById(id)
                .filter(request -> canRead(actor, request))
                .orElseThrow(ResourceNotFoundException::new);
    }

    /** Locks the row first, then checks it, so the checks still hold when the change is saved. */
    private PurchaseRequest lockOwnDraft(User actor, Long id) {
        PurchaseRequest request = requests.findByIdForUpdate(id)
                .filter(found -> canRead(actor, found))
                .orElseThrow(ResourceNotFoundException::new);
        if (!isOwner(actor, request)) {
            throw new ForbiddenOperationException("Only the requester can change this request");
        }
        if (request.getStatus() != RequestStatus.DRAFT) {
            throw new BusinessRuleException("Only a draft can be changed or submitted");
        }
        return request;
    }

    private static void replaceItems(PurchaseRequest request, List<ItemInput> items) {
        request.clearItems(); // orphan removal deletes the old rows
        for (ItemInput item : items) {
            // setScale without a rounding mode throws rather than round.
            request.addItem(item.itemName().strip(), item.quantity(), item.unitPrice().setScale(2));
        }
        request.setTotalAmount(totalOf(request.getItems()));
    }

    static BigDecimal totalOf(List<PurchaseRequestItem> items) {
        BigDecimal total = items.stream()
                .map(item -> item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity())))
                .reduce(new BigDecimal("0.00"), BigDecimal::add);
        if (total.compareTo(MAX_AMOUNT) > 0) {
            throw new InvalidInputException("The total amount is too large");
        }
        return total;
    }

    /** Stored items are checked again before submission. */
    private static void requireValid(PurchaseRequestItem item) {
        if (item.getItemName() == null || item.getItemName().isBlank()
                || item.getQuantity() <= 0
                || item.getUnitPrice() == null || item.getUnitPrice().signum() <= 0) {
            throw new BusinessRuleException("The request contains an invalid item");
        }
    }
}
