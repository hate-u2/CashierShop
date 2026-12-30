package dev.hateu2.cashiershop;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.LongSupplier;

/** Known players, login codes and sessions. No passwords. No Bukkit, safe from any thread. */
public final class Accounts {
    private static final long CODE_LIFE = 5 * 60_000, SESSION_LIFE = 24 * 3_600_000L;
    private static final int MAX_TRIES = 5;

    public record Player(UUID uuid, String name, String skin) { }
    private record Session(UUID uuid, long until) { }
    private static final class Code {
        String code;
        long until;
        int tries;
    }

    private final Path file;
    private final LongSupplier clock;
    private final SecureRandom random = new SecureRandom();
    private final Properties data = new Properties();
    private final Map<String, Session> sessions = new HashMap<>();
    private final Map<UUID, Code> codes = new HashMap<>();
    private final Map<String, long[]> limits = new HashMap<>(); // key -> {window end, uses}

    public Accounts(Path file, LongSupplier clock) throws IOException {
        this.file = file;
        this.clock = clock;
        if (Files.exists(file)) {
            try (Reader in = Files.newBufferedReader(file)) { data.load(in); }
        }
        migrate(file.resolveSibling("accounts.properties"));
    }

    /** Keeps names, skins and emerald totals from 0.5.0, then deletes the old file with its password hashes. */
    private void migrate(Path old) throws IOException {
        if (!Files.exists(old)) return;
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(old)) { p.load(in); }
        for (String key : p.stringPropertyNames()) {
            if (key.startsWith("spent.")) data.setProperty(key, p.getProperty(key));
            if (key.endsWith(".uuid")) {
                String user = key.substring(0, key.length() - 5), uuid = p.getProperty(key);
                data.setProperty("name." + uuid, p.getProperty(user + ".name", user));
                data.setProperty("skin." + uuid, p.getProperty(user + ".skin", ""));
            }
        }
        save();
        Files.delete(old);
    }

    /** True while this key has been used no more than max times in the window. */
    public synchronized boolean allow(String key, int max, long windowMillis) {
        long now = clock.getAsLong();
        limits.values().removeIf(v -> v[0] <= now);
        long[] v = limits.computeIfAbsent(key, k -> new long[]{now + windowMillis, 0});
        return ++v[1] <= max;
    }

    /** Called when a player joins. */
    public synchronized void seen(UUID uuid, String name, String skin) throws IOException {
        if (name.equals(data.getProperty("name." + uuid)) && skin.equals(data.getProperty("skin." + uuid))) return;
        data.setProperty("name." + uuid, name);
        data.setProperty("skin." + uuid, skin);
        save();
    }

    public synchronized Player player(UUID uuid) {
        String name = data.getProperty("name." + uuid);
        return name == null ? null : new Player(uuid, name, data.getProperty("skin." + uuid, ""));
    }

    public synchronized Player byName(String name) {
        for (String key : data.stringPropertyNames()) {
            if (key.startsWith("name.") && data.getProperty(key).equalsIgnoreCase(name)) {
                return player(UUID.fromString(key.substring(5)));
            }
        }
        return null;
    }

    /** A fresh 6 digit login code. It replaces any older code of the same player. */
    public synchronized String newCode(UUID uuid) {
        Code c = new Code();
        c.code = String.format("%06d", random.nextInt(1_000_000));
        c.until = clock.getAsLong() + CODE_LIFE;
        codes.put(uuid, c);
        return c.code;
    }

    /** A new session token, or null. The code dies after 5 wrong tries. */
    public synchronized String login(UUID uuid, String code) {
        Code c = codes.get(uuid);
        if (c == null || c.until <= clock.getAsLong()) return null;
        if (!MessageDigest.isEqual(c.code.getBytes(StandardCharsets.UTF_8), code.getBytes(StandardCharsets.UTF_8))) {
            if (++c.tries >= MAX_TRIES) codes.remove(uuid);
            return null;
        }
        codes.remove(uuid);
        byte[] token = new byte[32];
        random.nextBytes(token);
        String session = Base64.getUrlEncoder().withoutPadding().encodeToString(token);
        sessions.put(session, new Session(uuid, clock.getAsLong() + SESSION_LIFE));
        return session;
    }

    public synchronized UUID user(String session) {
        Session s = session == null ? null : sessions.get(session);
        return s == null || s.until <= clock.getAsLong() ? null : s.uuid;
    }

    public synchronized void logout(String session) {
        if (session != null) sessions.remove(session);
    }

    /** Fun-only emerald counter. */
    public synchronized String spent(UUID uuid) {
        return data.getProperty("spent." + uuid, "0");
    }

    public synchronized void addSpent(UUID uuid, BigDecimal value) throws IOException {
        data.setProperty("spent." + uuid, new BigDecimal(spent(uuid)).add(value).stripTrailingZeros().toPlainString());
        save();
    }

    private void save() throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (Writer out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
            data.store(out, "CashierShop players");
        }
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
