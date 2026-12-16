package com.procureflow.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.procureflow.dto.AllocationInput;
import com.procureflow.dto.BudgetAdjustmentResponse;
import com.procureflow.dto.BudgetResponse;
import com.procureflow.dto.UserSummary;
import com.procureflow.entity.Department;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.exception.BusinessRuleException;
import com.procureflow.exception.ResourceNotFoundException;
import com.procureflow.repository.UserRepository;
import com.procureflow.security.ApiErrorHandler;
import com.procureflow.security.AppUserDetailsService;
import com.procureflow.security.AuthenticatedUser;
import com.procureflow.security.SecurityConfig;
import com.procureflow.service.BudgetService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The HTTP layer of budgets: validation, status codes and security. The service is mocked. */
@WebMvcTest(BudgetController.class)
@Import({ SecurityConfig.class, ApiErrorHandler.class, AppUserDetailsService.class })
class BudgetApiTests {

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private BudgetService service;
    @MockitoBean
    private UserRepository users;

    private final AuthenticatedUser finance = new AuthenticatedUser(
            new User("Test Finance", "finance@example.com", "unused", Role.FINANCE, new Department("HR")));

    @Test
    void budgetsAreReturnedWithTheAvailableAmount() throws Exception {
        when(service.list(any())).thenReturn(List.of(budget()));
        when(service.get(any(), eq(1L))).thenReturn(budget());

        mvc.perform(get("/api/budgets").with(user(finance)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].departmentName").value("IT"))
                .andExpect(jsonPath("$[0].availableAmount").value(400.00));
        mvc.perform(get("/api/budgets/1").with(user(finance)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.committedAmount").value(600.00));
    }

    @Test
    void historyIsReturnedAsDtos() throws Exception {
        when(service.history(any(), eq(1L))).thenReturn(List.of(new BudgetAdjustmentResponse(9L,
                new BigDecimal("900.00"), new BigDecimal("1000.00"), "Top-up", new UserSummary(3L, "Finance Officer"),
                Instant.parse("2026-12-11T06:00:00Z"))));

        mvc.perform(get("/api/budgets/1/history").with(user(finance)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].reason").value("Top-up"))
                .andExpect(jsonPath("$[0].actedBy.email").doesNotExist());
    }

    @Test
    void changingTheAllocationPassesExactDecimals() throws Exception {
        when(service.adjustAllocation(any(), eq(1L), any())).thenReturn(budget());

        adjust(1, "{\"allocatedAmount\":99999999999999999.99,\"reason\":\"Max\"}").andExpect(status().isOk());
        adjust(1, "{\"allocatedAmount\":0,\"reason\":\"Zero\"}").andExpect(status().isOk());

        verify(service).adjustAllocation(any(), eq(1L),
                eq(new AllocationInput(new BigDecimal("99999999999999999.99"), "Max")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"allocatedAmount\":-0.01,\"reason\":\"x\"}",
            "{\"allocatedAmount\":10.005,\"reason\":\"x\"}",
            "{\"allocatedAmount\":100000000000000000,\"reason\":\"x\"}",
            "{\"allocatedAmount\":1e30,\"reason\":\"x\"}",
            "{\"allocatedAmount\":\"lots\",\"reason\":\"x\"}",
            "{\"allocatedAmount\":null,\"reason\":\"x\"}",
            "{\"reason\":\"x\"}",
            "{\"allocatedAmount\":10.00}",
            "{\"allocatedAmount\":10.00,\"reason\":\"\"}",
            "{\"allocatedAmount\":10.00,\"reason\":\"   \"}",
            "{\"allocatedAmount\":10.00,\"reason\":\"RTOOLONG\"}",
            "{\"allocatedAmount\":"
    })
    void invalidAllocationsAreRejected(String body) throws Exception {
        adjust(1, body.replace("RTOOLONG", "r".repeat(501))).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void domainExceptionsBecomeTheAgreedStatusCodes() throws Exception {
        when(service.adjustAllocation(any(), eq(1L), any())).thenThrow(new ResourceNotFoundException("Budget not found"));
        when(service.adjustAllocation(any(), eq(2L), any()))
                .thenThrow(new BusinessRuleException("The allocation cannot be below the amount already committed"));

        adjust(1, "{\"allocatedAmount\":10.00,\"reason\":\"x\"}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("Budget not found"));
        adjust(2, "{\"allocatedAmount\":10.00,\"reason\":\"x\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The allocation cannot be below the amount already committed"));
    }

    @Test
    void everyEndpointNeedsALoginAndChangesNeedCsrf() throws Exception {
        mvc.perform(get("/api/budgets")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/budgets/1")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/budgets/1/history")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/budgets/1/allocation").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/budgets/1/allocation").with(user(finance))
                .contentType(MediaType.APPLICATION_JSON).content("{\"allocatedAmount\":10.00,\"reason\":\"x\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private ResultActions adjust(long departmentId, String body) throws Exception {
        return mvc.perform(put("/api/budgets/" + departmentId + "/allocation").with(user(finance)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static BudgetResponse budget() {
        return new BudgetResponse(1L, "IT", new BigDecimal("1000.00"), new BigDecimal("600.00"),
                new BigDecimal("400.00"));
    }
}
