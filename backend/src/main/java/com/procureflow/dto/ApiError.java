package com.procureflow.dto;

/** The body of an error response. */
public record ApiError(int status, String message) {
}
