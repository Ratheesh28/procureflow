package com.procureflow.config;

import java.math.BigDecimal;

import com.procureflow.entity.Department;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.repository.DepartmentBudgetRepository;
import com.procureflow.repository.DepartmentRepository;
import com.procureflow.repository.UserRepository;
import com.procureflow.security.LengthLimitedBCryptPasswordEncoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates demo departments, budgets and users for LOCAL DEVELOPMENT. All demo users share one
 * password, so these accounts must never exist on a deployed system.
 *
 * <p>Only runs when procureflow.seed.enabled=true and the prod profile is not active. It only adds
 * what is missing and never changes existing rows.
 */
@Component
@Profile("!prod")
@ConditionalOnProperty(name = "procureflow.seed.enabled", havingValue = "true")
public class DevDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevDataSeeder.class);
    private static final int MIN_PASSWORD_LENGTH = 12;
    private static final String EMAIL_DOMAIN = "@procureflow.example";

    private final DepartmentRepository departments;
    private final DepartmentBudgetRepository budgets;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final String password;

    public DevDataSeeder(DepartmentRepository departments, DepartmentBudgetRepository budgets,
            UserRepository users, PasswordEncoder passwordEncoder,
            @Value("${procureflow.seed.password:}") String password) {
        this.departments = departments;
        this.budgets = budgets;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        requireUsablePassword();

        Department it = departmentWithBudget("IT", new BigDecimal("500000.00"));
        Department hr = departmentWithBudget("HR", new BigDecimal("200000.00"));

        createUserIfMissing("IT Employee", "employee.it", Role.EMPLOYEE, it);
        // Two IT managers, so that one can later approve the other's requests.
        createUserIfMissing("IT Manager One", "manager1.it", Role.MANAGER, it);
        createUserIfMissing("IT Manager Two", "manager2.it", Role.MANAGER, it);
        createUserIfMissing("HR Employee", "employee.hr", Role.EMPLOYEE, hr);
        createUserIfMissing("HR Manager", "manager.hr", Role.MANAGER, hr);
        createUserIfMissing("Finance Officer", "finance", Role.FINANCE, hr);
        // A second HR manager and a second Finance user, so that nobody has to approve their own request:
        // manager2.hr can approve manager.hr's and finance's requests, finance2 can give Finance approval
        // to finance's.
        createUserIfMissing("HR Manager Two", "manager2.hr", Role.MANAGER, hr);
        createUserIfMissing("Finance Officer Two", "finance2", Role.FINANCE, hr);

        log.info("Development demo data is in place");
    }

    /** The message never includes the password itself. */
    private void requireUsablePassword() {
        if (password.isBlank() || password.length() < MIN_PASSWORD_LENGTH
                || LengthLimitedBCryptPasswordEncoder.isTooLong(password)) {
            throw new IllegalStateException("Demo data is enabled, so SEED_PASSWORD must be set to at least "
                    + MIN_PASSWORD_LENGTH + " characters and at most "
                    + LengthLimitedBCryptPasswordEncoder.MAX_PASSWORD_BYTES + " bytes");
        }
    }

    private Department departmentWithBudget(String name, BigDecimal allocation) {
        Department department = departments.findByName(name)
                .orElseGet(() -> departments.save(new Department(name)));
        if (budgets.findByDepartmentId(department.getId()).isEmpty()) {
            budgets.save(new DepartmentBudget(department, allocation));
        }
        return department;
    }

    private void createUserIfMissing(String fullName, String emailName, Role role, Department department) {
        String email = emailName + EMAIL_DOMAIN;
        if (!users.existsByEmail(email)) {
            users.save(new User(fullName, email, passwordEncoder.encode(password), role, department));
        }
    }
}
