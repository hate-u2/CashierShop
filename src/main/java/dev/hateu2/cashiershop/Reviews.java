package dev.hateu2.cashiershop;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import java.util.UUID;

/** One review per player per store. No Bukkit, safe from any thread. */
public final class Reviews {
    public record Review(UUID author, int stars, String text, long time) { }

    private final Path file;
    private final Properties data = new Properties(); // store.author -> stars \n time \n text

    public Reviews(Path file) throws IOException {
        this.file = file;
        if (Files.exists(file)) {
            try (Reader in = Files.newBufferedReader(file)) { data.load(in); }
        }
    }

    public synchronized String put(String store, UUID author, int stars, String text, long now) {
        if (stars < 1 || stars > 5) return "Pick 1 to 5 stars";
        text = text.replaceAll("\\p{Cntrl}+", " ").strip();
        if (text.length() > 200) return "Keep the review under 200 characters";
        data.setProperty(store + "." + author, stars + "\n" + now + "\n" + text);
        save();
        return null;
    }

    public synchronized boolean remove(String store, UUID author) {
        if (data.remove(store + "." + author) == null) return false;
        save();
        return true;
    }

    private void save() {
        try {
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                data.store(out, "CashierShop reviews");
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Newest first. */
    public synchronized java.util.List<Review> of(String store) {
        return data.stringPropertyNames().stream().filter(k -> k.startsWith(store + ".")).map(k -> {
            String[] v = data.getProperty(k).split("\n", 3);
            return new Review(UUID.fromString(k.substring(store.length() + 1)), Integer.parseInt(v[0]),
                    v.length > 2 ? v[2] : "", Long.parseLong(v[1]));
        }).sorted((a, b) -> Long.compare(b.time(), a.time())).toList();
    }
}
