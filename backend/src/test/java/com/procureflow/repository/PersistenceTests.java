package com.procureflow.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import com.procureflow.entity.ApprovalHistory;
import com.procureflow.entity.BudgetAdjustment;
import com.procureflow.entity.Department;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.PurchaseRequest;
import com.procureflow.entity.RequestStatus;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.entity.WorkflowAction;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;

/**
 * Runs against a separate MySQL test database, configured with TEST_DB_URL, TEST_DB_USERNAME and
 * TEST_DB_PASSWORD. Skipped when TEST_DB_URL is not set. Every test is rolled back.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = ".+")
@DataJpaTest(properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "spring.datasource.username=${TEST_DB_USERNAME}",
        "spring.datasource.password=${TEST_DB_PASSWORD}"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class PersistenceTests {

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private DepartmentRepository departments;
    @Autowired
    private UserRepository users;
    @Autowired
    private DepartmentBudgetRepository budgets;
    @Autowired
    private PurchaseRequestRepository requests;
    @Autowired
    private PurchaseRequestItemRepository items;
    @Autowired
    private ApprovalHistoryRepository approvalHistory;
    @Autowired
    private BudgetAdjustmentRepository budgetAdjustments;

    private Department department;
    private User user;

    @BeforeEach
    void setUp() {
        // Safety net: never write test data into the real database.
        Object database = entityManager.createNativeQuery("SELECT DATABASE()").getSingleResult();
        assertThat(database.toString()).endsWith("_test");

        department = departments.saveAndFlush(new Department("Persistence Test Department"));
        user = users.saveAndFlush(new User("Test User", "test.user@example.com", "not-a-real-hash",
                Role.EMPLOYEE, department));
    }

    @Test
    void savesAndReloadsPurchaseRequestWithItems() {
        PurchaseRequest request = new PurchaseRequest("Laptop stands", "For the new joiners", user, department);
        request.addItem("Stand", 3, new BigDecimal("1250.50"));
        request.addItem("Cable – USB-C ₹", 1, new BigDecimal("499.00"));
        request.setTotalAmount(new BigDecimal("4250.50"));
        Long id = requests.saveAndFlush(request).getId();
        entityManager.clear();

        PurchaseRequest saved = requests.findById(id).orElseThrow();

        assertThat(saved.getStatus()).isEqualTo(RequestStatus.DRAFT);
        assertThat(saved.getTotalAmount()).isEqualByComparingTo("4250.50");
        assertThat(saved.getCreatedAt()).isEqualTo(request.getCreatedAt());
        assertThat(saved.getSubmittedAt()).isNull();
        assertThat(saved.getItems()).hasSize(2);
        assertThat(items.findByPurchaseRequestId(id)).hasSize(2);
        assertThat(requests.findByRequesterIdOrderByCreatedAtDesc(user.getId())).hasSize(1);
        assertThat(requests.findByDepartmentIdAndStatus(department.getId(), RequestStatus.DRAFT)).hasSize(1);
        assertThat(requests.findByStatus(RequestStatus.DRAFT)).extracting(PurchaseRequest::getId).contains(id);
    }

    @Test
    void removingAnItemDeletesIt() {
        PurchaseRequest request = new PurchaseRequest("Chairs", "Replacement", user, department);
        request.addItem("Chair", 1, new BigDecimal("3000.00"));
        requests.saveAndFlush(request);

        request.removeItem(request.getItems().get(0));
        requests.flush();

        assertThat(items.findByPurchaseRequestId(request.getId())).isEmpty();
    }

    @Test
    void findsUsersAndDepartments() {
        assertThat(users.findByEmail("test.user@example.com")).contains(user);
        assertThat(users.existsByEmail("nobody@example.com")).isFalse();
        assertThat(departments.findByName("Persistence Test Department")).contains(department);
    }

    @Test
    void savesBudgetAndHistoryRecords() {
        DepartmentBudget budget = budgets.saveAndFlush(
                new DepartmentBudget(department, new BigDecimal("50000.00")));
        PurchaseRequest request = requests.saveAndFlush(
                new PurchaseRequest("Monitor", "Second screen", user, department));
        approvalHistory.saveAndFlush(new ApprovalHistory(request, user, WorkflowAction.SUBMIT,
                RequestStatus.DRAFT, RequestStatus.PENDING_MANAGER, null));
        budgetAdjustments.saveAndFlush(new BudgetAdjustment(budget, user,
                new BigDecimal("50000.00"), new BigDecimal("60000.00"), "Annual revision"));
        entityManager.clear();

        assertThat(budgets.findByDepartmentId(department.getId()))
                .hasValueSatisfying(found -> assertThat(found.getCommittedAmount()).isEqualByComparingTo("0"));
        assertThat(approvalHistory.findByPurchaseRequestIdOrderByActedAtAsc(request.getId()))
                .singleElement()
                .satisfies(entry -> assertThat(entry.getResultingStatus())
                        .isEqualTo(RequestStatus.PENDING_MANAGER));
        assertThat(budgetAdjustments.findByDepartmentBudgetIdOrderByAdjustedAtDesc(budget.getId()))
                .singleElement()
                .satisfies(entry -> assertThat(entry.getNewAllocatedAmount()).isEqualByComparingTo("60000"));
    }

    @Test
    void rejectsDuplicateEmail() {
        User duplicate = new User("Other", "test.user@example.com", "not-a-real-hash", Role.MANAGER, department);

        assertThatThrownBy(() -> users.saveAndFlush(duplicate)).hasStackTraceContaining("uk_users_email");
    }

    @Test
    void rejectsSecondBudgetForADepartment() {
        budgets.saveAndFlush(new DepartmentBudget(department, BigDecimal.TEN));

        assertThatThrownBy(() -> budgets.saveAndFlush(new DepartmentBudget(department, BigDecimal.TEN)))
                .hasStackTraceContaining("uk_department_budgets_department");
    }

    @Test
    void rejectsCommittedAmountAboveAllocation() {
        DepartmentBudget budget = new DepartmentBudget(department, new BigDecimal("100.00"));
        budget.setCommittedAmount(new BigDecimal("100.01"));

        assertThatThrownBy(() -> budgets.saveAndFlush(budget))
                .hasStackTraceContaining("chk_budget_not_overcommitted");
    }

    @Test
    void rejectsZeroQuantity() {
        PurchaseRequest request = new PurchaseRequest("Pens", "Stationery", user, department);
        request.addItem("Pen", 0, BigDecimal.TEN);

        assertThatThrownBy(() -> requests.saveAndFlush(request)).hasStackTraceContaining("chk_items_quantity");
    }

    @Test
    void rejectsRejectionWithoutReason() {
        PurchaseRequest request = requests.saveAndFlush(
                new PurchaseRequest("Desk", "Standing desk", user, department));
        ApprovalHistory rejection = new ApprovalHistory(request, user, WorkflowAction.REJECT,
                RequestStatus.PENDING_MANAGER, RequestStatus.REJECTED, "   ");

        assertThatThrownBy(() -> approvalHistory.saveAndFlush(rejection))
                .hasStackTraceContaining("chk_approval_history_rejection_reason");
    }
}
