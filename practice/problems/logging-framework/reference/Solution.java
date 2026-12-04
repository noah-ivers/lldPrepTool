import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

// Reference design: named logger hierarchy with eager ancestor creation, level inheritance,
// additive appenders, copy-on-write appender lists (cheap reads on the hot logging path),
// and per-appender mutual exclusion so appenders need not be thread-safe.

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
    private static final Map<String, Logger> LOGGERS = new HashMap<>();

    public static synchronized Logger getLogger(String name) {
        if (name == null) throw new IllegalArgumentException("name required");
        Logger existing = LOGGERS.get(name);
        if (existing != null) return existing;
        Logger parent = null;
        if (!name.isEmpty()) {
            int dot = name.lastIndexOf('.');
            parent = getLogger(dot < 0 ? "" : name.substring(0, dot));
        }
        Logger created = new Logger(name, parent);
        LOGGERS.put(name, created);
        return created;
    }

    public static synchronized void reset() {
        LOGGERS.clear();
    }
}

class Logger {
    private final String name;
    private final Logger parent;
    private volatile Level level;
    private final CopyOnWriteArrayList<LogAppender> appenders = new CopyOnWriteArrayList<>();

    Logger(String name, Logger parent) {
        this.name = name;
        this.parent = parent;
        if (parent == null) this.level = Level.INFO;
    }

    public String name() { return name; }

    public void setLevel(Level level) {
        if (level == null && parent == null) throw new IllegalArgumentException("root level cannot be cleared");
        this.level = level;
    }

    public Level effectiveLevel() {
        for (Logger l = this; l != null; l = l.parent) {
            Level own = l.level;
            if (own != null) return own;
        }
        return Level.INFO;
    }

    public boolean isEnabled(Level l) { return l.compareTo(effectiveLevel()) >= 0; }

    public void addAppender(LogAppender appender) {
        if (appender == null) throw new IllegalArgumentException("appender required");
        appenders.addIfAbsent(appender);
    }

    public void removeAppender(LogAppender appender) { appenders.remove(appender); }

    public void debug(String message) { log(Level.DEBUG, message); }
    public void info(String message) { log(Level.INFO, message); }
    public void warn(String message) { log(Level.WARN, message); }
    public void error(String message) { log(Level.ERROR, message); }

    private void log(Level lvl, String message) {
        if (!isEnabled(lvl)) return;
        LogRecord record = new LogRecord(lvl, name, String.valueOf(message), System.currentTimeMillis());
        Set<LogAppender> delivered = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Logger l = this; l != null; l = l.parent) {
            for (LogAppender a : l.appenders) {
                if (!delivered.add(a)) continue;
                synchronized (a) {
                    try {
                        a.append(record);
                    } catch (Exception ignored) {
                        // a faulty appender must not affect the caller or other appenders
                    }
                }
            }
        }
    }
}
