package com.procureflow.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.procureflow.dto.AllocationInput;
import com.procureflow.dto.ApprovalInput;
import com.procureflow.dto.ItemInput;
import com.procureflow.dto.PurchaseRequestInput;
import com.procureflow.dto.RejectionInput;
import com.procureflow.entity.Department;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.RequestStatus;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.exception.BusinessRuleException;
import com.procureflow.exception.ForbiddenOperationException;
import com.procureflow.repository.ApprovalHistoryRepository;
import com.procureflow.repository.BudgetAdjustmentRepository;
import com.procureflow.repository.DepartmentBudgetRepository;
import com.procureflow.repository.DepartmentRepository;
import com.procureflow.repository.PurchaseRequestRepository;
import com.procureflow.repository.UserRepository;
import com.procureflow.security.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Approval, rejection and allocation changes against the MySQL TEST database, with real transactions,
 * real row locks and several threads. Skipped when TEST_DB_URL is not set.
 *
 * <p>The services commit for real, so each test creates its own department, budget and users, and
 * afterwards deletes only the rows belonging to them. Every outcome is checked by reading the database
 * afresh (JdbcTemplate, its own connection), never only from what a service returned.
 *
 * <p>The concurrency tests do not rely on lucky timing. The test first holds the row lock itself, inside
 * its own transaction; the workers then run and must wait behind it (checked); releasing the lock lets all
 * of them go at once. Every wait has a time limit, and the lock is released even if an assertion fails.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}",
        "spring.datasource.hikari.maximum-pool-size=12",
        "procureflow.seed.enabled=false"
})
class ApprovalMySqlTests {

    private static final long WAIT_SECONDS = 30;

    @Autowired
    private PurchaseRequestService requestService;
    @Autowired
    private ApprovalService approvalService;
    @Autowired
    private BudgetService budgetService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private DepartmentRepository departments;
    @Autowired
    private DepartmentBudgetRepository budgets;
    @Autowired
    private UserRepository users;
    @Autowired
    private PurchaseRequestRepository requests;
    @MockitoSpyBean
    private ApprovalHistoryRepository history;
    @MockitoSpyBean
    private BudgetAdjustmentRepository adjustmentRepository;

    private Long departmentId;
    private Long budgetId;
    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> requestIds = new ArrayList<>();
    private AuthenticatedUser employee;
    private AuthenticatedUser manager1;
    private AuthenticatedUser manager2;
    private AuthenticatedUser finance1;
    private AuthenticatedUser finance2;

    @BeforeEach
    void createTestRecords() {
        // Safety net: never write test data into the real database.
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).endsWith("_test");

        String unique = UUID.randomUUID().toString();
        Department department = departments.save(new Department("Approval Test " + unique));
        departmentId = department.getId();
        budgetId = budgets.save(new DepartmentBudget(department, new BigDecimal("50000.00"))).getId();
        employee = account("employee", Role.EMPLOYEE, department, unique);
        manager1 = account("manager1", Role.MANAGER, department, unique);
        manager2 = account("manager2", Role.MANAGER, department, unique);
        finance1 = account("finance1", Role.FINANCE, department, unique);
        finance2 = account("finance2", Role.FINANCE, department, unique);
    }

    @AfterEach
    void deleteOnlyTheRecordsThisTestCreated() {
        SecurityContextHolder.clearContext();
        for (Long requestId : requestIds) {
            jdbc.update("DELETE FROM approval_history WHERE purchase_request_id = ?", requestId);
            jdbc.update("DELETE FROM purchase_request_items WHERE purchase_request_id = ?", requestId);
            jdbc.update("DELETE FROM purchase_requests WHERE id = ?", requestId);
        }
        if (budgetId != null) {
            jdbc.update("DELETE FROM budget_adjustments WHERE department_budget_id = ?", budgetId);
            jdbc.update("DELETE FROM department_budgets WHERE id = ?", budgetId);
        }
        for (Long userId : userIds) {
            jdbc.update("DELETE FROM users WHERE id = ?", userId);
        }
        if (departmentId != null) {
            jdbc.update("DELETE FROM departments WHERE id = ?", departmentId);
        }
    }

    // ---------- Sequential flows ----------

    @Test
    void aRequestAboveTheLimitNeedsBothApprovalsAndCommitsOnlyAtTheEnd() {
        Long id = submitted("10000.01");

        as(manager1, () -> approvalService.approve(manager1, id, approval(RequestStatus.PENDING_MANAGER)));
        assertThat(status(id)).isEqualTo("PENDING_FINANCE");
        assertThat(committed()).isEqualByComparingTo("0.00");

        // Manager approval again, and a Manager at the finance stage, are both refused.
        assertThatThrownBy(() -> as(manager2, () -> approvalService.approve(manager2, id,
                approval(RequestStatus.PENDING_MANAGER)))).isInstanceOf(ForbiddenOperationException.class);

        as(finance1, () -> approvalService.approve(finance1, id, approval(RequestStatus.PENDING_FINANCE)));
        assertThat(status(id)).isEqualTo("APPROVED");
        assertThat(committed()).isEqualByComparingTo("10000.01");

        assertThatThrownBy(() -> as(finance2, () -> approvalService.approve(finance2, id,
                approval(RequestStatus.PENDING_FINANCE)))).isInstanceOf(BusinessRuleException.class);
        assertThat(committed()).isEqualByComparingTo("10000.01");
        assertThat(historyOf(id)).containsExactly("SUBMIT:DRAFT>PENDING_MANAGER",
                "APPROVE:PENDING_MANAGER>PENDING_FINANCE", "APPROVE:PENDING_FINANCE>APPROVED");
    }

    @Test
    void aRequestAtTheLimitNeedsOnlyTheManager() {
        Long id = submitted("10000.00");

        as(manager1, () -> approvalService.approve(manager1, id, approval(RequestStatus.PENDING_MANAGER)));

        assertThat(status(id)).isEqualTo("APPROVED");
        assertThat(committed()).isEqualByComparingTo("10000.00");
        assertThat(historyOf(id)).containsExactly("SUBMIT:DRAFT>PENDING_MANAGER",
                "APPROVE:PENDING_MANAGER>APPROVED");
    }

    @Test
    void aRejectionKeepsItsReasonAndCommitsNothing() {
        Long id = submitted("500.00");

        as(manager1, () -> approvalService.reject(manager1, id,
                new RejectionInput(RequestStatus.PENDING_MANAGER, "Not this quarter")));

        assertThat(status(id)).isEqualTo("REJECTED");
        assertThat(committed()).isEqualByComparingTo("0.00");
        assertThat(jdbc.queryForObject("SELECT comments FROM approval_history WHERE purchase_request_id = ? "
                + "AND action = 'REJECT'", String.class, id)).isEqualTo("Not this quarter");
        assertThatThrownBy(() -> as(manager2, () -> approvalService.approve(manager2, id,
                approval(RequestStatus.PENDING_MANAGER)))).isInstanceOf(BusinessRuleException.class);
        assertThat(status(id)).isEqualTo("REJECTED");
    }

    @Test
    void insufficientBudgetAtFinalApprovalKeepsThePendingStateAndWritesNoApproveRow() {
        Long id = submitted("400.00");
        jdbc.update("UPDATE department_budgets SET committed_amount = 49700.00 WHERE id = ?", budgetId);

        assertThatThrownBy(() -> as(manager1, () -> approvalService.approve(manager1, id,
                approval(RequestStatus.PENDING_MANAGER)))).isInstanceOf(BusinessRuleException.class);

        assertThat(status(id)).isEqualTo("PENDING_MANAGER");
        assertThat(committed()).isEqualByComparingTo("49700.00");
        assertThat(historyOf(id)).containsExactly("SUBMIT:DRAFT>PENDING_MANAGER");
    }

    @Test
    void financeChangesTheAllocationAndTheAuditRowIsStored() {
        as(finance1, () -> budgetService.adjustAllocation(finance1, departmentId,
                new AllocationInput(new BigDecimal("60000.50"), "Growth")));

        assertThat(allocated()).isEqualByComparingTo("60000.50");
        Map<String, Object> audit = jdbc.queryForMap("SELECT previous_allocated_amount, new_allocated_amount, "
                + "reason, acting_user_id FROM budget_adjustments WHERE department_budget_id = ?", budgetId);
        assertThat((BigDecimal) audit.get("previous_allocated_amount")).isEqualByComparingTo("50000.00");
        assertThat((BigDecimal) audit.get("new_allocated_amount")).isEqualByComparingTo("60000.50");
        assertThat(audit.get("reason")).isEqualTo("Growth");
        assertThat(((Number) audit.get("acting_user_id")).longValue()).isEqualTo(finance1.getId());
    }

    @Test
    void theAllocationCannotDropBelowWhatIsCommitted() {
        Long id = submitted("700.00");
        as(manager1, () -> approvalService.approve(manager1, id, approval(RequestStatus.PENDING_MANAGER)));

        assertThatThrownBy(() -> as(finance1, () -> budgetService.adjustAllocation(finance1, departmentId,
                new AllocationInput(new BigDecimal("699.99"), "Too low")))).isInstanceOf(BusinessRuleException.class);
        assertThat(allocated()).isEqualByComparingTo("50000.00");
        assertThat(adjustmentRows()).isZero();

        as(finance1, () -> budgetService.adjustAllocation(finance1, departmentId,
                new AllocationInput(new BigDecimal("700.00"), "Exactly committed")));
        assertThat(allocated()).isEqualByComparingTo("700.00");
    }

    // ---------- Concurrency ----------

    /** Test 1: two simultaneous final approvals of the same request: one wins, the budget is committed once. */
    @Test
    void twoSimultaneousFinalApprovalsOfOneRequestCommitTheBudgetOnce() throws Exception {
        Long id = submitted("1200.00");

        List<Outcome> outcomes = whileHoldingLock(() -> requests.findByIdForUpdate(id).orElseThrow(), List.of(
                () -> as(manager1, () -> approvalService.approve(manager1, id, approval(RequestStatus.PENDING_MANAGER))),
                () -> as(manager2, () -> approvalService.approve(manager2, id, approval(RequestStatus.PENDING_MANAGER)))));

        assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded()).singleElement()
                .satisfies(outcome -> assertThat(outcome.error()).isInstanceOf(BusinessRuleException.class));
        assertThat(status(id)).isEqualTo("APPROVED");
        assertThat(committed()).isEqualByComparingTo("1200.00");
        assertThat(historyOf(id)).containsExactly("SUBMIT:DRAFT>PENDING_MANAGER", "APPROVE:PENDING_MANAGER>APPROVED");
    }

    /** Test 2: three requests of 400 against 1,000: only two are affordable, however they interleave. */
    @Test
    void requestsCompetingForTooLittleBudgetOnlyTheAffordableOnesSucceed() throws Exception {
        jdbc.update("UPDATE department_budgets SET allocated_amount = 1000.00 WHERE id = ?", budgetId);
        List<Long> ids = List.of(submitted("400.00"), submitted("400.00"), submitted("400.00"));
        List<Callable<Object>> approvals = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            Long id = ids.get(i);
            AuthenticatedUser approver = i % 2 == 0 ? manager1 : manager2;
            approvals.add(() -> as(approver, () -> approvalService.approve(approver, id,
                    approval(RequestStatus.PENDING_MANAGER))));
        }

        // Everyone holds their own request lock quickly, then queues on the budget row, which we hold.
        List<Outcome> outcomes = whileHoldingLock(() -> budgets.findByDepartmentIdForUpdate(departmentId).orElseThrow(),
                approvals);

        assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(2);
        assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded()).singleElement()
                .satisfies(outcome -> assertThat(outcome.error()).isInstanceOf(BusinessRuleException.class)
                        .hasMessage("Insufficient departmental budget"));
        assertThat(committed()).isEqualByComparingTo("800.00");
        assertThat(allocated()).isEqualByComparingTo("1000.00");
        assertThat(ids).filteredOn(id -> status(id).equals("APPROVED")).hasSize(2);
        assertThat(ids).filteredOn(id -> status(id).equals("PENDING_MANAGER")).hasSize(1);
        assertThat(ids).filteredOn(id -> historyOf(id).contains("APPROVE:PENDING_MANAGER>APPROVED")).hasSize(2);
    }

    /** Test 3: a final approval and an allocation cut race for the same budget row. */
    @Test
    void anApprovalAndAnAllocationCutRacingKeepTheBudgetConsistent() throws Exception {
        jdbc.update("UPDATE department_budgets SET allocated_amount = 1000.00 WHERE id = ?", budgetId);
        Long id = submitted("600.00");

        List<Outcome> outcomes = whileHoldingLock(() -> budgets.findByDepartmentIdForUpdate(departmentId).orElseThrow(),
                List.of(
                        () -> as(manager1, () -> approvalService.approve(manager1, id, approval(RequestStatus.PENDING_MANAGER))),
                        () -> as(finance1, () -> budgetService.adjustAllocation(finance1, departmentId,
                                new AllocationInput(new BigDecimal("500.00"), "Cut")))));

        // Whichever ran first wins; the other must then be refused (cut below 600, or 600 > 500 available).
        assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded()).singleElement()
                .satisfies(outcome -> assertThat(outcome.error()).isInstanceOf(BusinessRuleException.class));
        assertThat(allocated()).isGreaterThanOrEqualTo(committed());
        if (status(id).equals("APPROVED")) {
            assertThat(committed()).isEqualByComparingTo("600.00");
            assertThat(allocated()).isEqualByComparingTo("1000.00");
            assertThat(adjustmentRows()).isZero();
        }
        else {
            assertThat(status(id)).isEqualTo("PENDING_MANAGER");
            assertThat(committed()).isEqualByComparingTo("0.00");
            assertThat(allocated()).isEqualByComparingTo("500.00");
            assertThat(adjustmentRows()).isEqualTo(1);
            assertThat(historyOf(id)).containsExactly("SUBMIT:DRAFT>PENDING_MANAGER");
        }
    }

    /** Test 4a: the history row cannot be written after the budget and request were already updated. */
    @Test
    void ifTheApprovalHistoryFailsTheFlushedBudgetAndRequestChangesAreRolledBack() {
        Long id = submitted("900.00");
        doThrow(new IllegalStateException("simulated failure")).when(history).save(any());

        assertThatThrownBy(() -> as(manager1, () -> approvalService.approve(manager1, id,
                approval(RequestStatus.PENDING_MANAGER)))).hasMessageContaining("simulated failure");

        assertThat(status(id)).isEqualTo("PENDING_MANAGER");
        assertThat(committed()).isEqualByComparingTo("0.00");
        assertThat(historyOf(id)).containsExactly("SUBMIT:DRAFT>PENDING_MANAGER");
    }

    /** Test 4b: the same for a rejection. */
    @Test
    void ifTheRejectionHistoryFailsTheStatusChangeIsRolledBack() {
        Long id = submitted("900.00");
        doThrow(new IllegalStateException("simulated failure")).when(history).save(any());

        assertThatThrownBy(() -> as(manager1, () -> approvalService.reject(manager1, id,
                new RejectionInput(RequestStatus.PENDING_MANAGER, "No")))).hasMessageContaining("simulated failure");

        assertThat(status(id)).isEqualTo("PENDING_MANAGER");
        assertThat(historyOf(id)).containsExactly("SUBMIT:DRAFT>PENDING_MANAGER");
    }

    /** Test 4c: an allocation change and its audit row are one unit. */
    @Test
    void ifTheAuditRowFailsTheAllocationChangeIsRolledBack() {
        doThrow(new IllegalStateException("simulated failure")).when(adjustmentRepository).save(any());

        assertThatThrownBy(() -> as(finance1, () -> budgetService.adjustAllocation(finance1, departmentId,
                new AllocationInput(new BigDecimal("70000.00"), "Growth")))).hasMessageContaining("simulated failure");

        assertThat(allocated()).isEqualByComparingTo("50000.00");
        assertThat(adjustmentRows()).isZero();
    }

    // ---------- Helpers ----------

    private record Outcome(boolean succeeded, Throwable error) {
    }

    /**
     * Takes a row lock in this thread's own transaction, starts the workers, checks that every worker has
     * started and is still waiting, then commits (releasing the lock) and collects every result. The wait
     * on each worker is bounded: a worker that never finishes fails the test.
     */
    private List<Outcome> whileHoldingLock(Runnable takeLock, List<? extends Callable<?>> workers) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(workers.size());
        CountDownLatch started = new CountDownLatch(workers.size());
        List<Future<Outcome>> futures = new ArrayList<>();
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
                takeLock.run();
                for (Callable<?> worker : workers) {
                    futures.add(executor.submit(() -> {
                        started.countDown();
                        try {
                            worker.call();
                            return new Outcome(true, null);
                        }
                        catch (Throwable error) {
                            return new Outcome(false, error);
                        }
                    }));
                }
                try {
                    assertThat(started.await(WAIT_SECONDS, TimeUnit.SECONDS)).as("workers started").isTrue();
                    Thread.sleep(1500); // generous time for them to reach the lock
                }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                assertThat(futures).as("workers must be waiting behind the lock").noneMatch(Future::isDone);
            }); // commit: the lock is released here, also when an assertion above failed (rollback)

            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> future : futures) {
                outcomes.add(future.get(WAIT_SECONDS, TimeUnit.SECONDS)); // a timeout fails the test
            }
            return outcomes;
        }
        finally {
            executor.shutdownNow();
        }
    }

    /** Runs the action as the given logged-in user, as a web request would. */
    private <T> T as(AuthenticatedUser user, Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        }
        finally {
            SecurityContextHolder.clearContext();
        }
    }

    private AuthenticatedUser account(String name, Role role, Department department, String unique) {
        User user = users.save(new User("Approval Test " + name, name + "-" + unique + "@example.com",
                "unused-hash", role, department));
        userIds.add(user.getId());
        return new AuthenticatedUser(user);
    }

    /** A request with one item of the given total, submitted by the employee. */
    private Long submitted(String total) {
        Long id = as(employee, () -> requestService.create(employee, new PurchaseRequestInput("Approval test",
                "Reason", List.of(new ItemInput("Thing", 1, new BigDecimal(total)))))).id();
        requestIds.add(id);
        as(employee, () -> requestService.submit(employee, id));
        return id;
    }

    private static ApprovalInput approval(RequestStatus expected) {
        return new ApprovalInput(expected, null);
    }

    private String status(Long requestId) {
        return jdbc.queryForObject("SELECT status FROM purchase_requests WHERE id = ?", String.class, requestId);
    }

    private List<String> historyOf(Long requestId) {
        return jdbc.queryForList("SELECT CONCAT(action, ':', previous_status, '>', resulting_status) "
                + "FROM approval_history WHERE purchase_request_id = ? ORDER BY id", String.class, requestId);
    }

    private BigDecimal committed() {
        return jdbc.queryForObject("SELECT committed_amount FROM department_budgets WHERE id = ?",
                BigDecimal.class, budgetId);
    }

    private BigDecimal allocated() {
        return jdbc.queryForObject("SELECT allocated_amount FROM department_budgets WHERE id = ?",
                BigDecimal.class, budgetId);
    }

    private int adjustmentRows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM budget_adjustments WHERE department_budget_id = ?",
                Integer.class, budgetId);
    }
}
