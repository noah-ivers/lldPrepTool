import java.util.concurrent.atomic.AtomicInteger;

public class Harness {
    public static void main(String[] args) {
        TestKit.main(args, Harness::register);
    }

    static VendingMachine machine() {
        VendingMachine vm = new VendingMachine();
        vm.addItem("A1", "Chips", 125, 2);
        vm.addItem("B2", "Candy", 60, 1);
        return vm;
    }

    static void register() {
        // ---- core ----
        TestKit.add("core", "buy an item with exact change", true, () -> {
            VendingMachine vm = machine();
            vm.insertCoin(100); vm.insertCoin(25);
            TestKit.eq(125, vm.balance(), "balance");
            DispenseResult r = vm.selectItem("A1");
            TestKit.eq("Chips", r.itemName, "item name");
            TestKit.eq(0, r.changeCents, "no change");
            TestKit.eq(1, vm.stock("A1"), "stock decremented");
            TestKit.eq(0, vm.balance(), "balance reset");
        });
        TestKit.add("core", "overpay returns change", true, () -> {
            VendingMachine vm = machine();
            vm.insertCoin(100); vm.insertCoin(100);
            DispenseResult r = vm.selectItem("A1");
            TestKit.eq(75, r.changeCents, "change");
            TestKit.eq(0, vm.balance(), "balance reset after sale");
        });
        TestKit.add("core", "refund returns inserted money", true, () -> {
            VendingMachine vm = machine();
            vm.insertCoin(25); vm.insertCoin(10);
            TestKit.eq(35, vm.refund(), "refund amount");
            TestKit.eq(0, vm.balance(), "balance cleared");
            TestKit.eq(0, vm.refund(), "second refund is 0");
        });
        TestKit.add("core", "restocking adds to existing quantity", false, () -> {
            VendingMachine vm = machine();
            vm.addItem("A1", "Chips", 125, 3);
            TestKit.eq(5, vm.stock("A1"), "restocked quantity");
        });
        TestKit.add("core", "machine is reusable after a sale", false, () -> {
            VendingMachine vm = machine();
            vm.insertCoin(100);
            vm.selectItem("B2");
            vm.insertCoin(100); vm.insertCoin(25);
            TestKit.eq("Chips", vm.selectItem("A1").itemName, "second purchase");
        });

        // ---- edge cases ----
        TestKit.add("edge", "insufficient funds keeps the balance", false, () -> {
            VendingMachine vm = machine();
            vm.insertCoin(100);
            TestKit.throwsEx(IllegalStateException.class, "not enough money", () -> vm.selectItem("A1"));
            TestKit.eq(100, vm.balance(), "balance kept");
            TestKit.eq(2, vm.stock("A1"), "stock untouched");
            vm.insertCoin(25);
            TestKit.eq("Chips", vm.selectItem("A1").itemName, "can complete after topping up");
        });
        TestKit.add("edge", "select without money", false, () -> {
            VendingMachine vm = machine();
            TestKit.throwsEx(IllegalStateException.class, "no money", () -> vm.selectItem("A1"));
        });
        TestKit.add("edge", "unknown item code", false, () -> {
            VendingMachine vm = machine();
            vm.insertCoin(100);
            TestKit.throwsEx(IllegalArgumentException.class, "unknown code", () -> vm.selectItem("ZZ"));
            TestKit.throwsEx(IllegalArgumentException.class, "null code", () -> vm.selectItem(null));
            TestKit.throwsEx(IllegalArgumentException.class, "stock unknown", () -> vm.stock("ZZ"));
            TestKit.eq(100, vm.balance(), "balance kept after bad selection");
        });
        TestKit.add("edge", "out of stock keeps the balance", false, () -> {
            VendingMachine vm = machine();
            vm.insertCoin(100);
            vm.selectItem("B2");
            vm.insertCoin(100);
            TestKit.throwsEx(IllegalStateException.class, "sold out", () -> vm.selectItem("B2"));
            TestKit.eq(100, vm.balance(), "balance kept");
            TestKit.eq(0, vm.stock("B2"), "stock stays 0");
            TestKit.eq(100, vm.refund(), "can refund");
        });
        TestKit.add("edge", "invalid coins are rejected", false, () -> {
            VendingMachine vm = machine();
            TestKit.throwsEx(IllegalArgumentException.class, "3 cents", () -> vm.insertCoin(3));
            TestKit.throwsEx(IllegalArgumentException.class, "0 cents", () -> vm.insertCoin(0));
            TestKit.throwsEx(IllegalArgumentException.class, "negative", () -> vm.insertCoin(-25));
            TestKit.eq(0, vm.balance(), "nothing accepted");
        });
        TestKit.add("edge", "invalid addItem arguments", false, () -> {
            VendingMachine vm = machine();
            TestKit.throwsEx(IllegalArgumentException.class, "zero price", () -> vm.addItem("X", "X", 0, 1));
            TestKit.throwsEx(IllegalArgumentException.class, "negative qty", () -> vm.addItem("X", "X", 10, -1));
            TestKit.throwsEx(IllegalArgumentException.class, "blank code", () -> vm.addItem(" ", "X", 10, 1));
            TestKit.throwsEx(IllegalArgumentException.class, "conflicting restock", () -> vm.addItem("A1", "Chips", 999, 1));
            TestKit.throwsEx(IllegalArgumentException.class, "renamed restock", () -> vm.addItem("A1", "Pretzels", 125, 1));
            TestKit.eq(2, vm.stock("A1"), "failed restock changes nothing");
        });
        TestKit.add("edge", "item with zero initial stock is out of stock", false, () -> {
            VendingMachine vm = new VendingMachine();
            vm.addItem("Z", "Zero", 10, 0);
            vm.insertCoin(25);
            TestKit.throwsEx(IllegalStateException.class, "zero stock", () -> vm.selectItem("Z"));
        });
        TestKit.add("edge", "money from several coins before refund after failed select", false, () -> {
            VendingMachine vm = machine();
            vm.insertCoin(5); vm.insertCoin(10);
            TestKit.throwsEx(IllegalStateException.class, "too poor", () -> vm.selectItem("B2"));
            TestKit.eq(15, vm.refund(), "everything refunded");
        });

        // ---- concurrency ----
        TestKit.add("concurrency", "coin insertion is atomic", false, () -> {
            VendingMachine vm = machine();
            TestKit.parallel(64, i -> { for (int n = 0; n < 100; n++) vm.insertCoin(5); });
            TestKit.eq(64 * 100 * 5, vm.balance(), "no lost updates");
        });
        TestKit.add("concurrency", "never sells more than the stock", false, () -> {
            VendingMachine vm = new VendingMachine();
            vm.addItem("A", "Thing", 100, 10);
            AtomicInteger sold = new AtomicInteger();
            TestKit.parallel(40, i -> {
                vm.insertCoin(100);
                try { vm.selectItem("A"); sold.incrementAndGet(); } catch (IllegalStateException ignored) { }
            });
            TestKit.check(sold.get() <= 10, "oversold: " + sold.get());
            TestKit.eq(10 - sold.get(), vm.stock("A"), "stock + sold must equal initial stock");
        });
    }
}
