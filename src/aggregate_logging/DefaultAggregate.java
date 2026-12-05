package aggregate_logging;

/**
 * The standard categories of messages, like the usual log levels. {@link ALog#le}, {@link ALog#lw} and the
 * {@link ALog#li} version without a {@link LogAggregate} put messages in these categories automatically.
 */
public enum DefaultAggregate implements LogAggregate {
    /**
     * Errors: things that went wrong. Used by {@link ALog#le}.
     */
    ERROR,
    /**
     * Warnings: something unusual happened, but the program can continue. Used by {@link ALog#lw}.
     */
    WARNING,
    /**
     * Normal information. Used by {@link ALog#li} when no {@link LogAggregate} is given.
     */
    INFO,
    /**
     * Detailed information, useful for debugging. Not used automatically by {@link ALog}.
     */
    FINE
}
