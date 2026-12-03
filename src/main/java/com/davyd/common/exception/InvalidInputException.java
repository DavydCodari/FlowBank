package com.davyd.common.exception;

/** An expected, safe-to-display validation error in application input. */
public class InvalidInputException extends IllegalArgumentException {
    public InvalidInputException(String message) {
        super(message);
    }
}
