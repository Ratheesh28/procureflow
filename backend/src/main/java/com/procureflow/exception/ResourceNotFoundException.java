package com.procureflow.exception;

/**
 * HTTP 404. Used both when a record does not exist and when the user may not see it, so the two cannot
 * be told apart.
 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException() {
        super("Purchase request not found");
    }

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
