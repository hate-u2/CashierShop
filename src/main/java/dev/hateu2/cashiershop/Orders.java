package dev.hateu2.cashiershop;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.function.LongSupplier;

/** All orders. No Bukkit, every method is safe from any thread. Open orders reserve stock. */
public final class Orders {
    private static final long LIFE = 3 * 24 * 3_600_000L, HISTORY = 7 * 24 * 3_600_000L;
    private static final int MAX_OPEN = 27, MAX_SETS = 64;

    public enum State { OPEN, DONE, CANCELLED, EXPIRED }

    public static final class Order {
        public String id, shop, offer, summary;
        public boolean delivery;
        public int off; // percent discount locked in when ordering
        public int qty = 1; // how many times the offer was bought
        public String fee = ""; // delivery terms agreed when ordering
        public UUID buyer;
        public long created;
        public State state = State.OPEN;
        public boolean notified; // has the buyer been told in game about the current state?
    }

    private final Path file;
    private final LongSupplier clock;
    private final List<Order> orders = new ArrayList<>();

    public Orders(Path file, LongSupplier clock) throws IOException {
        this.file = file;
        this.clock = clock;
        if (!Files.exists(file)) return;
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file)) { p.load(in); }
        for (String key : p.stringPropertyNames()) {
            if (!key.endsWith(".shop")) continue;
            Order o = new Order();
            o.id = key.substring(0, key.length() - 5);
            o.delivery = Boolean.parseBoolean(p.getProperty(o.id + ".delivery"));
            o.fee = p.getProperty(o.id + ".fee", "");
            o.off = Integer.parseInt(p.getProperty(o.id + ".off", "0"));
            o.qty = Integer.parseInt(p.getProperty(o.id + ".qty", "1"));
            o.shop = p.getProperty(o.id + ".shop");
            o.offer = p.getProperty(o.id + ".offer");
            o.summary = p.getProperty(o.id + ".summary");
            o.buyer = UUID.fromString(p.getProperty(o.id + ".buyer"));
            o.created = Long.parseLong(p.getProperty(o.id + ".created"));
            o.state = State.valueOf(p.getProperty(o.id + ".state"));
            o.notified = Boolean.parseBoolean(p.getProperty(o.id + ".notified"));
            orders.add(o);
        }
        orders.sort(Comparator.comparingLong(o -> o.created));
    }

    public static int total(int price, int qty, int off) {
        return (int) (((long) price * qty * (100 - off) + 99) / 100);
    }

    public synchronized int reserved(String shop, int amountPerOrder) {
        return amountPerOrder * orders.stream()
                .filter(o -> o.state == State.OPEN && o.shop.equals(shop)).mapToInt(o -> o.qty).sum();
    }

    /** Returns an error message, or null when the order was placed. */
    public synchronized String place(UUID buyer, Listing l, int qty, boolean delivery, int off) {
        expire();
        if (qty < 1 || qty > MAX_SETS) return "Pick between 1 and " + MAX_SETS;
        if (delivery && l.fee().isEmpty()) return "That store does not deliver";
        if (l.stock() - reserved(l.id(), l.amount()) < (long) l.amount() * qty) return "Out of stock";
        String fee = delivery ? l.fee() : "";
        // Buying the same thing again grows the order instead of making a second one.
        Order o = orders.stream().filter(x -> x.state == State.OPEN && x.buyer.equals(buyer) && x.shop.equals(l.id())
                && x.offer.equals(l.offer()) && x.delivery == delivery && x.off == off && x.fee.equals(fee)).findFirst().orElse(null);
        if (o == null) {
            if (orders.stream().filter(x -> x.state == State.OPEN && x.buyer.equals(buyer)).count() >= MAX_OPEN) {
                return "You already have " + MAX_OPEN + " open orders";
            }
            o = new Order();
            o.id = UUID.randomUUID().toString().substring(0, 8);
            o.delivery = delivery;
            o.fee = fee;
            o.buyer = buyer;
            o.shop = l.id();
            o.offer = l.offer();
            o.qty = 0;
            o.off = off;
            orders.add(o);
        } else if (o.qty + qty > MAX_SETS) {
            return "At most " + MAX_SETS + " of one offer";
        }
        o.qty += qty;
        o.summary = (long) l.amount() * o.qty + " x " + l.name() + " for " + total(l.payAmount(), o.qty, off) + " x "
                + l.payName() + l.bundleText() + (off > 0 ? " (" + off + "% off)" : "") + " from " + l.seller() + " at " + l.where()
                + (delivery ? " (delivery by " + l.courier() + ", fee " + l.feeText() + ")" : "");
        o.created = clock.getAsLong();
        o.notified = false;
        save();
        return null;
    }

    /** The buyer cancels on the website. */
    public synchronized boolean cancel(UUID buyer, String id) {
        for (Order o : orders) {
            if (o.id.equals(id) && o.buyer.equals(buyer) && o.state == State.OPEN) {
                o.state = State.CANCELLED;
                o.notified = true;
                save();
                return true;
            }
        }
        return false;
    }

    /** Cancels orders of a shop that was removed (offer == null) or changed. */
    public synchronized void invalidate(String shop, String offer) {
        boolean changed = false;
        for (Order o : orders) {
            if (o.state == State.OPEN && o.shop.equals(shop) && !o.offer.equals(offer)) {
                o.state = State.CANCELLED;
                o.notified = false;
                changed = true;
            }
        }
        if (changed) save();
    }

    public synchronized void complete(Order o) {
        o.state = State.DONE;
        o.notified = true;
        save();
    }

    public synchronized List<Order> openOf(UUID buyer) {
        expire();
        return orders.stream().filter(o -> o.state == State.OPEN && o.buyer.equals(buyer)).toList();
    }

    /** The buyer's oldest open order at a shop, or null. */
    public synchronized Order open(UUID buyer, String shop) {
        expire();
        return orders.stream().filter(o -> o.state == State.OPEN && o.buyer.equals(buyer) && o.shop.equals(shop))
                .findFirst().orElse(null);
    }

    public synchronized List<Order> allOpen() {
        expire();
        return orders.stream().filter(o -> o.state == State.OPEN).toList();
    }

    /** An operator cancels; the buyer is told in game. */
    public synchronized boolean adminCancel(String id) {
        for (Order o : orders) {
            if (o.id.equals(id) && o.state == State.OPEN) {
                o.state = State.CANCELLED;
                o.notified = false;
                save();
                return true;
            }
        }
        return false;
    }

    public synchronized List<Order> deliveries() {
        expire();
        return orders.stream().filter(o -> o.state == State.OPEN && o.delivery).toList();
    }

    /** A delivery that failed becomes a normal pick-up order. */
    public synchronized void toPickup(Order o) {
        o.delivery = false;
        o.fee = "";
        save();
    }

    public synchronized List<Order> unnotified(UUID buyer) {
        return orders.stream().filter(o -> !o.notified && o.buyer.equals(buyer)).toList();
    }

    public synchronized void markNotified(Order o) {
        o.notified = true;
        save();
    }

    public synchronized String json(UUID buyer) {
        expire();
        StringBuilder b = new StringBuilder("[");
        for (int i = orders.size() - 1; i >= 0; i--) {
            Order o = orders.get(i);
            if (!o.buyer.equals(buyer)) continue;
            if (b.length() > 1) b.append(',');
            b.append("{\"id\":").append(Listing.quote(o.id))
                    .append(",\"summary\":").append(Listing.quote(o.summary))
                    .append(",\"delivery\":").append(o.delivery)
                    .append(",\"state\":").append(Listing.quote(o.state.name())).append('}');
        }
        return b.append(']').toString();
    }

    private void expire() {
        long now = clock.getAsLong();
        boolean changed = orders.removeIf(o -> o.state != State.OPEN && now - o.created > HISTORY);
        for (Order o : orders) {
            if (o.state == State.OPEN && now - o.created > LIFE) {
                o.state = State.EXPIRED;
                o.notified = false;
                changed = true;
            }
        }
        if (changed) save();
    }

    private void save() {
        Properties p = new Properties();
        for (Order o : orders) {
            p.setProperty(o.id + ".delivery", Boolean.toString(o.delivery));
            p.setProperty(o.id + ".fee", o.fee);
            p.setProperty(o.id + ".off", Integer.toString(o.off));
            p.setProperty(o.id + ".qty", Integer.toString(o.qty));
            p.setProperty(o.id + ".shop", o.shop);
            p.setProperty(o.id + ".offer", o.offer);
            p.setProperty(o.id + ".summary", o.summary);
            p.setProperty(o.id + ".buyer", o.buyer.toString());
            p.setProperty(o.id + ".created", Long.toString(o.created));
            p.setProperty(o.id + ".state", o.state.name());
            p.setProperty(o.id + ".notified", Boolean.toString(o.notified));
        }
        try {
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                p.store(out, "CashierShop orders");
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
