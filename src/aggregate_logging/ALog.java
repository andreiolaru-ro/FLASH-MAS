package aggregate_logging;

import java.util.HashMap;
import java.util.Map;

import net.xqhs.flash.core.Entity;
import net.xqhs.util.logging.Logger;
import net.xqhs.util.logging.Logger.Level;
import net.xqhs.util.logging.UnitComponent;

/**
 * Logs messages and also counts them, so that a summary can be printed at the end (e.g. at the end of a simulation).
 * <p>
 * Messages are grouped by {@link LogAggregate} (a category). In each category, messages with the same text are
 * counted together in a {@link MessageSummary}.
 * <p>
 * To log a message, use:
 * <ul>
 * <li>{@link #li(LogAggregate, Entity, Logger, String, Object...)} - for a given category;
 * <li>{@link #li(Entity, Logger, String, Object...)} - for {@link DefaultAggregate#INFO};
 * <li>{@link #lw(Entity, Logger, String, Object...)} - for {@link DefaultAggregate#WARNING};
 * <li>{@link #le(Entity, Logger, String, Object...)} - for {@link DefaultAggregate#ERROR}.
 * </ul>
 * To print the summary, use {@link #printLog(Logger, LogAggregate)} or {@link #printAllLogs(Logger)}. To reset the
 * counts, use {@link #clearLog(LogAggregate)} or {@link #clearAllLogs()}.
 */
public class ALog {
    /**
     * If <code>true</code>, messages are also printed when they are logged, not only counted.
     */
	protected static boolean												NORMAL_OUTPUT	= true;
    /**
     * The logger used when no logger is given (when it is <code>null</code>).
     */
    protected static final UnitComponent DefaultLogger = new UnitComponent("agr-log");
    /**
     * All the counted messages: for each {@link LogAggregate}, a {@link MessageSummary} for each message text.
     */
	protected static final Map<LogAggregate, Map<String, MessageSummary>>	logs			= new HashMap<>();

    /**
     * Logs a message in the given {@link LogAggregate}. If {@link #NORMAL_OUTPUT} is <code>true</code>, the message is
     * also printed as info.
     *
     * @param log
     *            - the {@link LogAggregate} to count the message in; if <code>null</code>, the message is printed
     *            but not counted.
     * @param entity
     *            - the {@link Entity} that logs the message; can be <code>null</code>.
     * @param logger
     *            - the {@link Logger} to print with; if <code>null</code>, {@link #DefaultLogger} is used.
     * @param msg
     *            - the message, with <code>[]</code> where the arguments go; if <code>null</code>, nothing happens.
     * @param args
     *            - the values that replace the <code>[]</code> in the message; can be <code>null</code>.
     */
    public static void li(LogAggregate log, Entity<?> entity, Logger logger, String msg, Object... args) {
        log(Level.INFO, log, entity, logger, msg, args);
    }

    /**
     * Does the actual work for {@link #li(LogAggregate, Entity, Logger, String, Object...)},
     * {@link #li(Entity, Logger, String, Object...)}, {@link #lw(Entity, Logger, String, Object...)} and
     * {@link #le(Entity, Logger, String, Object...)}: counts the message in the given {@link LogAggregate} and, if
     * {@link #NORMAL_OUTPUT} is <code>true</code>, prints it with the name of the entity in front.
     *
     * @param level
     *            - {@link Level#ERROR} to print the message as an error, {@link Level#WARN} as a warning, anything
     *            else as info.
     * @param log
     *            - the {@link LogAggregate} to count the message in; if <code>null</code>, the message is printed
     *            but not counted.
     * @param entity
     *            - the {@link Entity} that logs the message; can be <code>null</code>.
     * @param logger
     *            - the {@link Logger} to print with; if <code>null</code>, {@link #DefaultLogger} is used.
     * @param msg
     *            - the message, with <code>[]</code> where the arguments go; if <code>null</code>, nothing happens.
     * @param args
     *            - the values that replace the <code>[]</code> in the message; can be <code>null</code>.
     */
    protected static void log(Level level, LogAggregate log, Entity<?> entity, Logger logger, String msg, Object... args) {
        if (msg == null)
            return;
        Object[] values = args != null ? args : new Object[0];
        if (log != null) {
            Map<String, MessageSummary> logMap = logs.computeIfAbsent(log, k -> new HashMap<>());
            MessageSummary summary = logMap.computeIfAbsent(msg, k -> new MessageSummary(msg, values.length));
            summary.register(entity, values);
        }
		if(NORMAL_OUTPUT) {
            Logger out = logger != null ? logger : DefaultLogger;
            Object[] allArgs = new Object[values.length + 1];
            allArgs[0] = entity != null ? entity.getName() != null ? entity.getName() : entity.toString() : "<null>";
            System.arraycopy(values, 0, allArgs, 1, values.length);
            switch (level != null ? level : Level.TRACE) {
                case ERROR:
                    out.le("[] " + msg, allArgs);
                    break;
                case WARN:
                    out.lw("[] " + msg, allArgs);
                    break;
                default:
                    out.li("[] " + msg, allArgs);
                    break;
            }
        }
    }

    /**
     * Logs a message in {@link DefaultAggregate#INFO}. If {@link #NORMAL_OUTPUT} is <code>true</code>, the message is
     * also printed as info.
     *
     * @param entity
     *            - the {@link Entity} that logs the message; can be <code>null</code>.
     * @param logger
     *            - the {@link Logger} to print with; if <code>null</code>, {@link #DefaultLogger} is used.
     * @param msg
     *            - the message, with <code>[]</code> where the arguments go; if <code>null</code>, nothing happens.
     * @param args
     *            - the values that replace the <code>[]</code> in the message; can be <code>null</code>.
     */
    public static void li(Entity<?> entity, Logger logger, String msg, Object... args) {
        log(Level.INFO, DefaultAggregate.INFO, entity, logger, msg, args);
    }

    /**
     * Logs a message in {@link DefaultAggregate#WARNING}. If {@link #NORMAL_OUTPUT} is <code>true</code>, the message
     * is also printed as a warning.
     *
     * @param entity
     *            - the {@link Entity} that logs the message; can be <code>null</code>.
     * @param logger
     *            - the {@link Logger} to print with; if <code>null</code>, {@link #DefaultLogger} is used.
     * @param msg
     *            - the message, with <code>[]</code> where the arguments go; if <code>null</code>, nothing happens.
     * @param args
     *            - the values that replace the <code>[]</code> in the message; can be <code>null</code>.
     */
    public static void lw(Entity<?> entity, Logger logger, String msg, Object... args) {
        log(Level.WARN, DefaultAggregate.WARNING, entity, logger, msg, args);
    }

    /**
     * Logs a message in {@link DefaultAggregate#ERROR}. If {@link #NORMAL_OUTPUT} is <code>true</code>, the message is
     * also printed as an error.
     *
     * @param entity
     *            - the {@link Entity} that logs the message; can be <code>null</code>.
     * @param logger
     *            - the {@link Logger} to print with; if <code>null</code>, {@link #DefaultLogger} is used.
     * @param msg
     *            - the message, with <code>[]</code> where the arguments go; if <code>null</code>, nothing happens.
     * @param args
     *            - the values that replace the <code>[]</code> in the message; can be <code>null</code>.
     */
    public static void le(Entity<?> entity, Logger logger, String msg, Object... args) {
        log(Level.ERROR, DefaultAggregate.ERROR, entity, logger, msg, args);
    }

    /**
     * Prints the summary of the given {@link LogAggregate}: one line for each message, made by
     * {@link MessageSummary#printSummary(Logger)}. Does nothing if the {@link LogAggregate} is <code>null</code> or
     * has no messages.
     *
     * @param logger
     *            - the {@link Logger} to print with; if <code>null</code>, {@link #DefaultLogger} is used.
     * @param log
     *            - the {@link LogAggregate} to print.
     */
    public static void printLog(Logger logger, LogAggregate log) {
        if (log == null)
            return;

        Map<String, MessageSummary> logMap = logs.get(log);
        if (logMap == null)
            return;

        Logger out = logger != null ? logger : DefaultLogger;
        for (MessageSummary summary : logMap.values()) {
            summary.printSummary(out);
        }
    }

    /**
     * Prints the summary of every {@link LogAggregate}, each one under its name, as in
     * {@link #printLog(Logger, LogAggregate)}.
     *
     * @param logger
     *            - the {@link Logger} to print with; if <code>null</code>, {@link #DefaultLogger} is used.
     */
    public static void printAllLogs(Logger logger) {
        Logger out = logger != null ? logger : DefaultLogger;
        for (Map.Entry<LogAggregate, Map<String, MessageSummary>> entry : logs.entrySet()) {
            LogAggregate log = entry.getKey();
            Map<String, MessageSummary> logMap = entry.getValue();
            out.li("-----" + log.name() + "-----");

            for (MessageSummary summary : logMap.values()) {
                summary.printSummary(out);
            }
        }
    }

    /**
     * Sets the counts of the given {@link LogAggregate} back to zero, using {@link MessageSummary#clear()}. Does
     * nothing if the {@link LogAggregate} is <code>null</code> or has no messages.
     *
     * @param log
     *            - the {@link LogAggregate} to reset.
     */
    public static void clearLog(LogAggregate log) {
        if (log == null) return;

        Map<String, MessageSummary> logMap = logs.get(log);
        if (logMap == null) return;

        for (MessageSummary summary : logMap.values()) {
            summary.clear();
        }
    }

    /**
     * Sets the counts of every {@link LogAggregate} back to zero, as in {@link #clearLog(LogAggregate)}.
     */
    public static void clearAllLogs() {
        for (Map<String, MessageSummary> logMap : logs.values()) {
            for (MessageSummary summary : logMap.values()) {
                summary.clear();
            }
        }
    }
}
