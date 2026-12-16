package com.procureflow.exception;

/** HTTP 409. The request is well formed but the current state does not allow it. */
public class BusinessRuleException extends RuntimeException {

    public BusinessRuleException(String message) {
        super(message);
    }
}
