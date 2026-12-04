import java.util.*;

// Reference design: the cycle is a list of phases (State-like), each phase knows the light for
// each axis; the clock is a single long position inside the period, so advance() is O(1).
// An emergency freezes the clock and overrides the lights.

enum Direction { NORTH, SOUTH, EAST, WEST }

enum Light { RED, YELLOW, GREEN }

enum Axis {
    NORTH_SOUTH, EAST_WEST;

    static Axis of(Direction d) {
        return d == Direction.NORTH || d == Direction.SOUTH ? NORTH_SOUTH : EAST_WEST;
    }

    Axis other() { return this == NORTH_SOUTH ? EAST_WEST : NORTH_SOUTH; }
}

final class Phase {
    final Axis active;
    final Light activeLight;
    final int duration;

    Phase(Axis active, Light activeLight, int duration) {
        this.active = active;
        this.activeLight = activeLight;
        this.duration = duration;
    }

    Light lightFor(Axis axis) { return axis == active ? activeLight : Light.RED; }
}

class TrafficSignalController {
    private final List<Phase> phases;
    private final long period;
    private final int eastWestStart;
    private long position;              // seconds into the current period
    private Axis emergencyAxis;         // null when running normally

    public TrafficSignalController(int greenSeconds, int yellowSeconds) {
        if (greenSeconds < 1 || yellowSeconds < 1) throw new IllegalArgumentException("durations must be >= 1");
        phases = List.of(
            new Phase(Axis.NORTH_SOUTH, Light.GREEN, greenSeconds),
            new Phase(Axis.NORTH_SOUTH, Light.YELLOW, yellowSeconds),
            new Phase(Axis.EAST_WEST, Light.GREEN, greenSeconds),
            new Phase(Axis.EAST_WEST, Light.YELLOW, yellowSeconds));
        period = 2L * (greenSeconds + yellowSeconds);
        eastWestStart = greenSeconds + yellowSeconds;
    }

    public synchronized void advance(int seconds) {
        if (seconds < 0) throw new IllegalArgumentException("seconds must be >= 0");
        if (emergencyAxis != null) return;
        position = (position + seconds) % period;
    }

    public synchronized Light lightFor(Direction direction) {
        if (direction == null) throw new IllegalArgumentException("direction required");
        return lightFor(Axis.of(direction));
    }

    private Light lightFor(Axis axis) {
        if (emergencyAxis != null) return axis == emergencyAxis ? Light.GREEN : Light.RED;
        long offset = position;
        for (Phase p : phases) {
            if (offset < p.duration) return p.lightFor(axis);
            offset -= p.duration;
        }
        throw new IllegalStateException("position outside period");
    }

    public synchronized Map<Direction, Light> snapshot() {
        Map<Direction, Light> map = new EnumMap<>(Direction.class);
        for (Direction d : Direction.values()) map.put(d, lightFor(Axis.of(d)));
        return map;
    }

    public synchronized void emergency(Direction direction) {
        if (direction == null) throw new IllegalArgumentException("direction required");
        emergencyAxis = Axis.of(direction);
    }

    public synchronized void clearEmergency() {
        if (emergencyAxis == null) return;
        position = emergencyAxis == Axis.NORTH_SOUTH ? 0 : eastWestStart;
        emergencyAxis = null;
    }
}
