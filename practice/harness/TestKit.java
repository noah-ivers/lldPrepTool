import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tiny dependency-free test runner shared by every problem's hidden Harness.
 * Usage: java Harness run|submit
 *   run    -> only cases registered with sample=true
 *   submit -> every case (core, edge, concurrency)
 * Each result is printed as a single "@@CASE" line that the backend parses.
 */
public final class TestKit {
    public interface Body { void run() throws Exception; }
    public interface IndexedBody { void run(int index) throws Exception; }

    private static final class Case {
        final String category, name; final boolean sample; final Body body;
        Case(String category, String name, boolean sample, Body body) {
            this.category = category; this.name = name; this.sample = sample; this.body = body;
        }
    }

    private static final List<Case> CASES = new ArrayList<>();
    private static final long CASE_TIMEOUT_MS = 8000;

    private TestKit() {}

    public static void add(String category, String name, boolean sample, Body body) {
        CASES.add(new Case(category, name, sample, body));
    }

    public static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void eq(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " (expected: " + expected + ", actual: " + actual + ")");
        }
    }

    public static void throwsEx(Class<? extends Throwable> type, String message, Body body) {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return;
            throw new AssertionError(message + " (expected " + type.getSimpleName() + " but got " + t + ")");
        }
        throw new AssertionError(message + " (expected " + type.getSimpleName() + " but nothing was thrown)");
    }

    /** Runs task(i) on `threads` threads released at the same instant; rethrows the first failure. */
    public static void parallel(int threads, IndexedBody task) throws Exception {
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            Thread t = new Thread(() -> {
                ready.countDown();
                try {
                    go.await();
                    task.run(idx);
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                } finally {
                    done.countDown();
                }
            });
            t.setDaemon(true);
            t.start();
        }
        ready.await();
        go.countDown();
        if (!done.await(CASE_TIMEOUT_MS - 1500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            throw new AssertionError("worker threads did not finish (deadlock or livelock?)");
        }
        Throwable f = failure.get();
        if (f instanceof Exception) throw (Exception) f;
        if (f != null) throw new RuntimeException(f);
    }

    public static void main(String[] args, Runnable registerCases) {
        registerCases.run();
        boolean submit = args.length > 0 && args[0].equals("submit");
        for (Case c : CASES) {
            if (!submit && !c.sample) continue;
            runCase(c);
        }
        System.out.flush();
        System.exit(0);
    }

    private static void runCase(Case c) {
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try { c.body.run(); } catch (Throwable e) { error.set(e); }
        }, "case-" + c.name);
        t.setDaemon(true);
        t.start();
        try { t.join(CASE_TIMEOUT_MS); } catch (InterruptedException ignored) { }
        String status = "PASS";
        String detail = "";
        if (t.isAlive()) {
            status = "FAIL";
            detail = "Timed out after " + (CASE_TIMEOUT_MS / 1000) + "s (infinite loop, deadlock, or far too slow)";
        } else if (error.get() != null) {
            status = "FAIL";
            detail = describe(error.get());
        }
        System.out.println("@@CASE\t" + c.category + "\t" + status + "\t" + c.name + "\t" + detail.replace('\n', ' ').replace('\t', ' '));
    }

    private static String describe(Throwable e) {
        if (e instanceof AssertionError) return String.valueOf(e.getMessage());
        StringBuilder sb = new StringBuilder(e.toString());
        for (StackTraceElement el : e.getStackTrace()) {
            String cn = el.getClassName();
            if (cn.startsWith("java.") || cn.startsWith("jdk.") || cn.startsWith("TestKit") || cn.startsWith("Harness")) continue;
            sb.append(" at ").append(el);
            break;
        }
        return sb.toString();
    }
}
