import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class Harness {
    public static void main(String[] args) {
        TestKit.main(args, Harness::register);
    }

    static void register() {
        // ---- core (the first three are the "Run" samples) ----
        TestKit.add("core", "park a car and see availability drop", true, () -> {
            ParkingLot lot = new ParkingLot(1, 2, 1, 1);
            TestKit.eq(2, lot.availableSpots("CAR"), "initial car spots");
            String t = lot.park("CAR", "KA-01");
            TestKit.check(t != null, "ticket expected");
            TestKit.eq(1, lot.availableSpots("CAR"), "car spots after park");
            TestKit.eq(1, lot.availableSpots("BIKE"), "bike spots must be unaffected");
        });
        TestKit.add("core", "fees per vehicle type", true, () -> {
            ParkingLot lot = new ParkingLot(1, 1, 1, 1);
            TestKit.eq(60, lot.unpark(lot.park("CAR", "C1"), 3), "car 3h");
            TestKit.eq(20, lot.unpark(lot.park("BIKE", "B1"), 2), "bike 2h");
            TestKit.eq(50, lot.unpark(lot.park("TRUCK", "T1"), 1), "truck 1h");
        });
        TestKit.add("core", "lowest floor is used first", true, () -> {
            ParkingLot lot = new ParkingLot(3, 1, 0, 0);
            String a = lot.park("CAR", "A");
            String b = lot.park("CAR", "B");
            TestKit.eq(0, lot.floorOf(a), "first car floor");
            TestKit.eq(1, lot.floorOf(b), "second car floor");
            lot.unpark(a, 1);
            String c = lot.park("CAR", "C");
            TestKit.eq(0, lot.floorOf(c), "freed floor 0 must be reused before floor 2");
        });
        TestKit.add("core", "ticket ids are unique", false, () -> {
            ParkingLot lot = new ParkingLot(2, 5, 0, 0);
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < 10; i++) ids.add(lot.park("CAR", "P" + i));
            TestKit.eq(10, ids.size(), "distinct tickets");
        });
        TestKit.add("core", "types use independent spot pools", false, () -> {
            ParkingLot lot = new ParkingLot(1, 1, 0, 0);
            TestKit.check(lot.park("TRUCK", "X") == null, "no truck spots -> null");
            TestKit.check(lot.park("BIKE", "Y") == null, "no bike spots -> null");
            TestKit.check(lot.park("CAR", "Z") != null, "car still fits");
        });
        TestKit.add("core", "vehicle type is case-insensitive", false, () -> {
            ParkingLot lot = new ParkingLot(1, 1, 0, 0);
            TestKit.check(lot.park("car", "Z") != null, "lowercase type should work");
        });

        // ---- edge cases ----
        TestKit.add("edge", "full lot returns null, freeing makes room", false, () -> {
            ParkingLot lot = new ParkingLot(1, 1, 0, 0);
            String t = lot.park("CAR", "A");
            TestKit.check(lot.park("CAR", "B") == null, "lot full -> null");
            TestKit.eq(0, lot.availableSpots("CAR"), "no free spots");
            lot.unpark(t, 1);
            TestKit.check(lot.park("CAR", "B") != null, "room after unpark");
        });
        TestKit.add("edge", "same plate cannot be parked twice", false, () ->
            TestKit.throwsEx(IllegalStateException.class, "duplicate plate", () -> {
                ParkingLot lot = new ParkingLot(1, 3, 0, 0);
                lot.park("CAR", "DUP");
                lot.park("CAR", "DUP");
            }));
        TestKit.add("edge", "plate can re-enter after leaving", false, () -> {
            ParkingLot lot = new ParkingLot(1, 1, 0, 0);
            lot.unpark(lot.park("CAR", "RE"), 1);
            TestKit.check(lot.park("CAR", "RE") != null, "re-entry allowed");
        });
        TestKit.add("edge", "invalid vehicle type", false, () -> {
            ParkingLot lot = new ParkingLot(1, 1, 1, 1);
            TestKit.throwsEx(IllegalArgumentException.class, "park(BUS)", () -> lot.park("BUS", "X"));
            TestKit.throwsEx(IllegalArgumentException.class, "availableSpots(BUS)", () -> lot.availableSpots("BUS"));
            TestKit.throwsEx(IllegalArgumentException.class, "null type", () -> lot.park(null, "X"));
        });
        TestKit.add("edge", "invalid plate", false, () -> {
            ParkingLot lot = new ParkingLot(1, 1, 1, 1);
            TestKit.throwsEx(IllegalArgumentException.class, "null plate", () -> lot.park("CAR", null));
            TestKit.throwsEx(IllegalArgumentException.class, "blank plate", () -> lot.park("CAR", "  "));
            TestKit.eq(1, lot.availableSpots("CAR"), "failed park must not consume a spot");
        });
        TestKit.add("edge", "unknown or reused ticket", false, () -> {
            ParkingLot lot = new ParkingLot(1, 1, 0, 0);
            TestKit.throwsEx(IllegalArgumentException.class, "unknown ticket", () -> lot.unpark("nope", 1));
            TestKit.throwsEx(IllegalArgumentException.class, "null ticket", () -> lot.unpark(null, 1));
            String t = lot.park("CAR", "A");
            lot.unpark(t, 1);
            TestKit.throwsEx(IllegalArgumentException.class, "second unpark", () -> lot.unpark(t, 1));
            TestKit.eq(1, lot.availableSpots("CAR"), "double unpark must not create phantom spots");
            TestKit.throwsEx(IllegalArgumentException.class, "floorOf released ticket", () -> lot.floorOf(t));
        });
        TestKit.add("edge", "hours must be at least 1", false, () -> {
            ParkingLot lot = new ParkingLot(1, 1, 0, 0);
            String t = lot.park("CAR", "A");
            TestKit.throwsEx(IllegalArgumentException.class, "0 hours", () -> lot.unpark(t, 0));
            TestKit.eq(0, lot.availableSpots("CAR"), "rejected unpark must leave the car parked");
            TestKit.eq(20, lot.unpark(t, 1), "valid unpark still works");
        });
        TestKit.add("edge", "empty lot (zero floors)", false, () -> {
            ParkingLot lot = new ParkingLot(0, 5, 5, 5);
            TestKit.check(lot.park("CAR", "A") == null, "no floors -> null");
            TestKit.eq(0, lot.availableSpots("CAR"), "no spots");
        });
        TestKit.add("edge", "many park/unpark cycles keep counts exact", false, () -> {
            ParkingLot lot = new ParkingLot(2, 3, 2, 1);
            for (int round = 0; round < 200; round++) {
                List<String> tickets = new ArrayList<>();
                for (int i = 0; i < 6; i++) tickets.add(lot.park("CAR", "R" + round + "-" + i));
                TestKit.check(!tickets.contains(null), "6 cars fit");
                TestKit.check(lot.park("CAR", "extra") == null, "7th car must be rejected");
                for (String t : tickets) lot.unpark(t, 1);
            }
            TestKit.eq(6, lot.availableSpots("CAR"), "all spots back");
        });

        // ---- concurrency ----
        TestKit.add("concurrency", "no overbooking under contention", false, () -> {
            ParkingLot lot = new ParkingLot(2, 5, 0, 0); // 10 car spots
            AtomicInteger ok = new AtomicInteger();
            Set<String> tickets = Collections.synchronizedSet(new HashSet<>());
            TestKit.parallel(64, i -> {
                String t = lot.park("CAR", "PLATE-" + i);
                if (t != null) { ok.incrementAndGet(); tickets.add(t); }
            });
            TestKit.eq(10, ok.get(), "exactly 10 cars may park");
            TestKit.eq(10, tickets.size(), "tickets must be unique");
            TestKit.eq(0, lot.availableSpots("CAR"), "lot is full");
        });
        TestKit.add("concurrency", "concurrent park/unpark churn", false, () -> {
            ParkingLot lot = new ParkingLot(1, 8, 0, 0);
            TestKit.parallel(8, i -> {
                for (int n = 0; n < 300; n++) {
                    String t = lot.park("CAR", "G" + i);
                    if (t == null) throw new AssertionError("spot must be available: 8 threads, 8 spots");
                    lot.unpark(t, 1);
                }
            });
            TestKit.eq(8, lot.availableSpots("CAR"), "all spots returned");
        });
    }
}
