package com.procureflow.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.procureflow.dto.ApprovalInput;
import com.procureflow.dto.ApprovalQueueItem;
import com.procureflow.dto.CurrentUserResponse;
import com.procureflow.dto.PurchaseRequestResponse;
import com.procureflow.dto.RejectionInput;
import com.procureflow.dto.UserSummary;
import com.procureflow.entity.Department;
import com.procureflow.entity.RequestStatus;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.exception.BusinessRuleException;
import com.procureflow.exception.ForbiddenOperationException;
import com.procureflow.exception.ReauthenticationRequiredException;
import com.procureflow.exception.ResourceNotFoundException;
import com.procureflow.repository.UserRepository;
import com.procureflow.security.ApiErrorHandler;
import com.procureflow.security.AppUserDetailsService;
import com.procureflow.security.AuthenticatedUser;
import com.procureflow.security.SecurityConfig;
import com.procureflow.service.ApprovalService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The HTTP layer of approvals: validation, status codes and security. The service is mocked. */
@WebMvcTest(ApprovalController.class)
@Import({ SecurityConfig.class, ApiErrorHandler.class, AppUserDetailsService.class })
class ApprovalApiTests {

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private ApprovalService service;
    @MockitoBean
    private UserRepository users;

    private final AuthenticatedUser manager = new AuthenticatedUser(
            new User("Test Manager", "manager@example.com", "unused", Role.MANAGER, new Department("IT")));

    @Test
    void approvingReturns200WithTheRequestAndPassesOnlyTheDecisionFields() throws Exception {
        when(service.approve(any(), eq(5L), any())).thenReturn(response(RequestStatus.PENDING_FINANCE));

        approve(5, "{\"expectedStatus\":\"PENDING_MANAGER\",\"comments\":\"ok\",\"status\":\"APPROVED\","
                + "\"approverId\":99}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_FINANCE"));

        verify(service).approve(any(), eq(5L), eq(new ApprovalInput(RequestStatus.PENDING_MANAGER, "ok")));
    }

    @Test
    void commentsAreOptional() throws Exception {
        when(service.approve(any(), eq(5L), any())).thenReturn(response(RequestStatus.APPROVED));

        approve(5, "{\"expectedStatus\":\"PENDING_FINANCE\"}").andExpect(status().isOk());
    }

    @Test
    void rejectingReturns200AndPassesTheReason() throws Exception {
        when(service.reject(any(), eq(5L), any())).thenReturn(response(RequestStatus.REJECTED));

        reject(5, "{\"expectedStatus\":\"PENDING_MANAGER\",\"reason\":\"Too expensive\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        verify(service).reject(any(), eq(5L), eq(new RejectionInput(RequestStatus.PENDING_MANAGER, "Too expensive")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"comments\":\"no stage\"}",
            "{\"expectedStatus\":null}",
            "{\"expectedStatus\":\"SOMETIMES\"}",
            "{\"expectedStatus\":123}",
            "{\"expectedStatus\":\"PENDING_MANAGER\",\"comments\":\"CTOOLONG\"}",
            "{\"expectedStatus\":",
            ""
    })
    void invalidApprovalBodiesAreRejected(String body) throws Exception {
        approve(5, body.replace("CTOOLONG", "c".repeat(1001))).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"expectedStatus\":\"PENDING_MANAGER\"}",
            "{\"expectedStatus\":\"PENDING_MANAGER\",\"reason\":null}",
            "{\"expectedStatus\":\"PENDING_MANAGER\",\"reason\":\"\"}",
            "{\"expectedStatus\":\"PENDING_MANAGER\",\"reason\":\"   \"}",
            "{\"reason\":\"No stage\"}",
            "{\"expectedStatus\":\"PENDING_MANAGER\",\"reason\":\"RTOOLONG\"}"
    })
    void aRejectionNeedsAStageAndANonBlankReasonWithinTheColumnLength(String body) throws Exception {
        reject(5, body.replace("RTOOLONG", "r".repeat(1001))).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void aBadIdIsA400() throws Exception {
        mvc.perform(post("/api/requests/abc/approve").with(user(manager)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedStatus\":\"PENDING_MANAGER\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void theQueueIsReturnedAsDtos() throws Exception {
        when(service.pending(any())).thenReturn(List.of(new ApprovalQueueItem(5L, "Chairs",
                RequestStatus.PENDING_MANAGER, new BigDecimal("300.00"), new UserSummary(1L, "IT Employee"),
                new CurrentUserResponse.DepartmentSummary(1L, "IT"), Instant.parse("2026-12-11T06:00:00Z"))));

        mvc.perform(get("/api/approvals/pending").with(user(manager)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(5))
                .andExpect(jsonPath("$[0].requester.fullName").value("IT Employee"))
                .andExpect(jsonPath("$[0].requester.email").doesNotExist())
                .andExpect(jsonPath("$[0].items").doesNotExist());
    }

    @Test
    void domainExceptionsBecomeTheAgreedStatusCodes() throws Exception {
        when(service.approve(any(), eq(1L), any())).thenThrow(new ResourceNotFoundException());
        when(service.approve(any(), eq(2L), any())).thenThrow(new ForbiddenOperationException("Not yours"));
        when(service.approve(any(), eq(3L), any())).thenThrow(new BusinessRuleException("Insufficient departmental budget"));
        when(service.approve(any(), eq(4L), any())).thenThrow(new CannotAcquireLockException("SQL detail"));

        expect(1, 404, "Purchase request not found");
        expect(2, 403, "Not yours");
        expect(3, 409, "Insufficient departmental budget");
        expect(4, 409, "This record is being changed by another operation. Please try again");
    }

    @Test
    void aChangedAccountGets401AndLosesItsSession() throws Exception {
        when(service.approve(any(), eq(5L), any())).thenThrow(new ReauthenticationRequiredException());
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/api/requests/5/approve").session(session).with(user(manager)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedStatus\":\"PENDING_MANAGER\"}"))
                .andExpect(status().isUnauthorized());

        org.assertj.core.api.Assertions.assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void everyEndpointNeedsALogin() throws Exception {
        mvc.perform(get("/api/approvals/pending")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/requests/5/approve").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/requests/5/reject").with(csrf())).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void decisionsNeedACsrfToken() throws Exception {
        String body = "{\"expectedStatus\":\"PENDING_MANAGER\",\"reason\":\"No\"}";
        mvc.perform(post("/api/requests/5/approve").with(user(manager))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/requests/5/reject").with(user(manager))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private ResultActions approve(long id, String body) throws Exception {
        return mvc.perform(post("/api/requests/" + id + "/approve").with(user(manager)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions reject(long id, String body) throws Exception {
        return mvc.perform(post("/api/requests/" + id + "/reject").with(user(manager)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void expect(long id, int status, String message) throws Exception {
        approve(id, "{\"expectedStatus\":\"PENDING_MANAGER\"}")
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.message").value(message));
    }

    private static PurchaseRequestResponse response(RequestStatus status) {
        return new PurchaseRequestResponse(5L, "Title", "Reason", status, new BigDecimal("20000.00"),
                new UserSummary(1L, "IT Employee"), new CurrentUserResponse.DepartmentSummary(1L, "IT"),
                Instant.now(), Instant.now(), Instant.now(), List.of());
    }
}
