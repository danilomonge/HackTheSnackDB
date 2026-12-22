package de.pecus.api.services.nutrition;

/** The hourly allowance of calls to USDA / MyMemory is used up. */
public class UpstreamBudgetException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final long retryAfterSeconds;

    public UpstreamBudgetException(long retryAfterSeconds) {
        super("The service is busy. Please try again later.");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
