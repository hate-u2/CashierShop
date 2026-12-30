package dev.hateu2.cashiershop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** Every finished sale, one appended line each, so saving stays cheap. No Bukkit. */
public final class Sales {
    public record Sale(long time, String order, String store, String storeName, UUID seller, String sellerName,
                       UUID buyer, String buyerName, String summary, String delivery) {
        private String line() {
            return String.join("\t", Long.toString(time), order, store, clean(storeName), seller.toString(),
                    clean(sellerName), buyer.toString(), clean(buyerName), clean(summary), clean(delivery));
        }
    }

    private final Path file;
    private final List<Sale> sales = new ArrayList<>();

    public Sales(Path file) throws IOException {
        this.file = file;
        if (!Files.exists(file)) return;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] p = line.split("\t", -1);
            if (p.length != 10) continue; // a half-written line after a crash
            try {
                sales.add(new Sale(Long.parseLong(p[0]), p[1], p[2], p[3], UUID.fromString(p[4]), p[5],
                        UUID.fromString(p[6]), p[7], p[8], p[9]));
            } catch (IllegalArgumentException ignored) { }
        }
    }

    public synchronized void add(Sale sale) throws IOException {
        sales.add(sale);
        Files.writeString(file, sale.line() + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    /** Newest first. */
    public synchronized List<Sale> find(Predicate<Sale> wanted, int limit) {
        List<Sale> out = new ArrayList<>();
        for (int i = sales.size() - 1; i >= 0 && out.size() < limit; i--) {
            if (wanted.test(sales.get(i))) out.add(sales.get(i));
        }
        return out;
    }

    public synchronized boolean bought(UUID buyer, String store) {
        return sales.stream().anyMatch(s -> s.buyer.equals(buyer) && s.store.equals(store) && !s.delivery.equals("buy order"));
    }

    private static String clean(String s) { return s.replaceAll("[\t\r\n]+", " "); }
}
