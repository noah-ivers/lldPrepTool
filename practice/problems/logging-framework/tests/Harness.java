import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class Harness {
    public static void main(String[] args) {
        TestKit.main(args, Harness::register);
    }

    static class Capture implements LogAppender {
        final List<LogRecord> records = new ArrayList<>();
        public synchronized void append(LogRecord r) { records.add(r); }
        synchronized int size() { return records.size(); }
        synchronized List<String> messages() {
            List<String> m = new ArrayList<>();
            for (LogRecord r : records) m.add(r.message);
            return m;
        }
    }

    static void fresh() { LoggerFactory.reset(); }

    static void register() {
        // ---- core ----
        TestKit.add("core", "default level is INFO and records carry level/name/message", true, () -> {
            fresh();
            Logger log = LoggerFactory.getLogger("app");
            Capture c = new Capture();
            log.addAppender(c);
            long before = System.currentTimeMillis();
            log.debug("hidden");
            log.info("shown");
            log.error("boom");
            TestKit.eq(Arrays.asList("shown", "boom"), c.messages(), "only INFO and above");
            LogRecord r = c.records.get(0);
            TestKit.eq(Level.INFO, r.level, "level");
            TestKit.eq("app", r.loggerName, "logger name");
            TestKit.check(r.timestampMillis >= before && r.timestampMillis <= System.currentTimeMillis(), "timestamp is now-ish");
        });
        TestKit.add("core", "setLevel filters messages", true, () -> {
            fresh();
            Logger log = LoggerFactory.getLogger("app");
            Capture c = new Capture();
            log.addAppender(c);
            log.setLevel(Level.WARN);
            log.info("no"); log.warn("yes");
            TestKit.eq(Arrays.asList("yes"), c.messages(), "WARN threshold");
            log.setLevel(Level.DEBUG);
            log.debug("now");
            TestKit.eq(Arrays.asList("yes", "now"), c.messages(), "DEBUG threshold");
        });
        TestKit.add("core", "appenders of ancestors receive child records once", true, () -> {
            fresh();
            Capture root = new Capture(), app = new Capture(), db = new Capture();
            LoggerFactory.getLogger("").addAppender(root);
            LoggerFactory.getLogger("app").addAppender(app);
            Logger dbLog = LoggerFactory.getLogger("app.db");
            dbLog.addAppender(db);
            dbLog.addAppender(app); // already reachable through the parent - must still be delivered once
            dbLog.info("query");
            TestKit.eq(1, root.size(), "root appender");
            TestKit.eq(1, app.size(), "app appender exactly once");
            TestKit.eq(1, db.size(), "db appender");
            TestKit.eq("app.db", root.records.get(0).loggerName, "originating logger name");
            LoggerFactory.getLogger("app").info("direct");
            TestKit.eq(2, root.size(), "root gets parent's records too");
            TestKit.eq(1, db.size(), "child appender does not receive parent records");
        });
        TestKit.add("core", "same name returns same instance", false, () -> {
            fresh();
            TestKit.check(LoggerFactory.getLogger("a.b") == LoggerFactory.getLogger("a.b"), "identity");
            TestKit.check(LoggerFactory.getLogger("a.b") != LoggerFactory.getLogger("a"), "different names differ");
            TestKit.eq("a.b", LoggerFactory.getLogger("a.b").name(), "name()");
        });
        TestKit.add("core", "levels are inherited from the nearest configured ancestor", false, () -> {
            fresh();
            Logger root = LoggerFactory.getLogger(""), a = LoggerFactory.getLogger("a"), ab = LoggerFactory.getLogger("a.b");
            TestKit.eq(Level.INFO, ab.effectiveLevel(), "default");
            root.setLevel(Level.ERROR);
            TestKit.eq(Level.ERROR, ab.effectiveLevel(), "from root");
            a.setLevel(Level.DEBUG);
            TestKit.eq(Level.DEBUG, ab.effectiveLevel(), "from parent");
            ab.setLevel(Level.WARN);
            TestKit.eq(Level.WARN, ab.effectiveLevel(), "own level wins");
            ab.setLevel(null);
            TestKit.eq(Level.DEBUG, ab.effectiveLevel(), "cleared -> inherit again");
        });
        TestKit.add("core", "parent configured after the child still applies", false, () -> {
            fresh();
            Logger child = LoggerFactory.getLogger("x.y.z");
            Capture c = new Capture();
            child.addAppender(c);
            LoggerFactory.getLogger("x").setLevel(Level.ERROR);
            child.warn("dropped");
            child.error("kept");
            TestKit.eq(Arrays.asList("kept"), c.messages(), "late parent config");
            TestKit.eq(Level.ERROR, LoggerFactory.getLogger("x.y").effectiveLevel(), "intermediate logger");
        });
        TestKit.add("core", "only the originating logger's level is checked", false, () -> {
            fresh();
            Capture c = new Capture();
            Logger parent = LoggerFactory.getLogger("p");
            parent.setLevel(Level.ERROR);
            parent.addAppender(c);
            Logger child = LoggerFactory.getLogger("p.c");
            child.setLevel(Level.DEBUG);
            child.debug("from child");
            TestKit.eq(Arrays.asList("from child"), c.messages(), "parent appender gets it even if parent level is higher");
        });

        // ---- edge cases ----
        TestKit.add("edge", "a failing appender does not affect others or the caller", false, () -> {
            fresh();
            Logger log = LoggerFactory.getLogger("app");
            Capture good = new Capture();
            log.addAppender(r -> { throw new IllegalStateException("disk full"); });
            log.addAppender(good);
            LoggerFactory.getLogger("").addAppender(r -> { throw new RuntimeException("root appender broke"); });
            log.info("hello");
            log.info("again");
            TestKit.eq(2, good.size(), "healthy appender still receives everything");
        });
        TestKit.add("edge", "appender registration rules", false, () -> {
            fresh();
            Logger log = LoggerFactory.getLogger("app");
            Capture c = new Capture();
            log.addAppender(c);
            log.addAppender(c);
            log.info("once");
            TestKit.eq(1, c.size(), "same instance registered once");
            log.removeAppender(c);
            log.info("after removal");
            TestKit.eq(1, c.size(), "removed appender gets nothing");
            log.removeAppender(c); // removing twice is harmless
            TestKit.throwsEx(IllegalArgumentException.class, "null appender", () -> log.addAppender(null));
        });
        TestKit.add("edge", "invalid logger names", false, () -> {
            fresh();
            TestKit.throwsEx(IllegalArgumentException.class, "null name", () -> LoggerFactory.getLogger(null));
            TestKit.eq("", LoggerFactory.getLogger("").name(), "root name");
        });
        TestKit.add("edge", "null message is logged as \"null\"", false, () -> {
            fresh();
            Logger log = LoggerFactory.getLogger("app");
            Capture c = new Capture();
            log.addAppender(c);
            log.info(null);
            TestKit.eq(Arrays.asList("null"), c.messages(), "null message");
        });
        TestKit.add("edge", "isEnabled mirrors the effective level", false, () -> {
            fresh();
            Logger log = LoggerFactory.getLogger("a.b");
            TestKit.check(!log.isEnabled(Level.DEBUG), "DEBUG off by default");
            TestKit.check(log.isEnabled(Level.INFO), "INFO on by default");
            LoggerFactory.getLogger("a").setLevel(Level.DEBUG);
            TestKit.check(log.isEnabled(Level.DEBUG), "inherits DEBUG");
        });
        TestKit.add("edge", "reset forgets previous configuration", false, () -> {
            fresh();
            LoggerFactory.getLogger("app").setLevel(Level.ERROR);
            Capture c = new Capture();
            LoggerFactory.getLogger("app").addAppender(c);
            fresh();
            Logger again = LoggerFactory.getLogger("app");
            TestKit.eq(Level.INFO, again.effectiveLevel(), "level reset");
            again.info("x");
            TestKit.eq(0, c.size(), "old appenders gone");
        });
        TestKit.add("edge", "logging with no appenders is a no-op", false, () -> {
            fresh();
            LoggerFactory.getLogger("lonely").error("nobody listens");
        });
        TestKit.add("edge", "order is preserved for a single thread", false, () -> {
            fresh();
            Logger log = LoggerFactory.getLogger("app");
            Capture c = new Capture();
            log.addAppender(c);
            List<String> expected = new ArrayList<>();
            for (int i = 0; i < 500; i++) { log.info("m" + i); expected.add("m" + i); }
            TestKit.eq(expected, c.messages(), "ordering");
        });

        // ---- concurrency ----
        TestKit.add("concurrency", "appenders are never entered concurrently and nothing is lost", false, () -> {
            fresh();
            Logger log = LoggerFactory.getLogger("svc");
            AtomicInteger inFlight = new AtomicInteger(), violations = new AtomicInteger();
            int[] plainCounter = {0}; // deliberately unsynchronised: only safe if the framework serialises calls
            log.addAppender(r -> {
                if (inFlight.incrementAndGet() > 1) violations.incrementAndGet();
                plainCounter[0]++;
                Thread.yield();
                inFlight.decrementAndGet();
            });
            TestKit.parallel(16, i -> { for (int n = 0; n < 500; n++) log.info("t" + i); });
            TestKit.eq(0, violations.get(), "concurrent appender entries");
            TestKit.eq(8000, plainCounter[0], "every record delivered exactly once");
        });
        TestKit.add("concurrency", "adding and removing appenders while logging is safe", false, () -> {
            fresh();
            Logger log = LoggerFactory.getLogger("churn");
            Capture stable = new Capture();
            log.addAppender(stable);
            TestKit.parallel(10, i -> {
                if (i < 2) {
                    for (int n = 0; n < 500; n++) {
                        Capture temp = new Capture();
                        log.addAppender(temp);
                        log.removeAppender(temp);
                    }
                } else {
                    for (int n = 0; n < 500; n++) log.info("m");
                }
            });
            TestKit.eq(4000, stable.size(), "stable appender saw every message");
        });
        TestKit.add("concurrency", "concurrent getLogger returns one instance per name", false, () -> {
            fresh();
            Set<Logger> seen = Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
            TestKit.parallel(32, i -> seen.add(LoggerFactory.getLogger("shared.name")));
            TestKit.eq(1, seen.size(), "single instance");
        });
    }
}
