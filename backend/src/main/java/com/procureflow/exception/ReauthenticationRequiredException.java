package com.procureflow.exception;

/** HTTP 401. The account changed since login, so the session can no longer be trusted. */
public class ReauthenticationRequiredException extends RuntimeException {

    public ReauthenticationRequiredException() {
        super("Your account has changed. Please sign in again");
    }
}
