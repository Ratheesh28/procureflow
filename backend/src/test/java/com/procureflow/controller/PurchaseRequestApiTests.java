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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.List;

import com.procureflow.dto.CurrentUserResponse;
import com.procureflow.dto.ItemInput;
import com.procureflow.dto.PurchaseRequestInput;
import com.procureflow.dto.PurchaseRequestResponse;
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
import com.procureflow.service.PurchaseRequestService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The HTTP layer: validation, status codes, error bodies and security. The service is mocked. */
@WebMvcTest(PurchaseRequestController.class)
@Import({ SecurityConfig.class, ApiErrorHandler.class, AppUserDetailsService.class })
class PurchaseRequestApiTests {

    @Autowired
    private MockMvc mvc;
    @MockitoBean
    private PurchaseRequestService service;
    @MockitoBean
    private UserRepository users;

    private final AuthenticatedUser principal = new AuthenticatedUser(
            new User("Test User", "user@example.com", "unused", Role.EMPLOYEE, new Department("IT")));

    @Test
    void creatingReturns201WithLocationAndBody() throws Exception {
        when(service.create(any(), any())).thenReturn(response());

        create(body("Title", "Reason", item("\"Pen\"", "2", "10.50")))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/requests/5"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.requester.fullName").value("Test User"))
                .andExpect(jsonPath("$.requester.email").doesNotExist());
    }

    @Test
    void fieldsTheClientMayNotChooseAreIgnored() throws Exception {
        when(service.create(any(), any())).thenReturn(response());

        create("""
                {"title":"Title","justification":"Reason","items":[],
                 "status":"APPROVED","totalAmount":1,"requesterId":999,"departmentId":999}
                """).andExpect(status().isCreated());

        // Only the editable fields reach the service.
        verify(service).create(any(), eq(new PurchaseRequestInput("Title", "Reason", List.of())));
    }

    @Test
    void decimalPricesArriveExactly() throws Exception {
        when(service.create(any(), any())).thenReturn(response());

        create(body("Title", "Reason", item("\"Pen\"", "1", "99999999999999999.99")))
                .andExpect(status().isCreated());

        verify(service).create(any(), eq(new PurchaseRequestInput("Title", "Reason",
                List.of(new ItemInput("Pen", 1, new BigDecimal("99999999999999999.99"))))));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // quantity, unit price
            "0|10", "-1|10", "null|10",
            "1|0", "1|-5", "1|null", "1|10.005", "1|100000000000000000"
    })
    void invalidQuantitiesAndPricesAreRejected(String quantityAndPrice) throws Exception {
        String[] parts = quantityAndPrice.split("\\|");

        create(body("Title", "Reason", item("\"Pen\"", parts[0], parts[1])))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = { "1.5", "\"many\"", "3000000000" })
    void aQuantityThatIsNotAWholeNumberIsRejectedNotTruncated(String quantity) throws Exception {
        create(body("Title", "Reason", item("\"Pen\"", quantity, "10")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void blankOrOverlongTextIsRejectedNamingTheField() throws Exception {
        create(body("  ", "Reason", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("title: must not be blank"));
        create(body("t".repeat(151), "Reason", "")).andExpect(status().isBadRequest());
        create(body("Title", "", "")).andExpect(status().isBadRequest());
        create(body("Title", "j".repeat(2001), "")).andExpect(status().isBadRequest());
        create(body("Title", "Reason", item("\" \"", "1", "10"))).andExpect(status().isBadRequest());
        create(body("Title", "Reason", item("\"" + "n".repeat(151) + "\"", "1", "10")))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void itemsMustBePresentNotNullAndAtMostFifty() throws Exception {
        create("{\"title\":\"Title\",\"justification\":\"Reason\"}").andExpect(status().isBadRequest());
        create(body("Title", "Reason", "null")).andExpect(status().isBadRequest());

        String fiftyOne = String.join(",", Collections.nCopies(51, item("\"Pen\"", "1", "1")));
        create(body("Title", "Reason", fiftyOne)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void updatingValidatesTheSameWay() throws Exception {
        mvc.perform(put("/api/requests/5").with(user(principal)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("Title", "Reason", item("\"Pen\"", "0", "10"))))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void malformedJsonAndBadIdsGive400WithoutInternalDetails() throws Exception {
        create("{\"title\":")
                .andExpect(status().isBadRequest())
                .andExpect(content().json("""
                        {"status":400,"message":"Malformed JSON or a value of the wrong type"}"""));
        mvc.perform(get("/api/requests/abc").with(user(principal)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for id"));
    }

    @Test
    void domainExceptionsBecomeTheRightStatusCodes() throws Exception {
        when(service.get(any(), eq(1L))).thenThrow(new ResourceNotFoundException());
        when(service.get(any(), eq(2L))).thenThrow(new ForbiddenOperationException("Not yours"));
        when(service.get(any(), eq(3L))).thenThrow(new BusinessRuleException("Insufficient departmental budget"));
        when(service.get(any(), eq(4L))).thenThrow(new CannotAcquireLockException("SQL detail"));
        when(service.get(any(), eq(6L))).thenThrow(new DataIntegrityViolationException("SQL detail"));

        expectError(1, 404, "Purchase request not found");
        expectError(2, 403, "Not yours");
        expectError(3, 409, "Insufficient departmental budget");
        expectError(4, 409, "This record is being changed by another operation. Please try again");
        expectError(6, 409, "The change conflicts with existing data");
    }

    @Test
    void aChangedAccountGets401AndLosesItsSession() throws Exception {
        when(service.listOwn(any())).thenThrow(new ReauthenticationRequiredException());
        MockHttpSession session = new MockHttpSession();

        mvc.perform(get("/api/requests").session(session).with(user(principal)))
                .andExpect(status().isUnauthorized());

        org.assertj.core.api.Assertions.assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void everyEndpointRequiresLogin() throws Exception {
        mvc.perform(get("/api/requests")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/requests/1")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/requests/1/history")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/requests").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/requests/1").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/requests/1/submit").with(csrf())).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void everyChangeRequiresACsrfToken() throws Exception {
        String body = body("Title", "Reason", "");

        mvc.perform(post("/api/requests").with(user(principal))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(put("/api/requests/1").with(user(principal))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/requests/1/submit").with(user(principal))).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private ResultActions create(String json) throws Exception {
        return mvc.perform(post("/api/requests").with(user(principal)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private void expectError(long id, int status, String message) throws Exception {
        mvc.perform(get("/api/requests/" + id).with(user(principal)))
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.message").value(message));
    }

    private static String body(String title, String justification, String items) {
        return "{\"title\":\"%s\",\"justification\":\"%s\",\"items\":[%s]}"
                .formatted(title, justification, items);
    }

    private static String item(String nameJson, String quantityJson, String priceJson) {
        return "{\"itemName\":%s,\"quantity\":%s,\"unitPrice\":%s}".formatted(nameJson, quantityJson, priceJson);
    }

    private static PurchaseRequestResponse response() {
        return new PurchaseRequestResponse(5L, "Title", "Reason", RequestStatus.DRAFT, new BigDecimal("0.00"),
                new UserSummary(1L, "Test User"), new CurrentUserResponse.DepartmentSummary(1L, "IT"),
                Instant.now(), Instant.now(), null, List.of());
    }
}
