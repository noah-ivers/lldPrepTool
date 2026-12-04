import java.util.*;

/*
 * PARKING LOT
 * -----------
 * The hidden tests call ONLY the public API of `ParkingLot` below - keep those
 * signatures exactly. Everything else (classes, interfaces, enums, patterns) is
 * yours to design: add as many top-level classes to THIS file as you like
 * (keep them package-private, i.e. no `public`).
 *
 * Contract
 *  - vehicleType is "CAR", "BIKE" or "TRUCK" (anything else -> IllegalArgumentException).
 *  - Every floor has the given number of spots of EACH type; a vehicle can only use a spot of its own type.
 *  - park(...) returns a unique ticket id, or null when no spot of that type is free.
 *    Always use the lowest-numbered floor that has a free spot. Parking a plate that is
 *    already parked -> IllegalStateException; null/blank plate -> IllegalArgumentException.
 *  - unpark(ticketId, hoursParked) frees the spot and returns the fee:
 *    CAR 20/hour, BIKE 10/hour, TRUCK 50/hour. hoursParked < 1 or an unknown / already
 *    used ticket -> IllegalArgumentException.
 *  - availableSpots(type) is the total free spots of that type across all floors.
 *  - floorOf(ticketId) is the 0-based floor of an active ticket (unknown -> IllegalArgumentException).
 *  - Must be thread-safe: many entry/exit gates call it concurrently.
 */
class ParkingLot {

    public ParkingLot(int floors, int carSpotsPerFloor, int bikeSpotsPerFloor, int truckSpotsPerFloor) {
        throw new UnsupportedOperationException("TODO");
    }

    public String park(String vehicleType, String plate) {
        throw new UnsupportedOperationException("TODO");
    }

    public int unpark(String ticketId, int hoursParked) {
        throw new UnsupportedOperationException("TODO");
    }

    public int availableSpots(String vehicleType) {
        throw new UnsupportedOperationException("TODO");
    }

    public int floorOf(String ticketId) {
        throw new UnsupportedOperationException("TODO");
    }
}
