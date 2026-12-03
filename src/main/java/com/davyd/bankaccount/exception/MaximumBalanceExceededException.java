package com.davyd.bankaccount.exception;

public class MaximumBalanceExceededException extends RuntimeException {
    public MaximumBalanceExceededException() {
        super("The transaction would exceed the maximum account balance");
    }
}
