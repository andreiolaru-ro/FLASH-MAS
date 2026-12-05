package aggregate_logging;

/**
 * A category in which {@link ALog} counts messages. Each category has a name, which is printed above its summary by
 * {@link ALog#printAllLogs(net.xqhs.util.logging.Logger)}.
 * <p>
 * Categories are usually the values of an <code>enum</code> (see {@link Category} and {@link DefaultAggregate}),
 * because every <code>enum</code> value already has a {@link #name()} method.
 */
public interface LogAggregate {
    /**
     * @return the name of the category.
     */
    public String name();
}
