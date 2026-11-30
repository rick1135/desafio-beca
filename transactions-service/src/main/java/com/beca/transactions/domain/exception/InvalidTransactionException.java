package com.beca.transactions.domain.exception;

import java.util.Map;

public class InvalidTransactionException extends IllegalArgumentException {
    private final Map<String, String> details;

    public InvalidTransactionException(String message) {
        this(message, Map.of());
    }

    public InvalidTransactionException(String message, Map<String, String> details) {
        super(message);
        this.details = Map.copyOf(details);
    }

    public Map<String, String> getDetails() {
        return details;
    }
}
