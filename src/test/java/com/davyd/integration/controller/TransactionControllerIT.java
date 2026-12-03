package com.davyd.integration.controller;

import com.davyd.bankaccount.dto.request.ChangeBankAccountDailyOutgoingLimitRequest;
import com.davyd.transaction.dto.request.CreateExternalTransactionRequest;
import com.davyd.transaction.dto.request.CreateTransferTransactionRequest;
import com.davyd.bankaccount.dto.response.BankAccountResponse;
import com.davyd.transaction.dto.response.TransactionResponse;
import com.davyd.user.dto.response.UserResponse;
import com.davyd.integration.TestcontainersConfiguration;
import com.davyd.bankaccount.AccountStatus;
import com.davyd.transaction.TransactionType;
import com.davyd.bankaccount.BankAccountRepository;
import com.davyd.transaction.TransactionRepository;
import com.davyd.user.UserRepository;
import com.davyd.bankaccount.BankAccountService;
import com.davyd.transaction.TransactionService;
import com.davyd.user.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import com.davyd.security.principal.FlowBankPrincipal;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class TransactionControllerIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserService userService;

    @Autowired
    private BankAccountService bankAccountService;

    @Autowired
    private TransactionService transactionService;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private BankAccountRepository bankAccountRepository;

    @Autowired
    private UserRepository userRepository;

    @AfterEach
    void cleanUp() {
        transactionRepository.deleteAll();
        bankAccountRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void shouldReturnConflictWhenDepositExceedsMaximumBalance() throws Exception {
        UserResponse owner = userService.createUser("Owner", "owner@example.com");
        BankAccountResponse account = bankAccountService.createAccount(owner.id());
        transactionService.deposit(owner.id(), account.id(), new BigDecimal("99999999999999999.99"), "setup-max");

        mockMvc.perform(post("/transactions/deposit")
                        .header("Idempotency-Key", "overflow")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateExternalTransactionRequest(account.id(), new BigDecimal("0.01"))))
                        .with(user(new FlowBankPrincipal(owner.id(), owner.email(), "unused")))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The transaction would exceed the maximum account balance"));
    }

    @Test
    void shouldReturn404WhenGettingAnotherUsersTransaction() throws Exception {
        UserResponse owner = userService.createUser("Owner", "owner@example.com");
        UserResponse otherUser = userService.createUser("Other", "other@example.com");
        BankAccountResponse account = bankAccountService.createAccount(owner.id());
        transactionService.deposit(owner.id(), account.id(), new BigDecimal("100.00"), "setup-deposit");
        TransactionResponse transaction = transactionService.transfer(
                owner.id(), account.id(), bankAccountService.createAccount(owner.id()).id(),
                new BigDecimal("10.00"), "setup-transfer");

        mockMvc.perform(get("/transactions/{id}", transaction.id())
                        .with(user(new FlowBankPrincipal(otherUser.id(), otherUser.email(), "unused"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void shouldReturn404WhenGettingAnotherUsersAccountTransactions() throws Exception {
        UserResponse owner = userService.createUser("Owner", "owner@example.com");
        UserResponse otherUser = userService.createUser("Other", "other@example.com");
        BankAccountResponse account = bankAccountService.createAccount(owner.id());
        transactionService.deposit(owner.id(), account.id(), new BigDecimal("100.00"), "setup-deposit");

        mockMvc.perform(get("/transactions/by-account/{accountId}", account.id())
                        .with(user(new FlowBankPrincipal(otherUser.id(), otherUser.email(), "unused"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void shouldReturn404WhenDepositingToAnotherUsersAccount() throws Exception {
        UserResponse owner = userService.createUser("Owner", "owner@example.com");
        UserResponse otherUser = userService.createUser("Other", "other@example.com");
        BankAccountResponse account = bankAccountService.createAccount(owner.id());
        transactionService.deposit(owner.id(), account.id(), new BigDecimal("100.00"), "setup-deposit");

        mockMvc.perform(post("/transactions/deposit")
                        .header("Idempotency-Key", "unauthorized-operation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateExternalTransactionRequest(account.id(), new BigDecimal("10.00"))))
                        .with(user(new FlowBankPrincipal(otherUser.id(), otherUser.email(), "unused")))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void shouldReturn404WhenWithdrawingFromAnotherUsersAccount() throws Exception {
        UserResponse owner = userService.createUser("Owner", "owner@example.com");
        UserResponse otherUser = userService.createUser("Other", "other@example.com");
        BankAccountResponse account = bankAccountService.createAccount(owner.id());
        transactionService.deposit(owner.id(), account.id(), new BigDecimal("100.00"), "setup-deposit");

        mockMvc.perform(post("/transactions/withdraw")
                        .header("Idempotency-Key", "unauthorized-operation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateExternalTransactionRequest(account.id(), new BigDecimal("10.00"))))
                        .with(user(new FlowBankPrincipal(otherUser.id(), otherUser.email(), "unused")))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void shouldReturn404WhenTransferringFromAnotherUsersAccount() throws Exception {
        UserResponse owner = userService.createUser("Owner", "owner@example.com");
        UserResponse otherUser = userService.createUser("Other", "other@example.com");
        BankAccountResponse account = bankAccountService.createAccount(owner.id());
        transactionService.deposit(owner.id(), account.id(), new BigDecimal("100.00"), "setup-deposit");
        BankAccountResponse recipient = bankAccountService.createAccount(otherUser.id());

        mockMvc.perform(post("/transactions/transfer")
                        .header("Idempotency-Key", "unauthorized-operation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CreateTransferTransactionRequest(account.id(), recipient.id(), new BigDecimal("10.00"))))
                        .with(user(new FlowBankPrincipal(otherUser.id(), otherUser.email(), "unused")))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void shouldGetTransactionById() throws Exception {
        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        TransactionResponse transaction =
                transactionService.deposit(
                        account.ownerId(), account.id(),
                        new BigDecimal("500.00"),
                        "key-1"
                );

        mockMvc.perform(get(
                        "/transactions/{id}",
                        transaction.id()
                )
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(transaction.id()))
                .andExpect(jsonPath("$.toAccountId").value(account.id()))
                .andExpect(jsonPath("$.amount").value(500.00));
    }

    @Test
    void shouldReturn404WhenTransactionDoesNotExist()
            throws Exception {

        mockMvc.perform(get("/transactions/{id}", 999999L)
                        .with(user(new FlowBankPrincipal(999999L, "controller-test@example.com", "unused"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.createdAt").exists());
    }

    @Test
    void shouldReturn400WhenTransactionIdIsNotPositive()
            throws Exception {

        mockMvc.perform(get("/transactions/{id}", 0)
                        .with(user(new FlowBankPrincipal(999999L, "controller-test@example.com", "unused"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"));
    }

    @Test
    void shouldGetTransactionsByAccount() throws Exception {
        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        transactionService.deposit(
                account.ownerId(), account.id(),
                new BigDecimal("500.00"),
                "key-1"
        );

        transactionService.withdraw(
                account.ownerId(), account.id(),
                new BigDecimal("100.00"),
                "key-2"
        );

        mockMvc.perform(get(
                        "/transactions/by-account/{accountId}",
                        account.id()
                )
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void shouldFilterTransactionsByDirection() throws Exception {
        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account1 =
                bankAccountService.createAccount(user.id());

        BankAccountResponse account2 =
                bankAccountService.createAccount(user.id());

        transactionService.deposit(
                account1.ownerId(), account1.id(),
                new BigDecimal("500.00"),
                "deposit"
        );

        transactionService.transfer(
                account1.ownerId(), account1.id(),
                account2.id(),
                new BigDecimal("100.00"),
                "transfer"
        );

        mockMvc.perform(get(
                        "/transactions/by-account/{accountId}",
                        account1.id()
                )
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .param("direction", "FROM"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].fromAccountId")
                        .value(account1.id()));
    }

    @Test
    void shouldSortTransactionsByAmountDescending()
            throws Exception {

        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        transactionService.deposit(
                account.ownerId(), account.id(),
                new BigDecimal("100.00"),
                "key-1"
        );

        transactionService.deposit(
                account.ownerId(), account.id(),
                new BigDecimal("500.00"),
                "key-2"
        );

        transactionService.deposit(
                account.ownerId(), account.id(),
                new BigDecimal("200.00"),
                "key-3"
        );

        mockMvc.perform(get(
                        "/transactions/by-account/{accountId}",
                        account.id()
                )
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .param("sortingMethod", "AMOUNT_DESC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].amount").value(500.00))
                .andExpect(jsonPath("$.content[1].amount").value(200.00))
                .andExpect(jsonPath("$.content[2].amount").value(100.00));
    }

    @Test
    void shouldReturn404WhenGettingTransactionsForNonExistingAccount()
            throws Exception {

        mockMvc.perform(get(
                        "/transactions/by-account/{accountId}",
                        999999L
                )
                        .with(user(new FlowBankPrincipal(999999L, "controller-test@example.com", "unused"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void shouldReturn400WhenAccountIdIsNotPositive()
            throws Exception {

        mockMvc.perform(get(
                        "/transactions/by-account/{accountId}",
                        0
                )
                        .with(user(new FlowBankPrincipal(999999L, "controller-test@example.com", "unused"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void shouldReturn400WhenDirectionIsInvalid()
            throws Exception {

        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        mockMvc.perform(get(
                        "/transactions/by-account/{accountId}",
                        account.id()
                )
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .param("direction", "INVALID"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldDepositMoney() throws Exception {
        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("500.00")
                );

        mockMvc.perform(post("/transactions/deposit")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "deposit-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.toAccountId").value(account.id()))
                .andExpect(jsonPath("$.amount").value(500.00));

        assertEquals(1, transactionRepository.count());

        BankAccountResponse changed =
                bankAccountService.getAccount(account.ownerId(), account.id());

        assertEquals(
                0,
                changed.balance().compareTo(
                        new BigDecimal("500.00")
                )
        );
    }

    @Test
    void shouldReturn404WhenDepositingToNonExistingAccount()
            throws Exception {

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        999999L,
                        new BigDecimal("500.00")
                );

        mockMvc.perform(post("/transactions/deposit")
                        .with(user(new FlowBankPrincipal(999999L, "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "deposit-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        assertEquals(0, transactionRepository.count());
    }

    @Test
    void shouldReturn400WhenDepositAmountIsInvalid()
            throws Exception {

        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("-100.00")
                );

        mockMvc.perform(post("/transactions/deposit")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "deposit-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        assertEquals(0, transactionRepository.count());
    }

    @Test
    void shouldReturn409WhenDepositingToNonActiveAccount() throws Exception {
        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("500.00")
                );

        bankAccountService.blockAccount(account.ownerId(), account.id());

        mockMvc.perform(post("/transactions/deposit")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "Key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void shouldWithdrawMoney() throws Exception {
        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        transactionService.deposit(
                account.ownerId(), account.id(),
                new BigDecimal("500.00"),
                "setup-deposit"
        );

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("150.00")
                );

        mockMvc.perform(post("/transactions/withdraw")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "withdraw-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.fromAccountId").value(account.id()))
                .andExpect(jsonPath("$.amount").value(150.00));

        BankAccountResponse changed =
                bankAccountService.getAccount(account.ownerId(), account.id());

        assertEquals(
                0,
                changed.balance().compareTo(
                        new BigDecimal("350.00")
                )
        );

        assertEquals(2, transactionRepository.count());
    }

    @Test
    void shouldReturn400WhenWithdrawingAmountIsInvalid() throws Exception {
        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        transactionService.deposit(
                account.ownerId(), account.id(),
                new BigDecimal("500.00"),
                "setup-deposit"
        );

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("-150.00")
                );

        mockMvc.perform(post("/transactions/withdraw")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "withdraw-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void shouldReturn409WhenWithdrawingMoreThanBalance()
            throws Exception {

        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("500.00")
                );

        mockMvc.perform(post("/transactions/withdraw")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "withdraw-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));

        assertEquals(0, transactionRepository.count());
    }

    @Test
    void shouldReturn409WhenWithdrawingFromNonActiveAccount() throws Exception {
        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("500.00")
                );

        bankAccountService.closeAccount(account.ownerId(), account.id());

        mockMvc.perform(post("/transactions/withdraw")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "Key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void shouldTransferMoney() throws Exception {
        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse fromAccount =
                bankAccountService.createAccount(user.id());

        BankAccountResponse toAccount =
                bankAccountService.createAccount(user.id());

        transactionService.deposit(
                fromAccount.ownerId(), fromAccount.id(),
                new BigDecimal("1000.00"),
                "setup-deposit"
        );

        CreateTransferTransactionRequest request =
                new CreateTransferTransactionRequest(
                        fromAccount.id(),
                        toAccount.id(),
                        new BigDecimal("250.00")
                );

        mockMvc.perform(post("/transactions/transfer")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "transfer-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.fromAccountId")
                        .value(fromAccount.id()))
                .andExpect(jsonPath("$.toAccountId")
                        .value(toAccount.id()))
                .andExpect(jsonPath("$.amount").value(250.00));

        BankAccountResponse changedFrom =
                bankAccountService.getAccount(fromAccount.ownerId(), fromAccount.id());

        BankAccountResponse changedTo =
                bankAccountService.getAccount(toAccount.ownerId(), toAccount.id());

        assertEquals(
                0,
                changedFrom.balance().compareTo(
                        new BigDecimal("750.00")
                )
        );

        assertEquals(
                0,
                changedTo.balance().compareTo(
                        new BigDecimal("250.00")
                )
        );
    }

    @Test
    void shouldReturn400WhenTransferringToSameAccount()
            throws Exception {

        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        CreateTransferTransactionRequest request =
                new CreateTransferTransactionRequest(
                        account.id(),
                        account.id(),
                        new BigDecimal("100.00")
                );

        mockMvc.perform(post("/transactions/transfer")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "transfer-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isBadRequest());

        assertEquals(0, transactionRepository.count());
    }

    @Test
    void shouldReturn404WhenTransferAccountDoesNotExist()
            throws Exception {

        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse fromAccount =
                bankAccountService.createAccount(user.id());

        CreateTransferTransactionRequest request =
                new CreateTransferTransactionRequest(
                        fromAccount.id(),
                        999999L,
                        new BigDecimal("100.00")
                );

        mockMvc.perform(post("/transactions/transfer")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "transfer-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isNotFound());

        assertEquals(0, transactionRepository.count());
    }

    @Test
    void shouldReturn400WhenIdempotencyKeyIsMissing()
            throws Exception {

        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("100.00")
                );

        mockMvc.perform(post("/transactions/deposit")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isBadRequest());

        assertEquals(0, transactionRepository.count());
    }

    @Test
    void shouldReturn400WhenIdempotencyKeyIsBlank()
            throws Exception {

        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("100.00")
                );

        mockMvc.perform(post("/transactions/deposit")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", " ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isBadRequest());

        assertEquals(0, transactionRepository.count());
    }

    @Test
    void shouldReturn400WhenIdempotencyKeyIsTooLong()
            throws Exception {

        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("100.00")
                );

        String tooLongKey = "a".repeat(101);

        mockMvc.perform(post("/transactions/deposit")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", tooLongKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isBadRequest());

        assertEquals(0, transactionRepository.count());
    }

    @Test
    void shouldNotCreateDuplicateTransactionForSameIdempotencyKey()
            throws Exception {

        UserResponse user =
                userService.createUser("Davyd", "davyd@gmail.com");

        BankAccountResponse account =
                bankAccountService.createAccount(user.id());

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(
                        account.id(),
                        new BigDecimal("100.00")
                );

        String requestJson =
                objectMapper.writeValueAsString(request);

        mockMvc.perform(post("/transactions/deposit")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "same-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson).with(csrf()))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/transactions/deposit")
                        .with(user(new FlowBankPrincipal(user.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "same-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson).with(csrf()))
                .andExpect(status().isCreated());

        assertEquals(1, transactionRepository.count());

        BankAccountResponse changed =
                bankAccountService.getAccount(account.ownerId(), account.id());

        assertEquals(
                0,
                changed.balance().compareTo(
                        new BigDecimal("100.00")
                )
        );
    }

    @Test
    void shouldReturn409WhenCreatingDifferentTransactionsForSameIdempotencyKey() throws Exception {
        UserResponse userResponse1 = userService.createUser("Davyd", "davyd@gmail.com");
        UserResponse userResponse2 = userService.createUser("John", "john@gmail.com");

        BankAccountResponse bankAccountResponse1 = bankAccountService.createAccount(userResponse1.id());
        BankAccountResponse bankAccountResponse2 = bankAccountService.createAccount(userResponse2.id());

        transactionService.deposit(bankAccountResponse1.ownerId(), bankAccountResponse1.id(), new BigDecimal("1000.00"), "key1");
        transactionService.deposit(bankAccountResponse2.ownerId(), bankAccountResponse2.id(), new BigDecimal("1000.00"), "key2");

        CreateTransferTransactionRequest request1 =
                new CreateTransferTransactionRequest(bankAccountResponse1.id(), bankAccountResponse2.id(),
                        new BigDecimal("200.00"));

        CreateTransferTransactionRequest request2 =
                new CreateTransferTransactionRequest(bankAccountResponse1.id(), bankAccountResponse2.id(),
                        new BigDecimal("150.00"));

        mockMvc.perform(post("/transactions/transfer")
                        .with(user(new FlowBankPrincipal(userResponse1.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "same-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request1)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value(TransactionType.TRANSFER.name()))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.fromAccountId").value(bankAccountResponse1.id()))
                .andExpect(jsonPath("$.toAccountId").value(bankAccountResponse2.id()))
                .andExpect(jsonPath("$.amount").value("200.0"))
                .andExpect(jsonPath("$.createdAt").exists());

        mockMvc.perform(post("/transactions/transfer")
                        .with(user(new FlowBankPrincipal(userResponse1.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "same-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request2)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void shouldReturn409WhenDailyOutgoingLimitExceeding() throws Exception {
        UserResponse userResponse1 = userService.createUser("Davyd", "davyd@gmail.com");
        UserResponse userResponse2 = userService.createUser("John", "john@gmail.com");

        BankAccountResponse bankAccountResponse1 = bankAccountService.createAccount(userResponse1.id());
        BankAccountResponse bankAccountResponse2 = bankAccountService.createAccount(userResponse2.id());

        transactionService.deposit(bankAccountResponse1.ownerId(), bankAccountResponse1.id(), new BigDecimal("1500.00"), "key1");
        transactionService.deposit(bankAccountResponse2.ownerId(), bankAccountResponse2.id(), new BigDecimal("1500.00"), "key2");

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(bankAccountResponse1.id(),
                        new BigDecimal("700.00"));

        CreateTransferTransactionRequest invalidRequest =
                new CreateTransferTransactionRequest(bankAccountResponse1.id(), bankAccountResponse2.id(),
                        new BigDecimal("700.00"));

        mockMvc.perform(post("/transactions/withdraw")
                        .with(user(new FlowBankPrincipal(userResponse1.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "Key1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.type").value(TransactionType.WITHDRAWAL.name()))
                .andExpect(jsonPath("$.fromAccountId").value(bankAccountResponse1.id()))
                .andExpect(jsonPath("$.toAccountId").isEmpty())
                .andExpect(jsonPath("$.amount").value("700.0"))
                .andExpect(jsonPath("$.createdAt").exists());

        mockMvc.perform(post("/transactions/transfer")
                        .with(user(new FlowBankPrincipal(userResponse1.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "Key2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void shouldNotIncludeDepositTransactionsInDailyOutgoingLimit() throws Exception {
        UserResponse userResponse1 = userService.createUser("Davyd", "davyd@gmail.com");
        UserResponse userResponse2 = userService.createUser("John", "john@gmail.com");

        BankAccountResponse bankAccountResponse1 = bankAccountService.createAccount(userResponse1.id());
        BankAccountResponse bankAccountResponse2 = bankAccountService.createAccount(userResponse2.id());

        transactionService.deposit(bankAccountResponse2.ownerId(), bankAccountResponse2.id(), new BigDecimal("1500.00"), "key2");

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(bankAccountResponse1.id(),
                        new BigDecimal("450.00"));

        CreateExternalTransactionRequest depositRequest =
                new CreateExternalTransactionRequest(bankAccountResponse1.id(),
                        new BigDecimal("1200.00"));

        CreateTransferTransactionRequest invalidRequest =
                new CreateTransferTransactionRequest(bankAccountResponse1.id(), bankAccountResponse2.id(),
                        new BigDecimal("600.00"));

        mockMvc.perform(post("/transactions/deposit")
                        .with(user(new FlowBankPrincipal(userResponse1.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "Dep-Key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(depositRequest)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.type").value(TransactionType.DEPOSIT.name()))
                .andExpect(jsonPath("$.fromAccountId").isEmpty())
                .andExpect(jsonPath("$.toAccountId").value(bankAccountResponse1.id()))
                .andExpect(jsonPath("$.amount").value("1200.0"))
                .andExpect(jsonPath("$.createdAt").exists());

        mockMvc.perform(post("/transactions/withdraw")
                        .with(user(new FlowBankPrincipal(userResponse1.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "Key1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.type").value(TransactionType.WITHDRAWAL.name()))
                .andExpect(jsonPath("$.fromAccountId").value(bankAccountResponse1.id()))
                .andExpect(jsonPath("$.toAccountId").isEmpty())
                .andExpect(jsonPath("$.amount").value("450.0"))
                .andExpect(jsonPath("$.createdAt").exists());

        mockMvc.perform(post("/transactions/transfer")
                        .with(user(new FlowBankPrincipal(userResponse1.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "Key2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void shouldProvideTransactionAfterIncreasingDailyOutgoingLimit() throws Exception {
        UserResponse userResponse1 = userService.createUser("Davyd", "davyd@gmail.com");
        UserResponse userResponse2 = userService.createUser("John", "john@gmail.com");

        BankAccountResponse bankAccountResponse1 = bankAccountService.createAccount(userResponse1.id());
        BankAccountResponse bankAccountResponse2 = bankAccountService.createAccount(userResponse2.id());

        transactionService.deposit(bankAccountResponse1.ownerId(), bankAccountResponse1.id(), new BigDecimal("1500.00"), "key1");
        transactionService.deposit(bankAccountResponse2.ownerId(), bankAccountResponse2.id(), new BigDecimal("1500.00"), "key2");

        CreateExternalTransactionRequest request =
                new CreateExternalTransactionRequest(bankAccountResponse1.id(),
                        new BigDecimal("700.00"));

        CreateTransferTransactionRequest validRequest =
                new CreateTransferTransactionRequest(bankAccountResponse1.id(), bankAccountResponse2.id(),
                        new BigDecimal("700.00"));

        mockMvc.perform(post("/transactions/withdraw")
                        .with(user(new FlowBankPrincipal(userResponse1.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "Key3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.type").value(TransactionType.WITHDRAWAL.name()))
                .andExpect(jsonPath("$.fromAccountId").value(bankAccountResponse1.id()))
                .andExpect(jsonPath("$.toAccountId").isEmpty())
                .andExpect(jsonPath("$.amount").value("700.0"))
                .andExpect(jsonPath("$.createdAt").exists());

        ChangeBankAccountDailyOutgoingLimitRequest changeRequest =
                new ChangeBankAccountDailyOutgoingLimitRequest(new BigDecimal("1600.00"));

        mockMvc.perform(patch("/accounts/{id}/dailyOutgoingLimit", bankAccountResponse1.id())
                        .with(user(new FlowBankPrincipal(userResponse1.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "Other-Key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(changeRequest)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.ownerId").value(userResponse1.id()))
                .andExpect(jsonPath("$.balance").value("800.0"))
                .andExpect(jsonPath("$.dailyOutgoingLimit").value("1600.0"))
                .andExpect(jsonPath("$.status").value(AccountStatus.ACTIVE.name()));

        mockMvc.perform(post("/transactions/transfer")
                        .with(user(new FlowBankPrincipal(userResponse1.id(), "controller-test@example.com", "unused")))
                        .header("Idempotency-Key", "Key4")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validRequest)).with(csrf()))
                .andExpect(status().isCreated());
    }
}
