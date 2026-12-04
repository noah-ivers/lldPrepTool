import java.util.*;

// Reference design: State pattern (Idle / HasMoney) so each state owns which operations are legal;
// Inventory is a separate collaborator; Coin is an enum of accepted denominations.
// The machine itself serialises access with `synchronized`.

final class DispenseResult {
    public final String itemName;
    public final int changeCents;

    public DispenseResult(String itemName, int changeCents) {
        this.itemName = itemName;
        this.changeCents = changeCents;
    }
}

enum Coin {
    NICKEL(5), DIME(10), QUARTER(25), DOLLAR(100);

    final int cents;
    Coin(int cents) { this.cents = cents; }

    static Coin of(int cents) {
        for (Coin c : values()) if (c.cents == cents) return c;
        throw new IllegalArgumentException("unsupported coin: " + cents);
    }
}

class Item {
    final String code;
    final String name;
    final int priceCents;
    private int quantity;

    Item(String code, String name, int priceCents, int quantity) {
        this.code = code;
        this.name = name;
        this.priceCents = priceCents;
        this.quantity = quantity;
    }

    int quantity() { return quantity; }
    void add(int n) { quantity += n; }
    void take() { quantity--; }
}

class Inventory {
    private final Map<String, Item> items = new HashMap<>();

    void addOrRestock(String code, String name, int price, int qty) {
        if (code == null || code.isBlank() || name == null || name.isBlank()) throw new IllegalArgumentException("code and name required");
        if (price <= 0 || qty < 0) throw new IllegalArgumentException("invalid price or quantity");
        Item existing = items.get(code);
        if (existing == null) {
            items.put(code, new Item(code, name, price, qty));
        } else if (!existing.name.equals(name) || existing.priceCents != price) {
            throw new IllegalArgumentException("restock must keep name and price");
        } else {
            existing.add(qty);
        }
    }

    Item get(String code) {
        Item i = code == null ? null : items.get(code);
        if (i == null) throw new IllegalArgumentException("unknown item: " + code);
        return i;
    }
}

interface MachineState {
    void insertCoin(VendingMachine m, Coin coin);
    DispenseResult select(VendingMachine m, Item item);
    int refund(VendingMachine m);
}

class IdleState implements MachineState {
    public void insertCoin(VendingMachine m, Coin coin) {
        m.addBalance(coin.cents);
        m.setState(new HasMoneyState());
    }

    public DispenseResult select(VendingMachine m, Item item) {
        throw new IllegalStateException("insert money first");
    }

    public int refund(VendingMachine m) { return 0; }
}

class HasMoneyState implements MachineState {
    public void insertCoin(VendingMachine m, Coin coin) { m.addBalance(coin.cents); }

    public DispenseResult select(VendingMachine m, Item item) {
        if (item.quantity() == 0) throw new IllegalStateException("out of stock: " + item.code);
        if (m.balanceValue() < item.priceCents) throw new IllegalStateException("insufficient funds");
        item.take();
        int change = m.balanceValue() - item.priceCents;
        m.clearBalance();
        m.setState(new IdleState());
        return new DispenseResult(item.name, change);
    }

    public int refund(VendingMachine m) {
        int amount = m.balanceValue();
        m.clearBalance();
        m.setState(new IdleState());
        return amount;
    }
}

class VendingMachine {
    private final Inventory inventory = new Inventory();
    private MachineState state = new IdleState();
    private int balance;

    void addBalance(int cents) { balance += cents; }
    void clearBalance() { balance = 0; }
    int balanceValue() { return balance; }
    void setState(MachineState s) { this.state = s; }

    public synchronized void addItem(String code, String name, int priceCents, int quantity) {
        inventory.addOrRestock(code, name, priceCents, quantity);
    }

    public synchronized void insertCoin(int cents) { state.insertCoin(this, Coin.of(cents)); }

    public synchronized DispenseResult selectItem(String code) {
        Item item = inventory.get(code);
        return state.select(this, item);
    }

    public synchronized int refund() { return state.refund(this); }

    public synchronized int balance() { return balance; }

    public synchronized int stock(String code) { return inventory.get(code).quantity(); }
}
