package dev.hateu2.cashiershop;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** stores.yml */
final class Stores {
    private final JavaPlugin plugin;
    private final File file;
    private final Map<String, Store> stores = new LinkedHashMap<>();

    Stores(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "stores.yml");
        load();
    }

    Store get(String id) { return stores.get(id); }

    Iterable<Store> all() { return stores.values(); }

    List<Store> of(UUID owner) { return stores.values().stream().filter(s -> s.owner.equals(owner)).toList(); }

    int max() { return Math.max(1, Math.min(9, plugin.getConfig().getInt("max-stores-per-player", 5))); }

    /** Null when the player is at the limit. */
    Store create(UUID owner, String playerName) {
        int count = of(owner).size();
        if (count >= max()) return null;
        Store s = new Store(UUID.randomUUID().toString().substring(0, 8), owner,
                playerName + "'s store" + (count == 0 ? "" : " " + (count + 1)));
        stores.put(s.id, s);
        save();
        return s;
    }

    /** The store of a shop. Shops without one go into the owner's first store. */
    Store forShop(Shop shop) {
        Store s = stores.get(shop.store);
        if (s != null && s.owner.equals(shop.owner)) return s;
        List<Store> own = of(shop.owner);
        s = own.isEmpty() ? create(shop.owner, shop.ownerName) : own.getFirst();
        shop.store = s.id;
        return s;
    }

    void delete(Store s) {
        stores.remove(s.id);
        save();
    }

    /** Reads stores.yml again. Keeps the old stores if that fails. */
    void reload() {
        Map<String, Store> old = new LinkedHashMap<>(stores);
        stores.clear();
        try {
            load();
        } catch (RuntimeException e) {
            stores.clear();
            stores.putAll(old);
            throw e;
        }
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        for (String id : yml.getKeys(false)) {
            ConfigurationSection c = yml.getConfigurationSection(id);
            if (c == null) continue;
            Store s = new Store(id, UUID.fromString(c.getString("owner")), c.getString("name", "Store"));
            s.description = c.getString("description", "");
            s.wall = material(c.getString("wall"), s.wall);
            s.awning = material(c.getString("awning"), s.awning);
            s.stripe = material(c.getString("stripe"), s.stripe);
            s.painting = c.getString("painting", "none");
            for (int i = 0; i < Store.DECOR; i++) s.decor[i] = decode(c.getString("decor." + i));
            s.courier = c.getString("courier", c.getBoolean("delivers") ? "self" : "off");
            s.split = c.getInt("split", 50);
            s.accepted = c.getBoolean("accepted");
            s.news = c.getString("news", "");
            s.titleColor = c.getString("title-color", "white");
            s.effect = c.getString("effect", "none");
            s.backdrop = material(c.getString("backdrop"), null);
            ItemStack fee = decode(c.getString("fee"));
            if (fee != null) s.fee = fee;
            s.feeAmount = c.getInt("fee-amount", 1);
            stores.put(id, s);
        }
    }

    void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (Store s : stores.values()) {
            ConfigurationSection c = yml.createSection(s.id);
            c.set("owner", s.owner.toString());
            c.set("name", s.name);
            c.set("description", s.description);
            c.set("wall", s.wall.name());
            c.set("awning", s.awning.name());
            c.set("stripe", s.stripe.name());
            c.set("painting", s.painting);
            for (int i = 0; i < Store.DECOR; i++) c.set("decor." + i, encode(s.decor[i]));
            c.set("courier", s.courier);
            c.set("split", s.split);
            c.set("accepted", s.accepted);
            c.set("news", s.news);
            c.set("title-color", s.titleColor);
            c.set("effect", s.effect);
            c.set("backdrop", s.backdrop == null ? null : s.backdrop.name());
            c.set("fee", encode(s.fee));
            c.set("fee-amount", s.feeAmount);
        }
        try {
            yml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save stores.yml: " + e.getMessage());
        }
    }

    private static Material material(String name, Material other) {
        Material m = name == null ? null : Material.matchMaterial(name);
        return m == null ? other : m;
    }

    private static String encode(ItemStack s) {
        return s == null ? null : Base64.getEncoder().encodeToString(s.serializeAsBytes());
    }

    private static ItemStack decode(String s) {
        return s == null ? null : ItemStack.deserializeBytes(Base64.getDecoder().decode(s));
    }
}
