package com.davyd.unit;

import com.davyd.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import static org.junit.jupiter.api.Assertions.*;

class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void databaseAndLockErrorsDoNotExposeInternalDetails() {
        String sensitiveDetails = "secret SQL and database details";
        var integrity = handler.handleDataIntegrityViolation(new DataIntegrityViolationException(sensitiveDetails));
        var pessimistic = handler.handlePessimisticLock(new PessimisticLockingFailureException(sensitiveDetails));
        var optimistic = handler.handleOptimisticLock(new ObjectOptimisticLockingFailureException(sensitiveDetails, null));

        for (var response : java.util.List.of(integrity, pessimistic, optimistic)) {
            assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
            assertNotNull(response.getBody());
            assertFalse(response.getBody().message().contains(sensitiveDetails));
        }
    }
}
