package com.davyd.common.util;

import org.hibernate.exception.ConstraintViolationException;
import com.davyd.common.exception.InvalidInputException;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.regex.Pattern;

public final class Validation {

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$");

    private Validation() {
    }

    public static <T> T validateNotNull(T value, String fieldName) {
        if (value == null) {
            throw new InvalidInputException(fieldName + " cannot be null");
        }
        return value;
    }

    public static <T> T validateNull(T value, String fieldName) {
        if (value != null) {
            throw new InvalidInputException(fieldName + " must be null");
        }
        return value;
    }

    public static String validateNotBlank(String value, String fieldName) {
        validateNotNull(value, fieldName);

        if (value.isBlank()) {
            throw new InvalidInputException(fieldName + " cannot be blank");
        }

        return value;
    }

    public static String validateEmail(String email) {
        validateNotBlank(email, "Email");

        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new InvalidInputException("Invalid email format");
        }

        return email;
    }

    public static BigDecimal validateMoney(BigDecimal amount){
        if (amount == null) {
            throw new InvalidInputException("Amount cannot be null");
        }

        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidInputException("Amount must be positive");
        }

        if (amount.scale() > 2) {
            throw new InvalidInputException(
                    "Amount cannot have more than 2 decimal places"
            );
        }

        int integerDigits = amount.precision() - amount.scale();

        if (integerDigits > 17) {
            throw new InvalidInputException(
                    "Amount exceeds the supported precision"
            );
        }

        return amount;
    }

    public static String validateIdempotencyKey(String idempotencyKey){
        validateNotBlank(idempotencyKey, "Idempotency key");

        if (idempotencyKey.length() > 100){
            throw new InvalidInputException("Idempotency key cannot exceed 100 characters");
        }

        return idempotencyKey;
    }

    public static boolean isConstraintViolation(
            DataIntegrityViolationException exception,
            String constraintName
    ) {
        Throwable cause = exception;

        while (cause != null) {
            if (cause instanceof ConstraintViolationException cve
                    && constraintName.equals(cve.getConstraintName())) {
                return true;
            }

            cause = cause.getCause();
        }

        return false;
    }
}
