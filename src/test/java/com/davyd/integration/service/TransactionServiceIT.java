package com.davyd.integration.service;

import com.davyd.bankaccount.exception.BankAccountNotFoundException;
import com.davyd.bankaccount.exception.DailyTransferLimitExceededException;
import com.davyd.bankaccount.exception.InvalidAccountStatusException;
import com.davyd.bankaccount.exception.MaximumBalanceExceededException;
import com.davyd.transaction.dto.TransactionDirection;
import com.davyd.transaction.dto.TransactionSortingMethod;
import com.davyd.bankaccount.dto.response.BankAccountResponse;
import com.davyd.transaction.dto.response.TransactionResponse;
import com.davyd.transaction.exception.IdempotencyKeyConflictException;
import com.davyd.transaction.exception.InsufficientFundsException;
import com.davyd.transaction.exception.TransactionNotFoundException;
import com.davyd.user.dto.response.UserResponse;
import com.davyd.transaction.TransactionType;
import com.davyd.transaction.Transaction;
import com.davyd.transaction.TransactionRepository;
import com.davyd.bankaccount.BankAccountRepository;
import com.davyd.bankaccount.BankAccountService;
import com.davyd.transaction.TransactionService;
import com.davyd.user.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

public class TransactionServiceIT extends BaseServiceIT {
    @Autowired
    private UserService userService;

    @Autowired
    private BankAccountService bankAccountService;

    @Autowired
    private TransactionService transactionService;

    @Autowired private TransactionRepository transactionRepository;
    @Autowired private BankAccountRepository bankAccountRepository;


    @Test
    void shouldDepositToAccount(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        TransactionResponse transactionResponse =
                transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("100.00"), "key");

        assertNotNull(transactionResponse.id());
        assertNull(transactionResponse.fromAccountId());
        assertEquals(TransactionType.DEPOSIT, transactionResponse.type());
        assertEquals(bankAccountResponse.id(), transactionResponse.toAccountId());
        assertEquals(new BigDecimal("100.00"), transactionResponse.amount());

        BankAccountResponse resultAccount = bankAccountService.getAccount(bankAccountResponse.ownerId(), bankAccountResponse.id());

        assertEquals(transactionResponse.amount(), resultAccount.balance());
    }

    @Test
    void shouldRollbackDepositAndTransferWhenDestinationBalanceWouldOverflow() {
        UserResponse user = userService.createUser("Davyd", "davyd@gmail.com");
        BankAccountResponse from = bankAccountService.createAccount(user.id());
        BankAccountResponse to = bankAccountService.createAccount(user.id());
        BigDecimal maximum = new BigDecimal("99999999999999999.99");
        transactionService.deposit(user.id(), from.id(), new BigDecimal("1.00"), "source-funds");
        transactionService.deposit(user.id(), to.id(), maximum, "maximum-balance");

        assertThrows(MaximumBalanceExceededException.class,
                () -> transactionService.deposit(user.id(), to.id(), new BigDecimal("0.01"), "overflow-deposit"));
        assertThrows(MaximumBalanceExceededException.class,
                () -> transactionService.transfer(user.id(), from.id(), to.id(), new BigDecimal("0.01"), "overflow-transfer"));

        assertEquals(new BigDecimal("1.00"), bankAccountService.getAccount(user.id(), from.id()).balance());
        assertEquals(maximum, bankAccountService.getAccount(user.id(), to.id()).balance());
        assertEquals(2, transactionRepository.count());
        assertTrue(transactionRepository.findByIdempotencyKey("overflow-deposit").isEmpty());
        assertTrue(transactionRepository.findByIdempotencyKey("overflow-transfer").isEmpty());
    }

    @Test
    void shouldWithdrawFromAccount(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("100.00"), "key");

        TransactionResponse transactionResponse =
                transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("60.00"), "key2");

        BankAccountResponse resultAccount = bankAccountService.getAccount(bankAccountResponse.ownerId(), bankAccountResponse.id());

        assertEquals(TransactionType.WITHDRAWAL, transactionResponse.type());
        assertEquals(new BigDecimal("40.00"), resultAccount.balance());
    }

    @Test
    void shouldNotWithdrawWhenNotEnoughMoney(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        assertThrows(InsufficientFundsException.class, () ->
                transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("100.00"), "key"));
    }

    @Test
    void shouldThrowWhenWithdrawalAccountNotExist(){
        assertThrows(BankAccountNotFoundException.class, () ->
                transactionService.withdraw(1L, 1L, new BigDecimal("45.50") , "key"));
    }

    @Test
    void shouldThrowWhenDepositAccountNotExist(){
        assertThrows(BankAccountNotFoundException.class, () ->
                transactionService.deposit(1L, 1L, new BigDecimal("45.50") , "key"));
    }

    @Test
    void shouldThrowWhenIncorrectAmountOfWithdrawal(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        assertThrows(IllegalArgumentException.class, () ->
                transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), null , "key"));
        assertThrows(IllegalArgumentException.class, () ->
                transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("0.00") , "key"));
        assertThrows(IllegalArgumentException.class, () ->
                transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("-5.00") , "key"));
        assertThrows(IllegalArgumentException.class, () ->
                transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("15.000") , "key"));
    }

    @Test
    void shouldThrowWhenIncorrectAmountOfDeposit(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        assertThrows(IllegalArgumentException.class, () ->
                transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), null , "key"));
        assertThrows(IllegalArgumentException.class, () ->
                transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("0.00") , "key"));
        assertThrows(IllegalArgumentException.class, () ->
                transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("-5.00") , "key"));
        assertThrows(IllegalArgumentException.class, () ->
                transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("15.000") , "key"));
    }

    @Test
    void shouldThrowWhenIncorrectIdempotencyKeyDuringWithdrawal(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        assertThrows(IllegalArgumentException.class, () ->
                transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal(100L), null));
    }

    @Test
    void shouldThrowWhenIncorrectIdempotencyKeyDuringDeposit(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        assertThrows(IllegalArgumentException.class, () ->
                transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal(100L), null));
    }

    @Test
    void shouldGetTransaction(){
        String name = "Davyd";
        String email = "davyd@gmail.com";
        UserResponse userResponse = userService.createUser(name, email);

        BankAccountResponse bankAccountResponse1 = bankAccountService.createAccount(userResponse.id());

        TransactionResponse responseTransaction = transactionService.deposit(
                bankAccountResponse1.ownerId(), bankAccountResponse1.id(),
                new BigDecimal("100.00"),
                "key"
        );

        TransactionResponse resultTransaction = transactionService.getTransactionById(bankAccountResponse1.ownerId(), responseTransaction.id());

        assertNotNull(resultTransaction.id());
        assertEquals(responseTransaction.amount(), resultTransaction.amount());
    }

    @Test
    void shouldThrowWhenGettingNonExistentTransaction(){
        assertThrows(TransactionNotFoundException.class, () ->
                transactionService.getTransactionById(1L, 1L));
    }

    @Test
    void shouldThrowWhenNotUniqueIdempotencyKeyDuringDifferentWithdrawal(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("100.00"), "key");

        assertThrows(IdempotencyKeyConflictException.class, () ->
                transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("50.00"), "key"));
    }

    @Test
    void shouldThrowWhenNotUniqueIdempotencyKeyDuringDifferentDeposit(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("100.00"), "key");

        assertThrows(IdempotencyKeyConflictException.class, () ->
                transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("50.00"), "key"));
    }

    @Test
    void shouldReturnWhenNotUniqueIdempotencyKeyDuringSameWithdrawal(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("100.00"), "key");

        TransactionResponse transactionResponse =
                transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("60"), "same-key");

        TransactionResponse sameTransactionResponse =
                transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("60"), "same-key");

        assertEquals(transactionResponse.id(), sameTransactionResponse.id());
    }

    @Test
    void shouldReturnWhenNotUniqueIdempotencyKeyDuringSameDeposit(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        TransactionResponse transactionResponse =
                transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("60"), "same-key");

        TransactionResponse sameTransactionResponse =
                transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("60"), "same-key");

        assertEquals(transactionResponse.id(), sameTransactionResponse.id());
    }

    @Test
    void shouldTransferMoneyBetweenAccounts() {
        UserResponse user1 = userService.createUser("Davyd", "davyd1@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max1@gmail.com");

        BankAccountResponse fromAccount = bankAccountService.createAccount(user1.id());
        BankAccountResponse toAccount = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                fromAccount.ownerId(), fromAccount.id(),
                new BigDecimal("500.00"),
                "deposit-key-1"
        );

        TransactionResponse transaction = transactionService.transfer(
                fromAccount.ownerId(), fromAccount.id(),
                toAccount.id(),
                new BigDecimal("150.00"),
                "transfer-key-1"
        );

        BankAccountResponse updatedFrom = bankAccountService.getAccount(fromAccount.ownerId(), fromAccount.id());
        BankAccountResponse updatedTo = bankAccountService.getAccount(toAccount.ownerId(), toAccount.id());

        assertEquals(new BigDecimal("350.00"), updatedFrom.balance());
        assertEquals(new BigDecimal("150.00"), updatedTo.balance());

        assertEquals(TransactionType.TRANSFER, transaction.type());
        assertEquals(fromAccount.id(), transaction.fromAccountId());
        assertEquals(toAccount.id(), transaction.toAccountId());
        assertEquals(new BigDecimal("150.00"), transaction.amount());
    }

    @Test
    void shouldThrowWhenTransferringToSameAccount() {
        UserResponse user = userService.createUser("Davyd", "davyd2@gmail.com");
        BankAccountResponse account = bankAccountService.createAccount(user.id());

        assertThrows(
                IllegalArgumentException.class,
                () -> transactionService.transfer(
                        account.ownerId(), account.id(),
                        account.id(),
                        new BigDecimal("100.00"),
                        "transfer-key-2"
                )
        );
    }

    @Test
    void shouldThrowWhenFromAccountDoesNotExist() {
        UserResponse user = userService.createUser("Davyd", "davyd3@gmail.com");
        BankAccountResponse toAccount = bankAccountService.createAccount(user.id());

        long nonExistingAccountId = 999999L;

        assertThrows(
                BankAccountNotFoundException.class,
                () -> transactionService.transfer(
                        user.id(), nonExistingAccountId,
                        toAccount.id(),
                        new BigDecimal("100.00"),
                        "transfer-key-3"
                )
        );
    }

    @Test
    void shouldThrowWhenToAccountDoesNotExist() {
        UserResponse user = userService.createUser("Davyd", "davyd4@gmail.com");
        BankAccountResponse fromAccount = bankAccountService.createAccount(user.id());

        transactionService.deposit(
                fromAccount.ownerId(), fromAccount.id(),
                new BigDecimal("500.00"),
                "deposit-key-4"
        );

        long nonExistingAccountId = 999999L;

        assertThrows(
                BankAccountNotFoundException.class,
                () -> transactionService.transfer(
                        fromAccount.ownerId(), fromAccount.id(),
                        nonExistingAccountId,
                        new BigDecimal("100.00"),
                        "transfer-key-4"
                )
        );
    }

    @Test
    void shouldThrowWhenFromAccountHasInsufficientFunds() {
        UserResponse user1 = userService.createUser("Davyd", "davyd5@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max5@gmail.com");

        BankAccountResponse fromAccount = bankAccountService.createAccount(user1.id());
        BankAccountResponse toAccount = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                fromAccount.ownerId(), fromAccount.id(),
                new BigDecimal("50.00"),
                "deposit-key-5"
        );

        assertThrows(
                InsufficientFundsException.class,
                () -> transactionService.transfer(
                        fromAccount.ownerId(), fromAccount.id(),
                        toAccount.id(),
                        new BigDecimal("100.00"),
                        "transfer-key-5"
                )
        );
    }

    @Test
    void shouldNotChangeBalancesWhenTransferFailsDueToInsufficientFunds() {
        UserResponse user1 = userService.createUser("Davyd", "davyd6@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max6@gmail.com");

        BankAccountResponse fromAccount = bankAccountService.createAccount(user1.id());
        BankAccountResponse toAccount = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                fromAccount.ownerId(), fromAccount.id(),
                new BigDecimal("50.00"),
                "deposit-key-6"
        );

        assertThrows(
                InsufficientFundsException.class,
                () -> transactionService.transfer(
                        fromAccount.ownerId(), fromAccount.id(),
                        toAccount.id(),
                        new BigDecimal("100.00"),
                        "transfer-key-6"
                )
        );

        BankAccountResponse updatedFrom = bankAccountService.getAccount(fromAccount.ownerId(), fromAccount.id());
        BankAccountResponse updatedTo = bankAccountService.getAccount(toAccount.ownerId(), toAccount.id());

        assertEquals(new BigDecimal("50.00"), updatedFrom.balance());
        assertEquals(new BigDecimal("0.00"), updatedTo.balance());
    }

    @Test
    void shouldThrowWhenFromAccountIsBlocked() {
        UserResponse user1 = userService.createUser("Davyd", "davyd7@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max7@gmail.com");

        BankAccountResponse fromAccount = bankAccountService.createAccount(user1.id());
        BankAccountResponse toAccount = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                fromAccount.ownerId(), fromAccount.id(),
                new BigDecimal("500.00"),
                "deposit-key-7"
        );

        bankAccountService.blockAccount(fromAccount.ownerId(), fromAccount.id());

        assertThrows(
                InvalidAccountStatusException.class,
                () -> transactionService.transfer(
                        fromAccount.ownerId(), fromAccount.id(),
                        toAccount.id(),
                        new BigDecimal("100.00"),
                        "transfer-key-7"
                )
        );
    }

    @Test
    void shouldThrowWhenToAccountIsBlocked() {
        UserResponse user1 = userService.createUser("Davyd", "davyd8@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max8@gmail.com");

        BankAccountResponse fromAccount = bankAccountService.createAccount(user1.id());
        BankAccountResponse toAccount = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                fromAccount.ownerId(), fromAccount.id(),
                new BigDecimal("500.00"),
                "deposit-key-8"
        );

        bankAccountService.blockAccount(toAccount.ownerId(), toAccount.id());

        assertThrows(
                InvalidAccountStatusException.class,
                () -> transactionService.transfer(
                        fromAccount.ownerId(), fromAccount.id(),
                        toAccount.id(),
                        new BigDecimal("100.00"),
                        "transfer-key-8"
                )
        );
    }

    @Test
    void shouldThrowWhenDailyTransferLimitIsExceeded() {
        UserResponse user1 = userService.createUser("Davyd", "davyd9@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max9@gmail.com");

        BankAccountResponse fromAccount = bankAccountService.createAccount(user1.id());
        BankAccountResponse toAccount = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                fromAccount.ownerId(), fromAccount.id(),
                new BigDecimal("1200.00"),
                "deposit-key-9"
        );

        transactionService.transfer(
                fromAccount.ownerId(), fromAccount.id(),
                toAccount.id(),
                new BigDecimal("500.00"),
                "transfer-key-9a"
        );

        assertThrows(
                DailyTransferLimitExceededException.class,
                () -> transactionService.transfer(
                        fromAccount.ownerId(), fromAccount.id(),
                        toAccount.id(),
                        new BigDecimal("600.00"),
                        "transfer-key-9b"
                )
        );
    }

    @Test
    void shouldReturnExistingTransactionForSameIdempotencyKey() {
        UserResponse user1 = userService.createUser("Davyd", "davyd10@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max10@gmail.com");

        BankAccountResponse fromAccount = bankAccountService.createAccount(user1.id());
        BankAccountResponse toAccount = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                fromAccount.ownerId(), fromAccount.id(),
                new BigDecimal("500.00"),
                "deposit-key-10"
        );

        TransactionResponse first = transactionService.transfer(
                fromAccount.ownerId(), fromAccount.id(),
                toAccount.id(),
                new BigDecimal("100.00"),
                "transfer-key-10"
        );

        TransactionResponse second = transactionService.transfer(
                fromAccount.ownerId(), fromAccount.id(),
                toAccount.id(),
                new BigDecimal("100.00"),
                "transfer-key-10"
        );

        assertEquals(first.id(), second.id());

        BankAccountResponse updatedFrom = bankAccountService.getAccount(fromAccount.ownerId(), fromAccount.id());
        BankAccountResponse updatedTo = bankAccountService.getAccount(toAccount.ownerId(), toAccount.id());

        assertEquals(new BigDecimal("400.00"), updatedFrom.balance());
        assertEquals(new BigDecimal("100.00"), updatedTo.balance());
    }

    @Test
    void shouldThrowWhenIdempotencyKeyIsReusedForDifferentTransfer() {
        UserResponse user1 = userService.createUser("Davyd", "davyd11@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max11@gmail.com");

        BankAccountResponse fromAccount = bankAccountService.createAccount(user1.id());
        BankAccountResponse toAccount = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                fromAccount.ownerId(), fromAccount.id(),
                new BigDecimal("500.00"),
                "deposit-key-11"
        );

        transactionService.transfer(
                fromAccount.ownerId(), fromAccount.id(),
                toAccount.id(),
                new BigDecimal("100.00"),
                "same-key-11"
        );

        assertThrows(
                IdempotencyKeyConflictException.class,
                () -> transactionService.transfer(
                        fromAccount.ownerId(), fromAccount.id(),
                        toAccount.id(),
                        new BigDecimal("200.00"),
                        "same-key-11"
                )
        );
    }

    @Test
    void shouldRejectInvalidTransferAmount() {
        assertThrows(
                IllegalArgumentException.class,
                () -> transactionService.transfer(
                        1L, 1L,
                        2L,
                        new BigDecimal("-100.00"),
                        "valid-key"
                )
        );
    }

    @Test
    void shouldRejectInvalidIdempotencyKey() {
        assertThrows(
                IllegalArgumentException.class,
                () -> transactionService.transfer(
                        1L, 1L,
                        2L,
                        new BigDecimal("100.00"),
                        "   "
                )
        );
    }

    @Test
    void shouldApplyDailyLimitToBothTransfersAndWithdrawals() {
        UserResponse user1 = userService.createUser(
                "Davyd",
                "davyd@gmail.com"
        );

        UserResponse user2 = userService.createUser(
                "Max",
                "max@gmail.com"
        );

        BankAccountResponse account1 =
                bankAccountService.createAccount(user1.id());

        BankAccountResponse account2 =
                bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                account1.ownerId(), account1.id(),
                new BigDecimal("1200.00"),
                "deposit-key"
        );

        transactionService.withdraw(
                account1.ownerId(), account1.id(),
                new BigDecimal("600.00"),
                "withdraw-key"
        );

        assertThrows(
                DailyTransferLimitExceededException.class,
                () -> transactionService.transfer(
                        account1.ownerId(), account1.id(),
                        account2.id(),
                        new BigDecimal("450.00"),
                        "transfer-key"
                )
        );

        assertThrows(
                DailyTransferLimitExceededException.class,
                () -> transactionService.withdraw(
                        account1.ownerId(), account1.id(),
                        new BigDecimal("450.00"),
                        "withdrawal-key"
                )
        );
    }

    @Test
    void shouldNotCountDepositsTowardsDailyTransferLimit() {
        UserResponse user1 = userService.createUser(
                "Davyd",
                "davyd@gmail.com"
        );

        UserResponse user2 = userService.createUser(
                "Max",
                "max@gmail.com"
        );

        BankAccountResponse account1 =
                bankAccountService.createAccount(user1.id());

        BankAccountResponse account2 =
                bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                account1.ownerId(), account1.id(),
                new BigDecimal("800"),
                "deposit-key"
        );

        assertDoesNotThrow(() ->
                transactionService.transfer(
                        account1.ownerId(), account1.id(),
                        account2.id(),
                        new BigDecimal("700.00"),
                        "transfer-key"
                )
        );
    }

    @Test
    void shouldGetTransactionsFromAccount() {
        UserResponse user1 = userService.createUser("Davyd", "davyd@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max@gmail.com");

        BankAccountResponse account1 = bankAccountService.createAccount(user1.id());
        BankAccountResponse account2 = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                account1.ownerId(), account1.id(),
                new BigDecimal("1000.00"),
                "deposit-key"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(),
                account2.id(),
                new BigDecimal("100.00"),
                "transfer-key-1"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(),
                account2.id(),
                new BigDecimal("200.00"),
                "transfer-key-2"
        );

        transactionService.transfer(
                account2.ownerId(), account2.id(),
                account1.id(),
                new BigDecimal("50.00"),
                "transfer-key-3"
        );

        Pageable pageable = PageRequest.of(0, 10);

        Page<TransactionResponse> result =
                transactionService.getTransactionsByAccount(
                        account1.ownerId(), account1.id(),
                        TransactionDirection.FROM,
                        TransactionSortingMethod.CREATED_AT_DESC,
                        pageable
                );

        assertEquals(2, result.getTotalElements());

        assertTrue(result.getContent().stream()
                .allMatch(transaction ->
                        Objects.equals(
                                transaction.fromAccountId(),
                                account1.id()
                        )
                ));
    }

    @Test
    void shouldGetTransactionsToAccount() {
        UserResponse user1 = userService.createUser("Davyd", "davyd@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max@gmail.com");

        BankAccountResponse account1 = bankAccountService.createAccount(user1.id());
        BankAccountResponse account2 = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                account1.ownerId(), account1.id(),
                new BigDecimal("500.00"),
                "deposit-key-1"
        );

        transactionService.deposit(
                account2.ownerId(), account2.id(),
                new BigDecimal("500.00"),
                "deposit-key-2"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(),
                account2.id(),
                new BigDecimal("100.00"),
                "transfer-key-1"
        );

        transactionService.transfer(
                account2.ownerId(), account2.id(),
                account1.id(),
                new BigDecimal("200.00"),
                "transfer-key-2"
        );

        Pageable pageable = PageRequest.of(0, 10);

        Page<TransactionResponse> result =
                transactionService.getTransactionsByAccount(
                        account1.ownerId(), account1.id(),
                        TransactionDirection.TO,
                        TransactionSortingMethod.CREATED_AT_DESC,
                        pageable
                );

        assertEquals(2, result.getTotalElements());

        assertTrue(result.getContent().stream()
                .allMatch(transaction ->
                        Objects.equals(
                                transaction.toAccountId(),
                                account1.id()
                        )
                ));
    }

    @Test
    void shouldGetTransactionsFromAndToAccountWhenDirectionIsNull() {
        UserResponse user1 = userService.createUser("Davyd", "davyd@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max@gmail.com");

        BankAccountResponse account1 = bankAccountService.createAccount(user1.id());
        BankAccountResponse account2 = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                account1.ownerId(), account1.id(),
                new BigDecimal("500.00"),
                "deposit-key-1"
        );

        transactionService.deposit(
                account2.ownerId(), account2.id(),
                new BigDecimal("500.00"),
                "deposit-key-2"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(),
                account2.id(),
                new BigDecimal("100.00"),
                "transfer-key-1"
        );

        transactionService.transfer(
                account2.ownerId(), account2.id(),
                account1.id(),
                new BigDecimal("200.00"),
                "transfer-key-2"
        );

        Pageable pageable = PageRequest.of(0, 10);

        Page<TransactionResponse> result =
                transactionService.getTransactionsByAccount(
                        account1.ownerId(), account1.id(),
                        null,
                        TransactionSortingMethod.CREATED_AT_DESC,
                        pageable
                );

        assertEquals(3, result.getTotalElements());

        assertTrue(result.getContent().stream()
                .allMatch(transaction ->
                        Objects.equals(transaction.fromAccountId(), account1.id())
                                || Objects.equals(transaction.toAccountId(), account1.id())
                ));
    }

    @Test
    void shouldPaginateTransactionsByAccount() {
        UserResponse user1 = userService.createUser("Davyd", "davyd@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max@gmail.com");

        BankAccountResponse account1 = bankAccountService.createAccount(user1.id());
        BankAccountResponse account2 = bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                account1.ownerId(), account1.id(),
                new BigDecimal("1000.00"),
                "deposit-key"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(), account2.id(),
                new BigDecimal("100.00"), "key-1"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(), account2.id(),
                new BigDecimal("100.00"), "key-2"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(), account2.id(),
                new BigDecimal("100.00"), "key-3"
        );

        Pageable pageable = PageRequest.of(0, 2);

        Page<TransactionResponse> result =
                transactionService.getTransactionsByAccount(
                        account1.ownerId(), account1.id(),
                        TransactionDirection.FROM,
                        TransactionSortingMethod.CREATED_AT_DESC,
                        pageable
                );

        assertEquals(3, result.getTotalElements());
        assertEquals(2, result.getContent().size());
        assertEquals(2, result.getTotalPages());
        assertEquals(0, result.getNumber());
    }

    @Test
    void shouldThrowWhenGettingTransactionsForNonExistingAccount() {
        Pageable pageable = PageRequest.of(0, 10);

        assertThrows(
                BankAccountNotFoundException.class,
                () -> transactionService.getTransactionsByAccount(
                        1L, 999999L,
                        TransactionDirection.FROM,
                        TransactionSortingMethod.CREATED_AT_DESC,
                        pageable
                )
        );
    }

    @ParameterizedTest
    @EnumSource(TransactionSortingMethod.class)
    void shouldOrderTiedTransactionsConsistentlyAcrossPages(TransactionSortingMethod sortingMethod) {
        UserResponse user = userService.createUser("Davyd", "davyd@gmail.com");
        BankAccountResponse from = bankAccountService.createAccount(user.id());
        BankAccountResponse to = bankAccountService.createAccount(user.id());
        var fromEntity = bankAccountRepository.findById(from.id()).orElseThrow();
        var toEntity = bankAccountRepository.findById(to.id()).orElseThrow();
        LocalDateTime timestamp = LocalDateTime.of(2026, 1, 1, 12, 0);
        List<Long> expected = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            expected.add(transactionRepository.saveAndFlush(new Transaction(
                    TransactionType.TRANSFER, fromEntity, toEntity, new BigDecimal("10.00"),
                    timestamp, "tied-" + i)).getId());
        }
        if (sortingMethod == TransactionSortingMethod.CREATED_AT_DESC ||
                sortingMethod == TransactionSortingMethod.AMOUNT_DESC) {
            Collections.reverse(expected);
        }

        for (TransactionDirection direction : new TransactionDirection[]{null, TransactionDirection.FROM, TransactionDirection.TO}) {
            long accountId = direction == TransactionDirection.TO ? to.id() : from.id();
            List<Long> actual = new ArrayList<>();
            for (int page = 0; page < 3; page++) {
                actual.addAll(transactionService.getTransactionsByAccount(user.id(), accountId, direction,
                        sortingMethod, PageRequest.of(page, 2)).getContent().stream()
                        .map(TransactionResponse::id).toList());
            }
            assertEquals(expected, actual);
        }
    }

    @ParameterizedTest
    @EnumSource(TransactionSortingMethod.class)
    void shouldSortTransactionsByAccount(TransactionSortingMethod sortingMethod) {
        UserResponse user1 =
                userService.createUser("Davyd", "davyd@gmail.com");

        UserResponse user2 =
                userService.createUser("Max", "max@gmail.com");

        BankAccountResponse account1 =
                bankAccountService.createAccount(user1.id());

        BankAccountResponse account2 =
                bankAccountService.createAccount(user2.id());

        transactionService.deposit(
                account1.ownerId(), account1.id(),
                new BigDecimal("1000.00"),
                "deposit-key"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(),
                account2.id(),
                new BigDecimal("300.00"),
                "key-1"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(),
                account2.id(),
                new BigDecimal("100.00"),
                "key-2"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(),
                account2.id(),
                new BigDecimal("200.00"),
                "key-3"
        );

        Pageable pageable = PageRequest.of(0, 10);

        Page<TransactionResponse> result =
                transactionService.getTransactionsByAccount(
                        account1.ownerId(), account1.id(),
                        TransactionDirection.FROM,
                        sortingMethod,
                        pageable
                );

        List<TransactionResponse> transactions = result.getContent();

        assertEquals(3, transactions.size());

        switch (sortingMethod) {
            case AMOUNT_ASC -> assertEquals(
                    List.of(
                            new BigDecimal("100.00"),
                            new BigDecimal("200.00"),
                            new BigDecimal("300.00")
                    ),
                    transactions.stream()
                            .map(TransactionResponse::amount)
                            .toList()
            );

            case AMOUNT_DESC -> assertEquals(
                    List.of(
                            new BigDecimal("300.00"),
                            new BigDecimal("200.00"),
                            new BigDecimal("100.00")
                    ),
                    transactions.stream()
                            .map(TransactionResponse::amount)
                            .toList()
            );

            case CREATED_AT_ASC -> assertTrue(
                    isSortedByCreatedAtAscending(transactions)
            );

            case CREATED_AT_DESC -> assertTrue(
                    isSortedByCreatedAtDescending(transactions)
            );
        }
    }

    private boolean isSortedByCreatedAtAscending(
            List<TransactionResponse> transactions
    ) {
        for (int i = 1; i < transactions.size(); i++) {
            if (transactions.get(i - 1).createdAt()
                    .isAfter(transactions.get(i).createdAt())) {
                return false;
            }
        }

        return true;
    }

    private boolean isSortedByCreatedAtDescending(
            List<TransactionResponse> transactions
    ) {
        for (int i = 1; i < transactions.size(); i++) {
            if (transactions.get(i - 1).createdAt()
                    .isBefore(transactions.get(i).createdAt())) {
                return false;
            }
        }

        return true;
    }

    @Test
    void shouldAllowTransactionAfterDailyOutgoingLimitChange(){
        UserResponse userResponse = userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse bankAccountResponse = bankAccountService.createAccount(userResponse.id());

        transactionService.deposit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("2000"), "key1");

        transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("900.00"), "key2");

        bankAccountService.changeDailyOutgoingLimit(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("1600.00"));

        transactionService.withdraw(bankAccountResponse.ownerId(), bankAccountResponse.id(), new BigDecimal("400"), "key3");
    }

    @Test
    void shouldRejectGetTransactionWhenCurrentUserIsNotOwner(){
        UserResponse user1 = userService.createUser("Davyd", "davyd@gmail.com");
        UserResponse user2 = userService.createUser("Max", "max@gmail.com");

        BankAccountResponse account1 = bankAccountService.createAccount(user1.id());

        TransactionResponse transactionResponse = transactionService.deposit(
                account1.ownerId(), account1.id(),
                new BigDecimal("1000.00"),
                "deposit-key"
        );

        assertThrows(TransactionNotFoundException.class,
                () -> transactionService.getTransactionById(user2.id(), transactionResponse.id()));
    }
}
