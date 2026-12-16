package com.procureflow.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.procureflow.dto.ItemInput;
import com.procureflow.dto.PurchaseRequestInput;
import com.procureflow.dto.PurchaseRequestResponse;
import com.procureflow.entity.Department;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.RequestStatus;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.exception.BusinessRuleException;
import com.procureflow.repository.ApprovalHistoryRepository;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Real transactions and row locks against the MySQL TEST database. Skipped when TEST_DB_URL is not set.
 *
 * <p>The service commits for real, so each test creates its own department, budget and user, and
 * afterwards deletes only the rows belonging to them.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}",
        "procureflow.seed.enabled=false"
})
class PurchaseRequestMySqlTests {

    @Autowired
    private PurchaseRequestService service;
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

    private Long departmentId;
    private Long budgetId;
    private Long userId;
    private AuthenticatedUser session;

    @BeforeEach
    void createTestRecords() {
        // Safety net: never write test data into the real database.
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).endsWith("_test");

        String unique = UUID.randomUUID().toString();
        Department department = departments.save(new Department("Request Test " + unique));
        departmentId = department.getId();
        budgetId = budgets.save(new DepartmentBudget(department, new BigDecimal("1000.00"))).getId();
        User user = users.save(new User("Request Test User", "request-" + unique + "@example.com",
                "unused-hash", Role.EMPLOYEE, department));
        userId = user.getId();
        session = new AuthenticatedUser(user);
    }

    @AfterEach
    void deleteOnlyTheRecordsThisTestCreated() {
        if (userId != null) {
            List<Long> requestIds = jdbc.queryForList(
                    "SELECT id FROM purchase_requests WHERE requester_id = ?", Long.class, userId);
            for (Long requestId : requestIds) {
                jdbc.update("DELETE FROM approval_history WHERE purchase_request_id = ?", requestId);
                jdbc.update("DELETE FROM purchase_request_items WHERE purchase_request_id = ?", requestId);
                jdbc.update("DELETE FROM purchase_requests WHERE id = ?", requestId);
            }
            jdbc.update("DELETE FROM users WHERE id = ?", userId);
        }
        if (budgetId != null) {
            jdbc.update("DELETE FROM department_budgets WHERE id = ?", budgetId);
        }
        if (departmentId != null) {
            jdbc.update("DELETE FROM departments WHERE id = ?", departmentId);
        }
    }

    @Test
    void createEditSubmitAndReadBack() {
        Long id = service.create(session, input(item("Pen", 3, "10.50"))).id();

        PurchaseRequestResponse edited = service.update(session, id,
                input(item("Chair", 2, "200.25"), item("Lamp", 1, "99.50")));
        assertThat(edited.totalAmount()).isEqualByComparingTo("500.00");
        assertThat(edited.items()).extracting("itemName").containsExactly("Chair", "Lamp");
        assertThat(itemRows(id)).isEqualTo(2); // the old item row was deleted

        service.submit(session, id);

        PurchaseRequestResponse stored = service.get(session, id);
        assertThat(stored.status()).isEqualTo(RequestStatus.PENDING_MANAGER);
        assertThat(stored.submittedAt()).isNotNull();
        assertThat(service.history(session, id)).singleElement()
                .satisfies(entry -> assertThat(entry.actedBy().id()).isEqualTo(userId));
        assertThat(service.listOwn(session)).extracting("id").containsExactly(id);
        assertThat(committedAmount()).isEqualByComparingTo("0.00");

        assertThatThrownBy(() -> service.update(session, id, input()))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> service.submit(session, id))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(historyRows(id)).isEqualTo(1);
    }

    @Test
    void insufficientBudgetLeavesADraftWithoutHistory() {
        Long id = service.create(session, input(item("Server", 1, "1000.01"))).id();

        assertThatThrownBy(() -> service.submit(session, id)).isInstanceOf(BusinessRuleException.class);

        assertThat(status(id)).isEqualTo("DRAFT");
        assertThat(historyRows(id)).isZero();
    }

    @Test
    void ifWritingHistoryFailsTheWholeSubmissionIsRolledBack() {
        Long id = service.create(session, input(item("Pen", 1, "10.00"))).id();
        doThrow(new IllegalStateException("simulated failure")).when(history).save(any());

        assertThatThrownBy(() -> service.submit(session, id)).hasMessageContaining("simulated failure");

        assertThat(status(id)).isEqualTo("DRAFT");
        assertThat(jdbc.queryForObject("SELECT submitted_at IS NULL FROM purchase_requests WHERE id = ?",
                Boolean.class, id)).isTrue();
        assertThat(historyRows(id)).isZero();
    }

    @Test
    void simultaneousSubmissionsSucceedExactlyOnce() throws Exception {
        Long id = service.create(session, input(item("Pen", 1, "10.00"))).id();
        int attempts = 4;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(attempts);
        try {
            List<Future<?>> results = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    return service.submit(session, id);
                }));
            }
            start.countDown();

            int succeeded = 0;
            for (Future<?> result : results) {
                try {
                    result.get(30, TimeUnit.SECONDS);
                    succeeded++;
                } catch (ExecutionException e) {
                    assertThat(e.getCause()).isInstanceOf(BusinessRuleException.class);
                }
            }
            assertThat(succeeded).isEqualTo(1);
            assertThat(historyRows(id)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * An edit holds the lock while a submission arrives. The submission must wait, and then submit the
     * edited items, not the ones that existed when it started.
     */
    @Test
    void aSubmissionWaitsForAnEditAndThenSeesItsResult() throws Exception {
        Long id = service.create(session, input(item("Pen", 1, "10.00"))).id();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<PurchaseRequestResponse> submission = new TransactionTemplate(transactionManager)
                    .execute(transaction -> {
                        requests.findByIdForUpdate(id).orElseThrow();
                        Future<PurchaseRequestResponse> waiting =
                                executor.submit(() -> service.submit(session, id));
                        assertThatThrownBy(() -> waiting.get(1, TimeUnit.SECONDS))
                                .isInstanceOf(TimeoutException.class);
                        service.update(session, id, input(item("Desk", 1, "750.00")));
                        return waiting;
                    });

            PurchaseRequestResponse submitted = submission.get(30, TimeUnit.SECONDS);

            assertThat(submitted.totalAmount()).isEqualByComparingTo("750.00");
            assertThat(submitted.items()).extracting("itemName").containsExactly("Desk");
            assertThat(status(id)).isEqualTo("PENDING_MANAGER");
        } finally {
            executor.shutdownNow();
        }
    }

    private String status(Long requestId) {
        return jdbc.queryForObject("SELECT status FROM purchase_requests WHERE id = ?", String.class, requestId);
    }

    private int historyRows(Long requestId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM approval_history WHERE purchase_request_id = ?",
                Integer.class, requestId);
    }

    private int itemRows(Long requestId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM purchase_request_items WHERE purchase_request_id = ?",
                Integer.class, requestId);
    }

    private BigDecimal committedAmount() {
        return jdbc.queryForObject("SELECT committed_amount FROM department_budgets WHERE id = ?",
                BigDecimal.class, budgetId);
    }

    private static ItemInput item(String name, int quantity, String unitPrice) {
        return new ItemInput(name, quantity, new BigDecimal(unitPrice));
    }

    private static PurchaseRequestInput input(ItemInput... items) {
        return new PurchaseRequestInput("Title", "Reason", List.of(items));
    }
}
