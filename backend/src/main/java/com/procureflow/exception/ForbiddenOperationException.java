package com.procureflow.exception;

/** HTTP 403. The user may see the record but may not do this to it. */
public class ForbiddenOperationException extends RuntimeException {

    public ForbiddenOperationException(String message) {
        super(message);
    }
}
