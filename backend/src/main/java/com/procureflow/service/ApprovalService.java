package com.procureflow.service;

import java.math.BigDecimal;
import java.util.List;

import com.procureflow.dto.ApprovalInput;
import com.procureflow.dto.ApprovalQueueItem;
import com.procureflow.dto.PurchaseRequestResponse;
import com.procureflow.dto.RejectionInput;
import com.procureflow.entity.ApprovalHistory;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.PurchaseRequest;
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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Approval queues, approval and rejection.
 *
 * <p>Approving or rejecting is one transaction. It locks the request row first and, only for a final
 * approval, the budget row second (the same order everywhere). Everything that can be refused is checked
 * before anything is changed; any exception rolls the whole transaction back, including the request and
 * budget changes that were already sent to the database.
 *
 * <p>READ_COMMITTED, as for editing: a locking read always returns the latest committed row, but the plain
 * reads that follow it (such as the items) would use an older snapshot under MySQL's default.
 *
 * <p>Order of checks, which decides the error a caller gets:
 * <ol>
 * <li>role on the session (Spring Security): Employees get 403</li>
 * <li>the account in the database (401 if inactive or changed)</li>
 * <li>expectedStatus must be a pending stage (400)</li>
 * <li>the request must exist and be visible to the caller (404, the same answer for both)</li>
 * <li>it must not be the caller's own request (403)</li>
 * <li>it must be pending, not a draft or finished (409)</li>
 * <li>the caller must be the approver for its current stage (403)</li>
 * <li>expectedStatus must match the current stage (409)</li>
 * <li>final approval only: budget exists and has enough available (409)</li>
 * </ol>
 */
@Service
public class ApprovalService {

    /** Up to and including this total, Manager approval is enough. */
    static final BigDecimal MANAGER_ONLY_LIMIT = new BigDecimal("10000.00");

    private final PurchaseRequestRepository requests;
    private final DepartmentBudgetRepository budgets;
    private final ApprovalHistoryRepository history;
    private final CurrentUserService currentUsers;

    public ApprovalService(PurchaseRequestRepository requests, DepartmentBudgetRepository budgets,
            ApprovalHistoryRepository history, CurrentUserService currentUsers) {
        this.requests = requests;
        this.budgets = budgets;
        this.history = history;
        this.currentUsers = currentUsers;
    }

    /** Managers: their department's PENDING_MANAGER requests. Finance: all PENDING_FINANCE. Never their own. */
    @PreAuthorize("hasAnyRole('MANAGER', 'FINANCE')")
    @Transactional(readOnly = true)
    public List<ApprovalQueueItem> pending(AuthenticatedUser sessionUser) {
        User actor = currentUsers.require(sessionUser);
        List<PurchaseRequest> found = actor.getRole() == Role.FINANCE
                ? requests.findAwaitingFinance(actor.getId())
                : requests.findAwaitingManager(actor.getDepartment().getId(), actor.getId());
        return found.stream().map(ApprovalQueueItem::from).toList();
    }

    @PreAuthorize("hasAnyRole('MANAGER', 'FINANCE')")
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public PurchaseRequestResponse approve(AuthenticatedUser sessionUser, Long id, ApprovalInput input) {
        User actor = currentUsers.require(sessionUser);
        requirePendingStage(input.expectedStatus());
        PurchaseRequest request = lockForDecision(actor, id, input.expectedStatus());

        RequestStatus previous = request.getStatus();
        BigDecimal total = PurchaseRequestService.totalOf(request.getItems());
        RequestStatus result;
        if (previous == RequestStatus.PENDING_MANAGER && total.compareTo(MANAGER_ONLY_LIMIT) > 0) {
            result = RequestStatus.PENDING_FINANCE; // Finance still has to approve: nothing is committed yet
        }
        else {
            commitBudget(request, total);
            result = RequestStatus.APPROVED;
        }
        return finish(request, actor, WorkflowAction.APPROVE, previous, result, clean(input.comments()));
    }

    /** Rejecting commits nothing and releases nothing, because pending requests never reserve funds. */
    @PreAuthorize("hasAnyRole('MANAGER', 'FINANCE')")
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public PurchaseRequestResponse reject(AuthenticatedUser sessionUser, Long id, RejectionInput input) {
        User actor = currentUsers.require(sessionUser);
        requirePendingStage(input.expectedStatus());
        String reason = clean(input.reason());
        if (reason == null) {
            throw new InvalidInputException("A reason is required to reject a request");
        }
        PurchaseRequest request = lockForDecision(actor, id, input.expectedStatus());

        return finish(request, actor, WorkflowAction.REJECT, request.getStatus(), RequestStatus.REJECTED, reason);
    }

    /**
     * Step 1 of a final approval's locking: the request row is already locked by the caller. Locks the
     * department's budget row, reads the figures from that locked row, and adds the request's total to the
     * committed amount if enough is available. The budget is not loaded anywhere before this point.
     */
    private void commitBudget(PurchaseRequest request, BigDecimal total) {
        DepartmentBudget budget = budgets.findByDepartmentIdForUpdate(request.getDepartment().getId())
                .orElseThrow(() -> new BusinessRuleException("The department has no budget"));
        BigDecimal available = budget.getAllocatedAmount().subtract(budget.getCommittedAmount());
        if (total.compareTo(available) > 0) {
            throw new BusinessRuleException("Insufficient departmental budget");
        }
        budget.setCommittedAmount(budget.getCommittedAmount().add(total));
    }

    /**
     * Saves the new status, sends the request and budget changes to the database, then writes the history.
     * If the history cannot be written, the exception rolls back the changes that were already sent.
     */
    private PurchaseRequestResponse finish(PurchaseRequest request, User actor, WorkflowAction action,
            RequestStatus previous, RequestStatus result, String comments) {
        request.setStatus(result);
        request.markUpdated();
        requests.flush();
        history.save(new ApprovalHistory(request, actor, action, previous, result, comments));
        requests.flush();
        return PurchaseRequestResponse.from(request);
    }

    /** Locks the request first, then applies checks 4 to 8 of the list above. */
    private PurchaseRequest lockForDecision(User actor, Long id, RequestStatus expected) {
        PurchaseRequest request = requests.findByIdForUpdate(id)
                .filter(found -> PurchaseRequestService.canRead(actor, found))
                .orElseThrow(ResourceNotFoundException::new);

        if (request.getRequester().getId().equals(actor.getId())) {
            throw new ForbiddenOperationException("You cannot approve or reject your own request");
        }
        RequestStatus status = request.getStatus();
        if (status != RequestStatus.PENDING_MANAGER && status != RequestStatus.PENDING_FINANCE) {
            throw new BusinessRuleException("This request is not waiting for approval");
        }
        // A Manager who got this far can see the request, so it is in their own department.
        Role approver = status == RequestStatus.PENDING_MANAGER ? Role.MANAGER : Role.FINANCE;
        if (actor.getRole() != approver) {
            throw new ForbiddenOperationException(approver == Role.MANAGER
                    ? "Manager approval is needed at this stage"
                    : "Finance approval is needed at this stage");
        }
        if (status != expected) {
            throw new BusinessRuleException("The request is no longer at the stage you expected");
        }
        return request;
    }

    private static void requirePendingStage(RequestStatus expected) {
        if (expected != RequestStatus.PENDING_MANAGER && expected != RequestStatus.PENDING_FINANCE) {
            throw new InvalidInputException("expectedStatus must be PENDING_MANAGER or PENDING_FINANCE");
        }
    }

    /** Trims; empty becomes null. */
    private static String clean(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        return text.strip();
    }
}
