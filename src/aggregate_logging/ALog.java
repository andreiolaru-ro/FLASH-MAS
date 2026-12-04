package aggregate_logging;

import java.util.HashMap;
import java.util.Map;

import net.xqhs.flash.core.Entity;
import net.xqhs.util.logging.Logger;
import net.xqhs.util.logging.Logger.Level;
import net.xqhs.util.logging.UnitComponent;

public class ALog {
	protected static boolean												NORMAL_OUTPUT	= true;
    protected static final UnitComponent DefaultLogger = new UnitComponent("agr-log");
	protected static final Map<LogAggregate, Map<String, MessageSummary>>	logs			= new HashMap<>();

    public static void li(LogAggregate log, Entity<?> entity, Logger logger, String msg, Object... args) {
        log(Level.INFO, log, entity, logger, msg, args);
    }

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
            if (level == Level.ERROR)
                out.le("[] " + msg, allArgs);
            else if (level == Level.WARN)
                out.lw("[] " + msg, allArgs);
            else
                out.li("[] " + msg, allArgs);
        }
    }

    public static void li(Entity<?> entity, Logger logger, String msg, Object... args) {
        log(Level.INFO, DefaultAggregate.INFO, entity, logger, msg, args);
    }

    public static void lw(Entity<?> entity, Logger logger, String msg, Object... args) {
        log(Level.WARN, DefaultAggregate.WARNING, entity, logger, msg, args);
    }

    public static void le(Entity<?> entity, Logger logger, String msg, Object... args) {
        log(Level.ERROR, DefaultAggregate.ERROR, entity, logger, msg, args);
    }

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

    public static void clearLog(LogAggregate log) {
        if (log == null) return;

        Map<String, MessageSummary> logMap = logs.get(log);
        if (logMap == null) return;

        for (MessageSummary summary : logMap.values()) {
            summary.clear();
        }
    }

    public static void clearAllLogs() {
        for (Map<String, MessageSummary> logMap : logs.values()) {
            for (MessageSummary summary : logMap.values()) {
                summary.clear();
            }
        }
    }
}
