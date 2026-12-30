package dev.hateu2.cashiershop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** /store: the list of your store pages and the decorating screen. Items are only copied, never taken. */
final class StoreGui implements CommandExecutor, Listener {
    private static final int NAME = 10, DESC = 11, WALL = 13, AWNING = 14, STRIPE = 15, PAINTING = 16,
            DECOR = 27, DELIVERS = 37, SPOT = 38, FEE_LESS = 40, FEE = 41, FEE_MORE = 42, BACK = 45, DELETE = 53;

    /** store == null is the list screen. */
    private static final class Screen implements InventoryHolder {
        final Store store;
        Inventory inventory;
        Screen(Store store) { this.store = store; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private final Stores stores;
    private final ShopStore shops;
    private final CashierShop plugin;
    private final Map<UUID, String> editing = new HashMap<>();

    StoreGui(CashierShop plugin, Stores stores, ShopStore shops) {
        this.plugin = plugin;
        this.stores = stores;
        this.shops = shops;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) return true;
        if (args.length == 0) {
            openList(player);
            return true;
        }
        Store store = stores.get(editing.getOrDefault(player.getUniqueId(), ""));
        boolean name = args[0].equalsIgnoreCase("name");
        if (store == null || !store.owner.equals(player.getUniqueId()) && !player.hasPermission("cashiershop.admin")
                || args.length < 2
                || !name && !args[0].equalsIgnoreCase("desc")) {
            say(player, "Type /store and pick a store first.", NamedTextColor.RED);
            return true;
        }
        String text = String.join(" ", List.of(args).subList(1, args.length)).strip();
        int max = name ? 32 : 140;
        if (text.isEmpty() || text.length() > max) {
            say(player, "Use 1 to " + max + " characters.", NamedTextColor.RED);
            return true;
        }
        if (name) store.name = text;
        else store.description = text;
        stores.save();
        open(player, store);
        return true;
    }

    private void openList(Player player) {
        Screen screen = new Screen(null);
        screen.inventory = Bukkit.createInventory(screen, 9, Component.text("Your stores"));
        List<Store> own = stores.of(player.getUniqueId());
        for (int i = 0; i < own.size() && i < 9; i++) {
            screen.inventory.setItem(i, button(Material.CHEST, own.get(i).name, "Click to decorate"));
        }
        if (own.size() < stores.max()) {
            screen.inventory.setItem(own.size(), button(Material.LIME_DYE, "New store page", "Click to make one"));
        }
        player.openInventory(screen.inventory);
    }

    void open(Player player, Store s) {
        editing.put(player.getUniqueId(), s.id);
        Screen screen = new Screen(s);
        screen.inventory = Bukkit.createInventory(screen, 54, Component.text(s.name));
        draw(screen);
        player.openInventory(screen.inventory);
    }

    private void draw(Screen screen) {
        Store s = screen.store;
        Inventory inv = screen.inventory;
        ItemStack filler = button(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 54; i++) inv.setItem(i, filler);
        inv.setItem(NAME, button(Material.NAME_TAG, "Name: " + s.name, "Click to change"));
        inv.setItem(DESC, button(Material.WRITABLE_BOOK, "Description", s.description.isEmpty() ? "None yet" : s.description, "Click to change"));
        inv.setItem(WALL, button(s.wall, "Banner wall", "Drop a block here"));
        inv.setItem(AWNING, button(s.awning, "Awning colour 1", "Drop a block here (wool looks best)"));
        inv.setItem(STRIPE, button(s.stripe, "Awning colour 2", "Drop a block here"));
        inv.setItem(PAINTING, button(Material.PAINTING, "Painting: " + s.painting, "Click to change"));
        inv.setItem(DECOR - 5, button(Material.ITEM_FRAME, "Shelf decorations", "Drop items below.", "Click with an empty hand to remove."));
        for (int i = 0; i < Store.DECOR; i++) inv.setItem(DECOR + i, s.decor[i] == null ? null : s.decor[i].clone());
        inv.setItem(DELIVERS, button(s.delivers ? Material.LIME_DYE : Material.GRAY_DYE,
                "Delivery: " + (s.delivers ? "on" : "off"), "Each delivery costs you copper", "from the shop chest, even if free."));
        inv.setItem(SPOT, button(Material.COPPER_BLOCK, "Delivery section",
                s.delivery == null ? "Not set" : s.delivery.getBlockX() + " " + s.delivery.getBlockY() + " " + s.delivery.getBlockZ(),
                "Click to set it where you stand"));
        inv.setItem(FEE_LESS, button(Material.RED_CONCRETE, "Lower fee", "0 = free for buyers"));
        ItemStack fee = s.fee.clone();
        fee.setAmount(Math.max(1, Math.min(s.feeAmount, fee.getMaxStackSize())));
        ItemMeta meta = fee.getItemMeta();
        meta.lore(List.of(Component.text("Delivery fee: " + s.feeAmount, NamedTextColor.YELLOW),
                Component.text("Drop an item to change the currency", NamedTextColor.GRAY)));
        fee.setItemMeta(meta);
        inv.setItem(FEE, fee);
        inv.setItem(FEE_MORE, button(Material.LIME_CONCRETE, "Higher fee"));
        inv.setItem(BACK, button(Material.ARROW, "Back to your stores"));
        inv.setItem(DELETE, button(Material.BARRIER, "Delete store", "Only when no shop uses it.", "Shift-click to confirm."));
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Screen screen)) return;
        if (!(e.getWhoClicked() instanceof Player player)) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) {
            // Picking items up in your own inventory is fine, moving them into the menu is not.
            if (e.isShiftClick() || e.getClick() == ClickType.DOUBLE_CLICK) e.setCancelled(true);
            return;
        }
        e.setCancelled(true);
        int slot = e.getRawSlot();
        ItemStack cursor = e.getCursor().isEmpty() ? null : e.getCursor().clone();
        boolean shift = e.isShiftClick();
        // Opening or closing inventories inside a click event is unsafe, so act next tick.
        Bukkit.getScheduler().runTask(plugin, () -> click(player, screen, slot, cursor, shift));
    }

    private void click(Player player, Screen screen, int slot, ItemStack cursor, boolean shift) {
        if (player.getOpenInventory().getTopInventory() != screen.inventory) return;
        Store s = screen.store;
        if (s == null) {
            List<Store> own = stores.of(player.getUniqueId());
            if (slot < own.size()) open(player, own.get(slot));
            else if (slot == own.size()) {
                Store made = stores.create(player.getUniqueId(), player.getName());
                if (made != null) open(player, made);
            }
            return;
        }
        if (stores.get(s.id) != s) return;
        boolean block = cursor != null && cursor.getType().isBlock() && cursor.getType().isOccluding();
        switch (slot) {
            case NAME, DESC -> {
                String cmd = "/store " + (slot == NAME ? "name " : "desc ");
                player.closeInventory();
                player.sendMessage(Component.text("Click here, type the new text, press enter.", NamedTextColor.YELLOW)
                        .clickEvent(ClickEvent.suggestCommand(cmd)));
                return;
            }
            case WALL -> { if (block) s.wall = cursor.getType(); }
            case AWNING -> { if (block) s.awning = cursor.getType(); }
            case STRIPE -> { if (block) s.stripe = cursor.getType(); }
            case PAINTING -> {
                int i = List.of(Store.PAINTINGS).indexOf(s.painting);
                s.painting = Store.PAINTINGS[(i + 1) % Store.PAINTINGS.length];
            }
            case DELIVERS -> s.delivers = !s.delivers;
            case SPOT -> {
                boolean near = shops.all().stream().anyMatch(shop -> shop.store.equals(s.id)
                        && shop.chest.getWorld().equals(player.getWorld())
                        && shop.chest.getLocation().distanceSquared(player.getLocation()) <= 256);
                if (!near) say(player, "Stand within 16 blocks of a shop in this store.", NamedTextColor.RED);
                else {
                    s.delivery = player.getLocation().clone();
                    s.delivery.setPitch(0);
                }
            }
            case FEE -> {
                if (cursor != null && !Tag.SHULKER_BOXES.isTagged(cursor.getType())) {
                    s.fee = cursor.asOne();
                    s.feeAmount = cursor.getAmount();
                }
            }
            case FEE_LESS -> s.feeAmount = Math.max(0, s.feeAmount - (shift ? 16 : 1));
            case FEE_MORE -> s.feeAmount = Math.min(999, s.feeAmount + (shift ? 16 : 1));
            case BACK -> {
                openList(player);
                return;
            }
            case DELETE -> {
                if (!shift) return;
                if (shops.all().stream().anyMatch(shop -> shop.store.equals(s.id))) {
                    say(player, "Move or break its shops first.", NamedTextColor.RED);
                    return;
                }
                stores.delete(s);
                openList(player);
                return;
            }
            default -> {
                if (slot < DECOR || slot >= DECOR + Store.DECOR) return;
                s.decor[slot - DECOR] = cursor == null || Tag.SHULKER_BOXES.isTagged(cursor.getType()) ? null : cursor.asOne();
            }
        }
        stores.save();
        draw(screen);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Screen) e.setCancelled(true);
    }

    private static ItemStack button(Material type, String name, String... lines) {
        ItemStack stack = new ItemStack(type);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text(name).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        for (String line : lines) lore.add(Component.text(line, NamedTextColor.GRAY));
        meta.lore(lore);
        stack.setItemMeta(meta);
        return stack;
    }

    private static void say(Player player, String text, NamedTextColor color) {
        player.sendMessage(Component.text(text, color));
    }
}
