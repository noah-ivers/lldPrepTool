import java.util.*;

/*
 * TRAFFIC SIGNAL CONTROLLER
 * -------------------------
 * Model a four-way intersection. Time is simulated: nothing sleeps, the tests drive the clock
 * through advance(seconds). The hidden tests use ONLY the public API of
 * `TrafficSignalController` plus the provided enums - keep those signatures.
 * Add any other package-private top-level types (State pattern, listeners, ...) to this file.
 *
 * Contract
 *  - Two axes: NORTH/SOUTH and EAST/WEST. Directions on the same axis always show the same light.
 *  - The cycle repeats forever, starting at t = 0 with the north-south axis green:
 *        NS green (greenSeconds) -> NS yellow (yellowSeconds) -> EW green -> EW yellow -> ...
 *    The axis that is not green/yellow is RED. The two axes are never non-red at the same time.
 *    Example with green=3, yellow=1 (period 8): t=0..2 NS GREEN, t=3 NS YELLOW, t=4..6 EW GREEN, t=7 EW YELLOW, t=8 NS GREEN again.
 *  - constructor: greenSeconds >= 1 and yellowSeconds >= 1, otherwise IllegalArgumentException.
 *  - advance(seconds): moves the clock forward (seconds >= 0 else IllegalArgumentException).
 *    It must be correct for huge values (e.g. Integer.MAX_VALUE) and must not loop second by second.
 *  - lightFor(direction): the current light (null direction -> IllegalArgumentException).
 *  - snapshot(): ALL four lights read atomically (consistent even while another thread advances the clock).
 *  - emergency(direction): an emergency vehicle approaches from `direction`: immediately that axis is GREEN and the
 *    other axis RED, and the clock is frozen (advance has no effect) until clearEmergency().
 *    Calling emergency again with another direction switches the axis. clearEmergency() resumes the normal cycle
 *    at the START of the green phase of the axis that had the emergency (clearEmergency with no emergency is a no-op).
 *  - Must be thread-safe.
 */
enum Direction { NORTH, SOUTH, EAST, WEST }

enum Light { RED, YELLOW, GREEN }

class TrafficSignalController {

    public TrafficSignalController(int greenSeconds, int yellowSeconds) {
        throw new UnsupportedOperationException("TODO");
    }

    public void advance(int seconds) {
        throw new UnsupportedOperationException("TODO");
    }

    public Light lightFor(Direction direction) {
        throw new UnsupportedOperationException("TODO");
    }

    public Map<Direction, Light> snapshot() {
        throw new UnsupportedOperationException("TODO");
    }

    public void emergency(Direction direction) {
        throw new UnsupportedOperationException("TODO");
    }

    public void clearEmergency() {
        throw new UnsupportedOperationException("TODO");
    }
}
