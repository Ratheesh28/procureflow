package com.procureflow.exception;

/** HTTP 400. For input rules that annotations on a DTO cannot express. */
public class InvalidInputException extends RuntimeException {

    public InvalidInputException(String message) {
        super(message);
    }
}
