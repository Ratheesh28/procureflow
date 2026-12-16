package com.procureflow.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import com.procureflow.entity.Department;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.repository.DepartmentBudgetRepository;
import com.procureflow.repository.DepartmentRepository;
import com.procureflow.repository.UserRepository;
import com.procureflow.security.LengthLimitedBCryptPasswordEncoder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Uses mocked repositories, so nothing is written to any database. */
class DevDataSeederTests {

    private final DepartmentRepository departments = mock(DepartmentRepository.class);
    private final DepartmentBudgetRepository budgets = mock(DepartmentBudgetRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = new LengthLimitedBCryptPasswordEncoder();

    @Test
    void createsMissingDataWithHashedPasswords() {
        String password = "test-" + UUID.randomUUID();
        when(departments.save(any())).thenAnswer(call -> call.getArgument(0));

        seeder(password).run(null);

        verify(departments, times(2)).save(any());
        verify(budgets, times(2)).save(any());
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users, times(8)).save(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(user -> {
            assertThat(user.getPasswordHash()).isNotEqualTo(password);
            assertThat(encoder.matches(password, user.getPasswordHash())).isTrue();
        });
        // The exact accounts, their roles and their departments (not just the counts).
        assertThat(saved.getAllValues())
                .extracting(User::getEmail, User::getRole, user -> user.getDepartment().getName())
                .containsExactlyInAnyOrder(
                        tuple("employee.it@procureflow.example", Role.EMPLOYEE, "IT"),
                        tuple("manager1.it@procureflow.example", Role.MANAGER, "IT"),
                        tuple("manager2.it@procureflow.example", Role.MANAGER, "IT"),
                        tuple("employee.hr@procureflow.example", Role.EMPLOYEE, "HR"),
                        tuple("manager.hr@procureflow.example", Role.MANAGER, "HR"),
                        tuple("finance@procureflow.example", Role.FINANCE, "HR"),
                        tuple("manager2.hr@procureflow.example", Role.MANAGER, "HR"),
                        tuple("finance2@procureflow.example", Role.FINANCE, "HR"));
        assertThat(saved.getAllValues()).filteredOn(user -> user.getRole() == Role.EMPLOYEE).hasSize(2);
        assertThat(saved.getAllValues()).filteredOn(user -> user.getRole() == Role.MANAGER).hasSize(4);
        assertThat(saved.getAllValues()).filteredOn(user -> user.getRole() == Role.FINANCE).hasSize(2);
    }

    @Test
    void addsOnlyTheNewAccountsWhenTheOldOnesAlreadyExist() {
        when(departments.save(any())).thenAnswer(call -> call.getArgument(0));
        when(users.existsByEmail(anyString())).thenAnswer(call -> {
            String email = call.getArgument(0);
            return !email.equals("manager2.hr@procureflow.example") && !email.equals("finance2@procureflow.example");
        });

        seeder("test-" + UUID.randomUUID()).run(null);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users, times(2)).save(saved.capture());
        assertThat(saved.getAllValues())
                .extracting(User::getEmail, User::getRole, user -> user.getDepartment().getName())
                .containsExactlyInAnyOrder(
                        tuple("manager2.hr@procureflow.example", Role.MANAGER, "HR"),
                        tuple("finance2@procureflow.example", Role.FINANCE, "HR"));
    }

    @Test
    void leavesExistingDataAlone() {
        Department existing = new Department("Existing");
        when(departments.findByName(anyString())).thenReturn(Optional.of(existing));
        when(budgets.findByDepartmentId(any()))
                .thenReturn(Optional.of(mock(DepartmentBudget.class)));
        when(users.existsByEmail(anyString())).thenReturn(true);

        seeder("test-" + UUID.randomUUID()).run(null);

        verify(departments, never()).save(any());
        verify(budgets, never()).save(any());
        verify(users, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "            ", "too-short",
            // 40 two-byte characters: long enough, but 80 bytes
            "éééééééééééééééééééééééééééééééééééééééé" })
    void refusesAnUnusablePasswordBeforeTouchingTheDatabase(String password) {
        assertThatThrownBy(() -> seeder(password).run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SEED_PASSWORD");

        verifyNoInteractions(departments, budgets, users);
    }

    @Test
    void isOnlyRegisteredWhenEnabledAndNotInProduction() {
        ApplicationContextRunner context = new ApplicationContextRunner()
                .withBean(DepartmentRepository.class, () -> departments)
                .withBean(DepartmentBudgetRepository.class, () -> budgets)
                .withBean(UserRepository.class, () -> users)
                .withBean(PasswordEncoder.class, () -> encoder)
                .withUserConfiguration(DevDataSeeder.class);

        context.run(app -> assertThat(app).doesNotHaveBean(DevDataSeeder.class));
        context.withPropertyValues("procureflow.seed.enabled=false")
                .run(app -> assertThat(app).doesNotHaveBean(DevDataSeeder.class));
        context.withPropertyValues("procureflow.seed.enabled=true")
                .run(app -> assertThat(app).hasSingleBean(DevDataSeeder.class));
        context.withPropertyValues("procureflow.seed.enabled=true", "spring.profiles.active=prod")
                .run(app -> assertThat(app).doesNotHaveBean(DevDataSeeder.class));
    }

    private DevDataSeeder seeder(String password) {
        return new DevDataSeeder(departments, budgets, users, encoder, password);
    }
}
