import java.util.*;

/*
 * VENDING MACHINE
 * ---------------
 * The hidden tests call ONLY the public API of `VendingMachine` (and the provided
 * `DispenseResult`). Keep those signatures. Add any other top-level package-private
 * classes/interfaces/enums to this file (a State pattern fits this problem well).
 *
 * Contract
 *  - addItem(code, name, priceCents, quantity): registers an item or restocks an existing code
 *    (restocking must use the same name and price, else IllegalArgumentException).
 *    Blank code/name, price <= 0 or quantity < 0 -> IllegalArgumentException.
 *  - insertCoin(cents): accepts 5, 10, 25 or 100; anything else -> IllegalArgumentException.
 *    Coins accumulate into the current balance.
 *  - selectItem(code):
 *      unknown code           -> IllegalArgumentException
 *      balance == 0           -> IllegalStateException ("insert money first")
 *      out of stock           -> IllegalStateException (balance is kept)
 *      balance < price        -> IllegalStateException (balance is kept)
 *      otherwise dispense: stock--, return DispenseResult(name, balance - price), balance becomes 0.
 *  - refund(): returns the current balance and resets it to 0.
 *  - balance(), stock(code) are read-only queries (stock of unknown code -> IllegalArgumentException).
 *  - Assume the machine always has enough coins to give change.
 *  - Must be thread-safe.
 */
final class DispenseResult {
    public final String itemName;
    public final int changeCents;

    public DispenseResult(String itemName, int changeCents) {
        this.itemName = itemName;
        this.changeCents = changeCents;
    }
}

class VendingMachine {

    public void addItem(String code, String name, int priceCents, int quantity) {
        throw new UnsupportedOperationException("TODO");
    }

    public void insertCoin(int cents) {
        throw new UnsupportedOperationException("TODO");
    }

    public DispenseResult selectItem(String code) {
        throw new UnsupportedOperationException("TODO");
    }

    public int refund() {
        throw new UnsupportedOperationException("TODO");
    }

    public int balance() {
        throw new UnsupportedOperationException("TODO");
    }

    public int stock(String code) {
        throw new UnsupportedOperationException("TODO");
    }
}
