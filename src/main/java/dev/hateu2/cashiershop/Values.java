package dev.hateu2.cashiershop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** The fun-only emerald value of every item, from values.yml. Also the /value command. */
final class Values implements CommandExecutor {
    private static final Map<String, Double> STARTERS = Map.ofEntries(
            Map.entry("dirt", 0.1), Map.entry("cobblestone", 0.1), Map.entry("sand", 0.1),
            Map.entry("gravel", 0.1), Map.entry("oak_log", 0.5), Map.entry("coal", 0.5),
            Map.entry("iron_ingot", 2.0), Map.entry("gold_ingot", 3.0), Map.entry("emerald", 1.0),
            Map.entry("diamond", 10.0), Map.entry("netherite_ingot", 60.0), Map.entry("elytra", 100.0));

    private final JavaPlugin plugin;
    private YamlConfiguration yml;

    Values(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    void reload() {
        File file = new File(plugin.getDataFolder(), "values.yml");
        yml = YamlConfiguration.loadConfiguration(file);
        boolean changed = false;
        if (!yml.contains("default")) {
            yml.set("default", 1.0);
            yml.set("custom", List.of()); // see README for the format
            changed = true;
        }
        // List every item, adding ones that a new Minecraft version brought.
        for (Material m : Material.values()) {
            if (m.isLegacy() || !m.isItem() || m.isAir()) continue;
            String path = "items." + m.getKey().getKey();
            if (!yml.contains(path)) {
                yml.set(path, STARTERS.getOrDefault(m.getKey().getKey(), 1.0));
                changed = true;
            }
        }
        if (changed) {
            try {
                yml.save(file);
            } catch (IOException e) {
                plugin.getLogger().warning("Could not save values.yml: " + e.getMessage());
            }
        }
    }

    BigDecimal of(ItemStack stack, int amount) {
        return BigDecimal.valueOf(unit(stack)).multiply(BigDecimal.valueOf(amount)).stripTrailingZeros();
    }

    private double unit(ItemStack stack) {
        ItemMeta meta = stack.getItemMeta();
        for (Map<?, ?> rule : yml.getMapList("custom")) {
            if (meta != null && matches(rule, meta) && rule.get("value") instanceof Number n) return n.doubleValue();
        }
        return yml.getDouble("items." + stack.getType().getKey().getKey(), yml.getDouble("default", 1.0));
    }

    /** Every condition written in a rule must match. A rule with no condition matches nothing. */
    private static boolean matches(Map<?, ?> rule, ItemMeta meta) {
        boolean any = false;
        if (rule.get("item-model") instanceof String model) {
            if (!meta.hasItemModel() || !meta.getItemModel().toString().equals(model)) return false;
            any = true;
        }
        if (rule.get("name") instanceof String name) {
            Component shown = meta.hasDisplayName() ? meta.displayName() : meta.hasItemName() ? meta.itemName() : null;
            if (shown == null || !PlainTextComponentSerializer.plainText().serialize(shown).equals(name)) return false;
            any = true;
        }
        if (rule.get("data-key") instanceof String text) {
            NamespacedKey key = NamespacedKey.fromString(text);
            if (key == null || !meta.getPersistentDataContainer().getKeys().contains(key)) return false;
            any = true;
        }
        return any;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) return true;
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held.isEmpty()) {
            player.sendMessage(Component.text("Hold an item first.", NamedTextColor.RED));
        } else {
            player.sendMessage(held.effectiveName().append(Component.text(" x" + held.getAmount() + " is worth "
                    + of(held, held.getAmount()).toPlainString() + " emeralds (just for fun).", NamedTextColor.GREEN)));
        }
        return true;
    }
}
