import java.util.*;
import java.util.concurrent.locks.ReentrantLock;

// Reference design: Strategy for fees and spot selection, per-type spot pools per floor,
// one lock guarding the (small) mutable state. See "Possible improvements" in the review.

enum VehicleType {
    CAR(20), BIKE(10), TRUCK(50);

    final int hourlyRate;
    VehicleType(int hourlyRate) { this.hourlyRate = hourlyRate; }

    static VehicleType parse(String raw) {
        if (raw == null) throw new IllegalArgumentException("vehicle type required");
        try {
            return valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown vehicle type: " + raw);
        }
    }
}

interface FeeStrategy {
    int fee(VehicleType type, int hours);
}

class HourlyFeeStrategy implements FeeStrategy {
    @Override
    public int fee(VehicleType type, int hours) {
        return type.hourlyRate * hours;
    }
}

class ParkingSpot {
    final int floor;
    final int number;
    final VehicleType type;
    private String occupiedBy;

    ParkingSpot(int floor, int number, VehicleType type) {
        this.floor = floor;
        this.number = number;
        this.type = type;
    }

    boolean isFree() { return occupiedBy == null; }
    void occupy(String plate) { this.occupiedBy = plate; }
    void release() { this.occupiedBy = null; }
}

class ParkingFloor {
    private final Map<VehicleType, Deque<ParkingSpot>> freeSpots = new EnumMap<>(VehicleType.class);

    ParkingFloor(int index, int cars, int bikes, int trucks) {
        int n = 0;
        for (VehicleType t : VehicleType.values()) {
            int count = t == VehicleType.CAR ? cars : t == VehicleType.BIKE ? bikes : trucks;
            Deque<ParkingSpot> q = new ArrayDeque<>();
            for (int i = 0; i < count; i++) q.add(new ParkingSpot(index, n++, t));
            freeSpots.put(t, q);
        }
    }

    ParkingSpot take(VehicleType type) { return freeSpots.get(type).pollFirst(); }
    void giveBack(ParkingSpot spot) { freeSpots.get(spot.type).addFirst(spot); }
    int free(VehicleType type) { return freeSpots.get(type).size(); }
}

class Ticket {
    final String id;
    final String plate;
    final VehicleType type;
    final ParkingSpot spot;

    Ticket(String id, String plate, VehicleType type, ParkingSpot spot) {
        this.id = id;
        this.plate = plate;
        this.type = type;
        this.spot = spot;
    }
}

class ParkingLot {
    private final List<ParkingFloor> floors = new ArrayList<>();
    private final Map<String, Ticket> active = new HashMap<>();
    private final Set<String> parkedPlates = new HashSet<>();
    private final FeeStrategy feeStrategy;
    private final ReentrantLock lock = new ReentrantLock();
    private long nextTicket = 1;

    public ParkingLot(int floors, int carSpotsPerFloor, int bikeSpotsPerFloor, int truckSpotsPerFloor) {
        this(floors, carSpotsPerFloor, bikeSpotsPerFloor, truckSpotsPerFloor, new HourlyFeeStrategy());
    }

    ParkingLot(int floors, int cars, int bikes, int trucks, FeeStrategy feeStrategy) {
        if (floors < 0 || cars < 0 || bikes < 0 || trucks < 0) throw new IllegalArgumentException("negative size");
        this.feeStrategy = feeStrategy;
        for (int i = 0; i < floors; i++) this.floors.add(new ParkingFloor(i, cars, bikes, trucks));
    }

    public String park(String vehicleType, String plate) {
        VehicleType type = VehicleType.parse(vehicleType);
        if (plate == null || plate.isBlank()) throw new IllegalArgumentException("plate required");
        lock.lock();
        try {
            if (parkedPlates.contains(plate)) throw new IllegalStateException("already parked: " + plate);
            for (ParkingFloor floor : floors) {
                ParkingSpot spot = floor.take(type);
                if (spot != null) {
                    spot.occupy(plate);
                    String id = "T-" + nextTicket++;
                    active.put(id, new Ticket(id, plate, type, spot));
                    parkedPlates.add(plate);
                    return id;
                }
            }
            return null;
        } finally {
            lock.unlock();
        }
    }

    public int unpark(String ticketId, int hoursParked) {
        if (hoursParked < 1) throw new IllegalArgumentException("hours must be >= 1");
        lock.lock();
        try {
            Ticket t = ticketId == null ? null : active.remove(ticketId);
            if (t == null) throw new IllegalArgumentException("unknown or used ticket: " + ticketId);
            t.spot.release();
            floors.get(t.spot.floor).giveBack(t.spot);
            parkedPlates.remove(t.plate);
            return feeStrategy.fee(t.type, hoursParked);
        } finally {
            lock.unlock();
        }
    }

    public int availableSpots(String vehicleType) {
        VehicleType type = VehicleType.parse(vehicleType);
        lock.lock();
        try {
            int sum = 0;
            for (ParkingFloor f : floors) sum += f.free(type);
            return sum;
        } finally {
            lock.unlock();
        }
    }

    public int floorOf(String ticketId) {
        lock.lock();
        try {
            Ticket t = ticketId == null ? null : active.get(ticketId);
            if (t == null) throw new IllegalArgumentException("unknown ticket: " + ticketId);
            return t.spot.floor;
        } finally {
            lock.unlock();
        }
    }
}
