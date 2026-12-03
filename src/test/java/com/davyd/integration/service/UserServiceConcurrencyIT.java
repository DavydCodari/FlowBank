package com.davyd.integration.service;

import com.davyd.bankaccount.dto.response.BankAccountResponse;
import com.davyd.user.dto.response.UserResponse;
import com.davyd.user.exception.EmailAlreadyExistsException;
import com.davyd.user.exception.UserDeletionNotAllowedException;
import com.davyd.bankaccount.BankAccount;
import com.davyd.user.User;
import com.davyd.bankaccount.BankAccountRepository;
import com.davyd.user.UserRepository;
import com.davyd.bankaccount.BankAccountService;
import com.davyd.user.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

import static com.davyd.support.ConcurrencyTestUtils.awaitOrThrow;

public class UserServiceConcurrencyIT extends BaseServiceIT {
    @Autowired
    private UserService userService;

    @Autowired
    private BankAccountService bankAccountService;

    @MockitoSpyBean
    private UserRepository userRepository;

    @MockitoSpyBean
    private BankAccountRepository bankAccountRepository;

    @Test
    void shouldThrowWhenCreatingConcurrentUserWithSameEmailIgnoringCase() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);

        CyclicBarrier barrier = new CyclicBarrier(2);

        String userName = "Davyd";
        String userEmail = "Davyd@gmail.com";

        doAnswer(invocation -> {
            // Force both requests past the preliminary uniqueness check
            // so the database constraint resolves the race
            barrier.await(10, TimeUnit.SECONDS);
            return false;
        }).when(userRepository).existsByEmail(anyString());

        try {
            Future<UserResponse> f1 = executor.submit(() -> userService.createUser(userName, userEmail));

            Future<UserResponse> f2 = executor.submit(() -> userService.createUser(userName, "davyd@GMAIL.com"));

            int successful = 0;
            int failed = 0;

            for (Future<UserResponse> future : List.of(f1, f2)) {
                try {
                    future.get(20, TimeUnit.SECONDS);
                    successful++;
                } catch (ExecutionException e) {
                    assertInstanceOf(
                            EmailAlreadyExistsException.class,
                            e.getCause()
                    );
                    failed++;
                }
            }

            assertEquals(1, successful);
            assertEquals(1, failed);

            verify(userRepository, times(2))
                    .existsByEmail(anyString());

            verify(userRepository, times(2))
                    .saveAndFlush(any(User.class));

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldThrowWhenDeletingConcurrentUserWithCreatedBankAccount() throws Exception{
        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch accountCheckReached  = new CountDownLatch(1);
        CountDownLatch accountCreationShouldBegin = new CountDownLatch(1);

        Long userId = userService.createUser("Davyd", "davyd@gmail.com").id();

        doAnswer(invocation -> {
            // Force both requests past the preliminary uniqueness check
            // so the database constraint resolves the race
            accountCreationShouldBegin.countDown();
            awaitOrThrow(accountCheckReached, "Bank account creation timed out");
            return false;
        }).when(bankAccountRepository).existsByOwnerId(userId);

        try {
            Future<?> f1 = executor.submit(() -> {
                userService.deleteUser(userId);
                return null;
            });

            Future<BankAccountResponse> f2 = executor.submit(()-> {
                awaitOrThrow(accountCreationShouldBegin, "User deletion timed out");
                BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userId);
                accountCheckReached.countDown();
                return bankAccountResponse;
            });

            int successful = 0;
            int failed = 0;

            for (Future<?> future: List.of(f1, f2)){
                try{
                    future.get(20, TimeUnit.SECONDS);
                    successful++;
                } catch (ExecutionException e){
                    assertInstanceOf(
                            UserDeletionNotAllowedException.class,
                            e.getCause()
                    );
                    failed++;
                }
            }

            assertEquals(1, successful);
            assertEquals(1, failed);

            verify(userRepository, times(1))
                    .delete(any(User.class));

            verify(bankAccountRepository, times(1))
                    .saveAndFlush(any(BankAccount.class));

        } finally {
            executor.shutdownNow();
        }
    }
}
