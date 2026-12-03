package com.davyd.transaction;

import com.davyd.security.authorization.OwnershipValidator;
import com.davyd.transaction.dto.response.TransactionResponse;
import com.davyd.bankaccount.exception.BankAccountNotFoundException;
import com.davyd.transaction.exception.IdempotencyKeyConflictException;
import com.davyd.transaction.exception.TransactionNotFoundException;
import com.davyd.bankaccount.OutgoingTransactionsLimitService;
import com.davyd.bankaccount.BankAccount;
import com.davyd.bankaccount.BankAccountRepository;
import com.davyd.transaction.dto.TransactionDirection;
import com.davyd.transaction.dto.TransactionSortingMethod;
import com.davyd.common.util.Validation;
import com.davyd.common.exception.InvalidInputException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

@Service
@Transactional(readOnly = true)
public class TransactionService {
    private final TransactionRepository transactionRepository;
    private final BankAccountRepository bankAccountRepository;
    private final OutgoingTransactionsLimitService transferLimitService;
    private final Clock clock;
    private final OwnershipValidator ownershipValidator;

    public TransactionService(
            TransactionRepository transactionRepository,
            BankAccountRepository bankAccountRepository,
            OutgoingTransactionsLimitService transferLimitService,
            Clock clock,
            OwnershipValidator ownershipValidator
    ) {
        this.transactionRepository = transactionRepository;
        this.bankAccountRepository = bankAccountRepository;
        this.transferLimitService = transferLimitService;
        this.clock = clock;
        this.ownershipValidator = ownershipValidator;
    }

    public TransactionResponse getTransactionById(long currentUserId, long id) {
        Transaction transaction = transactionRepository.findById(id)
                .orElseThrow(() -> new TransactionNotFoundException(id));

        boolean ownsFromAccount = transaction.getFromAccount() != null
                && transaction.getFromAccount().getOwner().getId() == currentUserId;

        boolean ownsToAccount = transaction.getToAccount() != null
                && transaction.getToAccount().getOwner().getId() == currentUserId;

        if (!ownsFromAccount && !ownsToAccount) {
            throw new TransactionNotFoundException(id);
        }

        return TransactionMapper.toResponse(transaction);
    }

    public Page<TransactionResponse> getTransactionsByAccount(long currentUserId, long accountId, TransactionDirection direction,
                                                              TransactionSortingMethod sortingMethod, Pageable pageable) {
        long accountOwnerId = bankAccountRepository.findOwnerIdByAccountId(accountId).orElseThrow(
                () -> new BankAccountNotFoundException(accountId));

        ownershipValidator.requireOwner(currentUserId, accountOwnerId,
                () -> new BankAccountNotFoundException(accountId));

        Sort sort = getSortMethod(sortingMethod);

        Pageable sortedPageable = PageRequest.of(pageable.getPageNumber(),
                pageable.getPageSize(), sort);

        if (direction == TransactionDirection.FROM) {
            return transactionRepository.findByFromAccount_Id(accountId, sortedPageable)
                    .map(TransactionMapper::toResponse);
        }

        if (direction == TransactionDirection.TO) {
            return transactionRepository.findByToAccount_Id(accountId, sortedPageable)
                    .map(TransactionMapper::toResponse);
        }

        return transactionRepository
                .findByFromAccount_IdOrToAccount_Id(
                        accountId,
                        accountId,
                        sortedPageable
                ).map(TransactionMapper::toResponse);
    }

    @Transactional
    public TransactionResponse transfer(
            long currentUserId,
            long fromAccountId,
            long toAccountId,
            BigDecimal amount,
            String idempotencyKey
    ) {
        amount = Validation.validateMoney(amount);
        idempotencyKey = Validation.validateIdempotencyKey(idempotencyKey);

        if (fromAccountId == toAccountId){
            throw new InvalidInputException("Bank accounts cannot be the same");
        }

        long fromAccountOwnerId = bankAccountRepository.findOwnerIdByAccountId(fromAccountId)
                .orElseThrow(() -> new BankAccountNotFoundException(fromAccountId));

        ownershipValidator.requireOwner(currentUserId, fromAccountOwnerId,
                () -> new BankAccountNotFoundException(fromAccountId));

        // First check of idempotency key, that is optional
        // Exists only for optimization purpose - to prevent from expensive pessimistic locking of the
        // transaction when the one with the same key already exists
        Optional<Transaction> existingTransactionWithKey = transactionRepository.findByIdempotencyKey(idempotencyKey);

        if (existingTransactionWithKey.isPresent()){
            return handleExisting(existingTransactionWithKey.get(), fromAccountId, toAccountId, amount);
        }

        // Pessimistic locking by order to prevent deadlocks
        long firstId = Math.min(fromAccountId, toAccountId);
        long secondId = Math.max(fromAccountId, toAccountId);

        BankAccount firstAccount = bankAccountRepository
                .findByIdForUpdate(firstId)
                .orElseThrow(
                        () -> new BankAccountNotFoundException(firstId)
                );

        BankAccount secondAccount = bankAccountRepository
                .findByIdForUpdate(secondId)
                .orElseThrow(
                        () -> new BankAccountNotFoundException(secondId)
                );

        BankAccount fromAccount = fromAccountId == firstId ? firstAccount : secondAccount;
        BankAccount toAccount = toAccountId == firstId ? firstAccount : secondAccount;

        //Second check of idempotency key that is crucial after the locking
        existingTransactionWithKey = transactionRepository.findByIdempotencyKey(idempotencyKey);

        if (existingTransactionWithKey.isPresent()){
            return handleExisting(existingTransactionWithKey.get(), fromAccountId, toAccountId, amount);
        }

        transferLimitService.validateDailyTransferLimit(fromAccount, amount);

        fromAccount.withdraw(amount);
        toAccount.deposit(amount);

        Transaction transaction = new Transaction(
                TransactionType.TRANSFER,
                fromAccount,
                toAccount,
                amount,
                LocalDateTime.now(clock),
                idempotencyKey
        );

        try{
            return TransactionMapper
                    .toResponse(transactionRepository.saveAndFlush(transaction));
        } catch (DataIntegrityViolationException e){
            if (Validation.isConstraintViolation(e, "uk_transactions_idempotency_key")){
                throw new IdempotencyKeyConflictException("Idempotency key was already used for another transfer");
            }

            throw e;
        }
    }

    @Transactional
    public TransactionResponse withdraw(long currentUserId, long fromAccountId, BigDecimal amount, String idempotencyKey){
        amount = Validation.validateMoney(amount);
        idempotencyKey = Validation.validateIdempotencyKey(idempotencyKey);

        long fromAccountOwnerId = bankAccountRepository.findOwnerIdByAccountId(fromAccountId).orElseThrow(
                () -> new BankAccountNotFoundException(fromAccountId));

        ownershipValidator.requireOwner(currentUserId, fromAccountOwnerId,
                () -> new BankAccountNotFoundException(fromAccountId));

        // First check of idempotency key, that is optional
        // Exists only for optimization purpose - to prevent from expensive pessimistic locking of the
        // transaction when the one with the same key already exists
        Optional<Transaction> existingTransactionWithKey = transactionRepository.findByIdempotencyKey(idempotencyKey);

        if (existingTransactionWithKey.isPresent()){
            return handleExisting(existingTransactionWithKey.get(), fromAccountId, null, amount);
        }

        BankAccount bankAccount = bankAccountRepository.findByIdForUpdate(fromAccountId)
                .orElseThrow(() -> new BankAccountNotFoundException(fromAccountId));


        //Second check of idempotency key that is crucial after the locking
        existingTransactionWithKey = transactionRepository.findByIdempotencyKey(idempotencyKey);

        if (existingTransactionWithKey.isPresent()){
            return handleExisting(existingTransactionWithKey.get(), fromAccountId, null, amount);
        }

        transferLimitService.validateDailyTransferLimit(bankAccount, amount);

        bankAccount.withdraw(amount);

        Transaction transaction = new Transaction(
                TransactionType.WITHDRAWAL,
                bankAccount,
                null,
                amount,
                LocalDateTime.now(clock),
                idempotencyKey
        );

        try {
            return TransactionMapper.toResponse(transactionRepository.saveAndFlush(transaction));
        } catch (DataIntegrityViolationException e){
            if (Validation.isConstraintViolation(e, "uk_transactions_idempotency_key")){
                throw new IdempotencyKeyConflictException("Idempotency key was already used for another transfer");
            }

            throw e;
        }
    }

    @Transactional
    public TransactionResponse deposit(long currentUserId, long toAccountId, BigDecimal amount, String idempotencyKey){
        amount = Validation.validateMoney(amount);
        idempotencyKey = Validation.validateIdempotencyKey(idempotencyKey);

        long toAccountOwnerId = bankAccountRepository.findOwnerIdByAccountId(toAccountId).orElseThrow(
                () -> new BankAccountNotFoundException(toAccountId));

        ownershipValidator.requireOwner(currentUserId, toAccountOwnerId,
                () -> new BankAccountNotFoundException(toAccountId));

        // First check of idempotency key, that is optional
        // Exists only for optimization purpose - to prevent from expensive pessimistic locking of the
        // transaction when the one with the same key already exists
        Optional<Transaction> existingTransactionWithKey = transactionRepository.findByIdempotencyKey(idempotencyKey);

        if (existingTransactionWithKey.isPresent()){
            return handleExisting(existingTransactionWithKey.get(), null, toAccountId, amount);
        }

        BankAccount bankAccount = bankAccountRepository.findByIdForUpdate(toAccountId)
                .orElseThrow(() -> new BankAccountNotFoundException(toAccountId));


        //Second check of idempotency key that is crucial after the locking
        existingTransactionWithKey = transactionRepository.findByIdempotencyKey(idempotencyKey);

        if (existingTransactionWithKey.isPresent()){
            return handleExisting(existingTransactionWithKey.get(), null, toAccountId, amount);
        }

        bankAccount.deposit(amount);

        Transaction transaction = new Transaction(
                TransactionType.DEPOSIT,
                null,
                bankAccount,
                amount,
                LocalDateTime.now(clock),
                idempotencyKey
        );

        try {
            return TransactionMapper.toResponse(transactionRepository.saveAndFlush(transaction));
        } catch (DataIntegrityViolationException e){
            if (Validation.isConstraintViolation(e, "uk_transactions_idempotency_key")){
                throw new IdempotencyKeyConflictException("Idempotency key was already used for another transfer");
            }

            throw e;
        }
    }

    private Sort getSortMethod(TransactionSortingMethod method){
        if (method == null){
            return Sort.by(Sort.Direction.DESC, "createdAt", "id");
        }

        return switch (method){
            case CREATED_AT_ASC ->  Sort.by(Sort.Direction.ASC, "createdAt", "id");
            case CREATED_AT_DESC -> Sort.by(Sort.Direction.DESC, "createdAt", "id");
            case AMOUNT_DESC -> Sort.by(Sort.Direction.DESC, "amount", "id");
            case AMOUNT_ASC -> Sort.by(Sort.Direction.ASC, "amount", "id");
        };
    }

    private Long getAccountIdOrNull(BankAccount account) {
        return account == null ? null : account.getId();
    }

    private boolean matchesRequest(
            Transaction transaction,
            Long fromId,
            Long toId,
            BigDecimal amount
    ) {
        return Objects.equals(getAccountIdOrNull(transaction.getFromAccount()), fromId) &&
                Objects.equals(getAccountIdOrNull(transaction.getToAccount()), toId) &&
                transaction.getAmount().compareTo(amount) == 0;
    }

    // If the transactions with the same idempotency key are similar than will return it, otherwise - eexception
    private TransactionResponse handleExisting(Transaction transaction, Long fromAccountId, Long toAccountId, BigDecimal amount){
        if (!matchesRequest(transaction, fromAccountId, toAccountId, amount)){
            throw new IdempotencyKeyConflictException("Idempotency key was already used for another transfer");
        }

        return TransactionMapper.toResponse(transaction);
    }
}
