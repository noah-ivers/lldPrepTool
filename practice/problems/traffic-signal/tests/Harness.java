import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class Harness {
    public static void main(String[] args) {
        TestKit.main(args, Harness::register);
    }

    static void expect(TrafficSignalController c, Light ns, Light ew, String when) {
        for (Direction d : new Direction[]{Direction.NORTH, Direction.SOUTH})
            TestKit.eq(ns, c.lightFor(d), when + ": " + d);
        for (Direction d : new Direction[]{Direction.EAST, Direction.WEST})
            TestKit.eq(ew, c.lightFor(d), when + ": " + d);
    }

    static void register() {
        // ---- core ----
        TestKit.add("core", "starts with north-south green", true, () -> {
            TrafficSignalController c = new TrafficSignalController(3, 1);
            expect(c, Light.GREEN, Light.RED, "t=0");
        });
        TestKit.add("core", "full cycle, second by second (green=3, yellow=1)", true, () -> {
            TrafficSignalController c = new TrafficSignalController(3, 1);
            Light[][] expected = {
                {Light.GREEN, Light.RED}, {Light.GREEN, Light.RED}, {Light.GREEN, Light.RED}, {Light.YELLOW, Light.RED},
                {Light.RED, Light.GREEN}, {Light.RED, Light.GREEN}, {Light.RED, Light.GREEN}, {Light.RED, Light.YELLOW},
                {Light.GREEN, Light.RED}, {Light.GREEN, Light.RED}
            };
            for (int t = 0; t < expected.length; t++) {
                expect(c, expected[t][0], expected[t][1], "t=" + t);
                c.advance(1);
            }
        });
        TestKit.add("core", "advancing in one jump equals advancing step by step", true, () -> {
            for (int total = 0; total < 40; total++) {
                TrafficSignalController jump = new TrafficSignalController(4, 2), steps = new TrafficSignalController(4, 2);
                jump.advance(total);
                for (int i = 0; i < total; i++) steps.advance(1);
                TestKit.eq(steps.snapshot(), jump.snapshot(), "t=" + total);
            }
        });
        TestKit.add("core", "different durations", false, () -> {
            TrafficSignalController c = new TrafficSignalController(10, 3); // period 26
            c.advance(9);  expect(c, Light.GREEN, Light.RED, "t=9");
            c.advance(1);  expect(c, Light.YELLOW, Light.RED, "t=10");
            c.advance(3);  expect(c, Light.RED, Light.GREEN, "t=13");
            c.advance(10); expect(c, Light.RED, Light.YELLOW, "t=23");
            c.advance(3);  expect(c, Light.GREEN, Light.RED, "t=26 wraps");
        });
        TestKit.add("core", "the two axes are never both non-red", false, () -> {
            TrafficSignalController c = new TrafficSignalController(5, 2);
            for (int t = 0; t < 200; t++) {
                Map<Direction, Light> s = c.snapshot();
                boolean ns = s.get(Direction.NORTH) != Light.RED, ew = s.get(Direction.EAST) != Light.RED;
                TestKit.check(!(ns && ew), "conflicting greens at t=" + t + ": " + s);
                TestKit.eq(s.get(Direction.NORTH), s.get(Direction.SOUTH), "N/S agree at t=" + t);
                TestKit.eq(s.get(Direction.EAST), s.get(Direction.WEST), "E/W agree at t=" + t);
                c.advance(1);
            }
        });

        // ---- edge cases ----
        TestKit.add("edge", "huge advance values do not overflow or hang", false, () -> {
            TrafficSignalController c = new TrafficSignalController(3, 1); // period 8
            c.advance(Integer.MAX_VALUE);
            c.advance(Integer.MAX_VALUE); // total 4294967294 -> 4294967294 % 8 = 6
            expect(c, Light.RED, Light.GREEN, "t = 2*(2^31-1)");
        });
        TestKit.add("edge", "advance(0) is a no-op", false, () -> {
            TrafficSignalController c = new TrafficSignalController(2, 1);
            c.advance(2);
            Map<Direction, Light> before = c.snapshot();
            c.advance(0);
            TestKit.eq(before, c.snapshot(), "unchanged");
        });
        TestKit.add("edge", "invalid arguments", false, () -> {
            TestKit.throwsEx(IllegalArgumentException.class, "green 0", () -> new TrafficSignalController(0, 1));
            TestKit.throwsEx(IllegalArgumentException.class, "yellow 0", () -> new TrafficSignalController(1, 0));
            TestKit.throwsEx(IllegalArgumentException.class, "negative", () -> new TrafficSignalController(-1, -1));
            TrafficSignalController c = new TrafficSignalController(2, 1);
            TestKit.throwsEx(IllegalArgumentException.class, "negative advance", () -> c.advance(-1));
            TestKit.throwsEx(IllegalArgumentException.class, "null direction", () -> c.lightFor(null));
            TestKit.throwsEx(IllegalArgumentException.class, "null emergency", () -> c.emergency(null));
        });
        TestKit.add("edge", "minimum durations (1 and 1)", false, () -> {
            TrafficSignalController c = new TrafficSignalController(1, 1);
            expect(c, Light.GREEN, Light.RED, "t=0");
            c.advance(1); expect(c, Light.YELLOW, Light.RED, "t=1");
            c.advance(1); expect(c, Light.RED, Light.GREEN, "t=2");
            c.advance(1); expect(c, Light.RED, Light.YELLOW, "t=3");
            c.advance(1); expect(c, Light.GREEN, Light.RED, "t=4");
        });
        TestKit.add("edge", "emergency overrides lights and freezes the clock", false, () -> {
            TrafficSignalController c = new TrafficSignalController(3, 1);
            c.advance(5); // EW green
            c.emergency(Direction.NORTH);
            expect(c, Light.GREEN, Light.RED, "emergency from NORTH");
            c.advance(100);
            expect(c, Light.GREEN, Light.RED, "clock frozen");
            c.emergency(Direction.WEST);
            expect(c, Light.RED, Light.GREEN, "switched to the EW axis");
        });
        TestKit.add("edge", "clearing an emergency restarts that axis' green phase", false, () -> {
            TrafficSignalController c = new TrafficSignalController(3, 1);
            c.advance(3); // NS yellow
            c.emergency(Direction.EAST);
            c.clearEmergency();
            expect(c, Light.RED, Light.GREEN, "EW green restarts");
            c.advance(2); expect(c, Light.RED, Light.GREEN, "still green after 2s");
            c.advance(1); expect(c, Light.RED, Light.YELLOW, "yellow after full green");
            c.advance(1); expect(c, Light.GREEN, Light.RED, "NS next");
            c.emergency(Direction.SOUTH);
            c.advance(7);
            c.clearEmergency();
            expect(c, Light.GREEN, Light.RED, "NS green restarts");
            c.advance(3); expect(c, Light.YELLOW, Light.RED, "NS yellow after 3s");
        });
        TestKit.add("edge", "clearEmergency without emergency changes nothing", false, () -> {
            TrafficSignalController c = new TrafficSignalController(3, 1);
            c.advance(5);
            Map<Direction, Light> before = c.snapshot();
            c.clearEmergency();
            TestKit.eq(before, c.snapshot(), "unchanged");
            c.advance(2);
            expect(c, Light.RED, Light.YELLOW, "t=7 after 2 more seconds");
        });

        // ---- concurrency ----
        TestKit.add("concurrency", "concurrent advances are not lost", false, () -> {
            TrafficSignalController c = new TrafficSignalController(3, 1); // period 8
            TestKit.parallel(8, i -> { for (int n = 0; n < 1000; n++) c.advance(1); });
            expect(c, Light.GREEN, Light.RED, "8000 seconds = 1000 periods");
            TrafficSignalController d = new TrafficSignalController(3, 1);
            TestKit.parallel(8, i -> { for (int n = 0; n < 1000; n++) d.advance(1); if (i == 0) d.advance(5); });
            expect(d, Light.RED, Light.GREEN, "8005 seconds -> t=5");
        });
        TestKit.add("concurrency", "snapshots are always consistent while time advances", false, () -> {
            TrafficSignalController c = new TrafficSignalController(2, 1);
            AtomicInteger bad = new AtomicInteger();
            TestKit.parallel(6, i -> {
                if (i < 2) {
                    for (int n = 0; n < 20000; n++) { c.advance(1); if (n % 5000 == 0) { c.emergency(Direction.EAST); c.clearEmergency(); } }
                } else {
                    for (int n = 0; n < 20000; n++) {
                        Map<Direction, Light> s = c.snapshot();
                        boolean ns = s.get(Direction.NORTH) != Light.RED, ew = s.get(Direction.EAST) != Light.RED;
                        if ((ns && ew) || s.get(Direction.NORTH) != s.get(Direction.SOUTH) || s.get(Direction.EAST) != s.get(Direction.WEST)) bad.incrementAndGet();
                    }
                }
            });
            TestKit.eq(0, bad.get(), "inconsistent snapshots observed");
        });
    }
}
