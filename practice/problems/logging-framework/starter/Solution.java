import java.util.*;

/*
 * LOGGING FRAMEWORK
 * -----------------
 * Build a small log4j/slf4j-style framework. The hidden tests use ONLY:
 *   - the provided types below (Level, LogRecord, LogAppender) - do not change them,
 *   - LoggerFactory.getLogger / LoggerFactory.reset and the public methods of Logger.
 * Keep those signatures. Add any other package-private top-level types to this file
 * (formatters, filters, async dispatch, ... are all fair game for extensibility).
 *
 * Contract
 *  - Levels are ordered DEBUG < INFO < WARN < ERROR. A logger emits a message only if
 *    level >= its EFFECTIVE level.
 *  - Loggers are named hierarchically by dots: "app.db.pool" -> parent "app.db" -> parent "app" -> root "".
 *    getLogger returns the SAME instance for the same name; getLogger("") is the root logger;
 *    getLogger(null) -> IllegalArgumentException.
 *  - The root logger's level defaults to INFO. effectiveLevel() is the logger's own level if set,
 *    otherwise the nearest ancestor's own level (this must keep working if a parent logger is
 *    configured / created AFTER its child). setLevel(null) clears the own level (inherit again).
 *  - Appenders: addAppender(a) registers a (adding the same instance twice registers it once;
 *    null -> IllegalArgumentException). removeAppender removes it.
 *  - Delivery ("additivity"): a record is delivered to the appenders of the logger it was logged on,
 *    then to the appenders of each ancestor up to the root - each appender instance gets it once per call
 *    even if registered at several levels. Only the ORIGINATING logger's effective level is checked.
 *    LogRecord.loggerName is the originating logger's name. Message null is logged as "null".
 *  - An appender that throws must never break the caller or stop other appenders from receiving the record.
 *  - Appenders are not required to be thread-safe: the framework must never invoke the same appender
 *    from two threads at the same time. Logging, addAppender and removeAppender must be safe to call concurrently.
 *  - LoggerFactory.reset() forgets every logger (used by tests to isolate cases).
 */
enum Level { DEBUG, INFO, WARN, ERROR }

final class LogRecord {
    public final Level level;
    public final String loggerName;
    public final String message;
    public final long timestampMillis;

    public LogRecord(Level level, String loggerName, String message, long timestampMillis) {
        this.level = level;
        this.loggerName = loggerName;
        this.message = message;
        this.timestampMillis = timestampMillis;
    }
}

interface LogAppender {
    void append(LogRecord record);
}

class LoggerFactory {

    public static Logger getLogger(String name) {
        throw new UnsupportedOperationException("TODO");
    }

    public static void reset() {
        throw new UnsupportedOperationException("TODO");
    }
}

class Logger {

    public String name() {
        throw new UnsupportedOperationException("TODO");
    }

    public void setLevel(Level level) {
        throw new UnsupportedOperationException("TODO");
    }

    public Level effectiveLevel() {
        throw new UnsupportedOperationException("TODO");
    }

    public boolean isEnabled(Level level) {
        throw new UnsupportedOperationException("TODO");
    }

    public void addAppender(LogAppender appender) {
        throw new UnsupportedOperationException("TODO");
    }

    public void removeAppender(LogAppender appender) {
        throw new UnsupportedOperationException("TODO");
    }

    public void debug(String message) { throw new UnsupportedOperationException("TODO"); }
    public void info(String message) { throw new UnsupportedOperationException("TODO"); }
    public void warn(String message) { throw new UnsupportedOperationException("TODO"); }
    public void error(String message) { throw new UnsupportedOperationException("TODO"); }
}
