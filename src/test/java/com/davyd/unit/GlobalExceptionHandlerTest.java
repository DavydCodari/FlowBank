package com.davyd.unit;

import com.davyd.common.exception.GlobalExceptionHandler;
import com.davyd.common.exception.InvalidInputException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void distinguishesExpectedValidationFromUnexpectedJavaExceptions() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new ExceptionTestController())
                .setControllerAdvice(handler).build();

        mvc.perform(get("/expected"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Amount must be positive"));
        for (String endpoint : java.util.List.of("/argument", "/state")) {
            mvc.perform(get(endpoint))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.message").value("An unexpected error occurred"));
        }
    }

    @RestController
    static class ExceptionTestController {
        @GetMapping("/expected")
        void expected() { throw new InvalidInputException("Amount must be positive"); }

        @GetMapping("/argument")
        void argument() { throw new IllegalArgumentException("secret internal argument"); }

        @GetMapping("/state")
        void state() { throw new IllegalStateException("secret internal state"); }
    }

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
