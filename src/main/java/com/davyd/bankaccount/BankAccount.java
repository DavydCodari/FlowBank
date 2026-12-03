package com.davyd.bankaccount;

import com.davyd.transaction.exception.InsufficientFundsException;
import com.davyd.bankaccount.exception.InvalidAccountStatusException;
import com.davyd.bankaccount.exception.MaximumBalanceExceededException;
import com.davyd.user.User;
import com.davyd.common.util.Validation;
import jakarta.persistence.*;

import java.math.BigDecimal;

@Entity
@Table(name = "bank_accounts")
public class BankAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balance;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AccountStatus status;

    // Applies to a rolling 24-hour window, not a calendar day
    @Column(name = "daily_outgoing_limit", nullable = false, precision = 19, scale = 2)
    private BigDecimal dailyOutgoingLimit;

    // Prevents lost updates by detecting concurrent modifications
    @Version
    @Column(nullable = false)
    private Long version;

    // Changing this default may break tests
    public static final BigDecimal DEFAULT_DAILY_OUTGOING_LIMIT = new BigDecimal("1000.00");
    public static final BigDecimal MAXIMUM_BALANCE = new BigDecimal("99999999999999999.99");

    protected BankAccount() {
    }

    public BankAccount(User owner) {
        this.owner = owner;
        this.balance = BigDecimal.ZERO;
        this.status = AccountStatus.ACTIVE;
        this.dailyOutgoingLimit = DEFAULT_DAILY_OUTGOING_LIMIT;
    }

    public Long getId() {
        return id;
    }

    public User getOwner() {
        return owner;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public BigDecimal getDailyOutgoingLimit() {
        return dailyOutgoingLimit;
    }

    public void deposit(BigDecimal amount) {
        validateActive();
        BigDecimal newBalance = balance.add(Validation.validateMoney(amount));
        if (newBalance.compareTo(MAXIMUM_BALANCE) > 0) {
            throw new MaximumBalanceExceededException();
        }
        balance = newBalance;
    }

    public void withdraw(BigDecimal amount) {
        validateActive();
        amount = Validation.validateMoney(amount);

        if (balance.compareTo(amount) < 0) {
            throw new InsufficientFundsException();
        }

        balance = balance.subtract(amount);
    }

    private void validateActive() {
        if (status != AccountStatus.ACTIVE) {
            throw new InvalidAccountStatusException("Bank account must be active to perform operations");
        }
    }

    public AccountStatus getStatus() {
        return status;
    }

    public void blockAccount() {
        if (status != AccountStatus.ACTIVE) {
            throw new InvalidAccountStatusException("Only active account can be blocked");
        }

        status = AccountStatus.BLOCKED;
    }

    public void unblockAccount() {
        if (status != AccountStatus.BLOCKED) {
            throw new InvalidAccountStatusException("Only blocked account can be unblocked");
        }

        status = AccountStatus.ACTIVE;
    }

    public void closeAccount() {
        if (status == AccountStatus.CLOSED) {
            throw new InvalidAccountStatusException("Account is already closed");
        } else if (balance.compareTo(BigDecimal.ZERO) != 0){
            throw new InvalidAccountStatusException("To close the account it needs to have 0 on balance");
        }

        status = AccountStatus.CLOSED;
    }

    public void changeDailyOutgoingLimit(BigDecimal newLimit){
        Validation.validateMoney(newLimit);

        if (status != AccountStatus.ACTIVE){
            throw new InvalidAccountStatusException("Account must be active to change daily outgoing limit");
        }

        dailyOutgoingLimit = newLimit;
    }
}
