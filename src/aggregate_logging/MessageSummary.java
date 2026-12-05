package aggregate_logging;

import net.xqhs.flash.core.Entity;
import net.xqhs.util.logging.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/**
 * Counts how many times one message was logged by {@link ALog}. There is one {@link MessageSummary} for each message
 * text in each {@link LogAggregate}.
 * <p>
 * It keeps:
 * <ul>
 * <li>how many times the message was logged (<i>actions</i>);
 * <li>how many different entities logged it (<i>entities</i>);
 * <li>for each <code>[]</code> placeholder in the message, how many different values it had (<i>entries</i>).
 * </ul>
 * {@link #printSummary(Logger)} prints all of this on one line, for example:
 * <code>[572 actions | 100 entities] sheep eats grass [150 entries] at coordinates [150 entries]</code>.
 */
public class MessageSummary {
    /**
     * The names of the entities that logged the message (each name only once).
     */
    private final Set<String> uniqueEntities = new HashSet<>();
    /**
     * For each argument of the message, the different values it had (as text).
     */
    private final ArrayList<Set<String>> uniqueFields = new ArrayList<>();
    /**
     * The text of the message, with <code>[]</code> placeholders for the arguments.
     */
    private final String msg;
    /**
     * How many times the message was logged.
     */
    private int callCount;

    /**
     * Creates an empty summary for a message.
     *
     * @param msg
     *            - the text of the message.
     * @param arguments
     *            - how many arguments the message has.
     */
    MessageSummary(String msg, int arguments) {
        this.msg = msg;
        for (int i = 0; i < arguments; i++)
            uniqueFields.add(new HashSet<>());
    }

    /**
     * Counts one more logging of the message: adds the entity and the values of the arguments. If there are more
     * arguments than expected, the extra ones are ignored.
     *
     * @param entity
     *            - the {@link Entity} that logged the message; if <code>null</code>, it is not counted as an entity.
     * @param args
     *            - the values of the arguments; the array must not be <code>null</code>, but it can contain
     *            <code>null</code> values.
     */
    public void register(Entity<?> entity, Object ...args) {
        if (entity != null)
            uniqueEntities.add(entity.getName());
        // Safely iterate to prevent IndexOutOfBoundsException if subsequent calls pass more arguments
        int fieldsToProcess = Math.min(args.length, uniqueFields.size());
        for (int i = 0; i < fieldsToProcess; i++)
            uniqueFields.get(i).add(String.valueOf(args[i]));
        callCount++;
    }

    /**
     * Prints the summary on one line: <code>[N actions | M entities]</code>, followed by the message, where each
     * <code>[]</code> is replaced by <code>[K entries]</code>, the number of different values of that argument.
     *
     * @param logger
     *            - the {@link Logger} to print with; must not be <code>null</code>.
     */
    public void printSummary(Logger logger) {
        logger.li("[" + callCount + " actions | " + uniqueEntities.size() + " entities] "
                + filledPlaceholders());
    }

    /**
     * Sets all the counts back to zero. The message itself is kept.
     */
    public void clear() {
        uniqueEntities.clear();
        for (Set<String> field : uniqueFields)
            field.clear();
        callCount = 0;
    }

    /**
     * @return the message, with each <code>[]</code> replaced by <code>[K entries]</code>, where K is the number of
     *         different values of that argument. If there are more <code>[]</code> than arguments, the extra ones are
     *         left as they are.
     */
    private String filledPlaceholders() {
        StringBuilder sb = new StringBuilder();
        int lastIndex = 0;

        for (Set<String> uniqueField : uniqueFields) {
            int bracketIndex = msg.indexOf("[]", lastIndex);

            // in case there are more arguments than placeholders
            if (bracketIndex == -1)
                break;

            sb.append(msg, lastIndex, bracketIndex);
            sb.append("[");
            sb.append(uniqueField.size());
            sb.append(" entries]");
            lastIndex = bracketIndex + 2;
        }

        if (lastIndex != msg.length())
            sb.append(msg, lastIndex, msg.length());

        return sb.toString();
    }
}
