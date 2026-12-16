package com.procureflow.dto;

/** The CSRF token and the name of the request header it must be sent back in. */
public record CsrfResponse(String headerName, String token) {
}
