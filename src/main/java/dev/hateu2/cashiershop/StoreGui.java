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
            DECOR = 27, DELIVERS = 37, SPLIT = 38, NEWS = 12, COLOR = 19, BACKDROP = 20, EFFECT = 21, FEE_LESS = 40, FEE = 41, FEE_MORE = 42, BACK = 45, DELETE = 53;

    /** store == null is the list screen. */
    private static final class Screen implements InventoryHolder {
        final Store store;
        Inventory inventory;
        Screen(Store store) { this.store = store; }
        @Override public Inventory getInventory() { return inventory; }
    }

    private static final String[] COLORS = {"white", "gold", "red", "pink", "lime", "aqua", "violet"};
    private static final String[] EFFECTS = {"none", "hearts", "sparkles", "snow", "emeralds"};

    Companies companies;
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
                || !name && !args[0].equalsIgnoreCase("desc") && !args[0].equalsIgnoreCase("news")) {
            say(player, "Type /store and pick a store first.", NamedTextColor.RED);
            return true;
        }
        String text = String.join(" ", List.of(args).subList(1, args.length)).strip();
        int max = name ? 32 : 140;
        if (text.isEmpty() || text.startsWith("<") || text.length() > max) {
            say(player, "Use 1 to " + max + " characters.", NamedTextColor.RED);
            return true;
        }
        if (name) store.name = text;
        else if (args[0].equalsIgnoreCase("news")) store.news = text.equalsIgnoreCase("off") ? "" : text;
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
        inv.setItem(NEWS, button(Material.BELL, "Announcement", s.news.isEmpty() ? "None" : s.news, "Click to change (type off to remove)"));
        inv.setItem(COLOR, button(Material.PINK_DYE, "Title colour: " + s.titleColor, "Click to change"));
        inv.setItem(BACKDROP, button(s.backdrop == null ? Material.GLASS : s.backdrop, "Page background", "Drop a block here"));
        inv.setItem(EFFECT, button(Material.FIREWORK_STAR, "Page effect: " + s.effect, "Click to change"));
        Companies.Company company = companies.get(s.courier);
        String who = s.courier.equals("self") ? "I deliver by hand" : company == null ? "off"
                : company.name + (s.accepted ? "" : " (waiting for them)");
        inv.setItem(DELIVERS, button(s.courier.equals("off") ? Material.GRAY_DYE : Material.LIME_DYE,
                "Delivery: " + who, "Click: off, by hand, then each company"));
        inv.setItem(SPLIT, button(Material.GOLD_NUGGET, "Company share: " + s.split + "%",
                "Left +10, right -10", "The company has to agree."));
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
        boolean right = e.isRightClick();
        // Opening or closing inventories inside a click event is unsafe, so act next tick.
        Bukkit.getScheduler().runTask(plugin, () -> click(player, screen, slot, cursor, shift, right));
    }

    private void click(Player player, Screen screen, int slot, ItemStack cursor, boolean shift, boolean right) {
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
            case NAME, DESC, NEWS -> {
                String cmd = "/store " + (slot == NAME ? "name " : slot == DESC ? "desc " : "news ");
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
            case COLOR -> s.titleColor = next(COLORS, s.titleColor);
            case EFFECT -> s.effect = next(EFFECTS, s.effect);
            case BACKDROP -> s.backdrop = block ? cursor.getType() : null;
            case DELIVERS -> {
                List<String> options = new ArrayList<>(List.of("off", "self"));
                companies.all().forEach(c -> options.add(c.id));
                s.courier = options.get((options.indexOf(s.courier) + 1) % options.size());
                s.accepted = false;
                companies.ask(s);
            }
            case SPLIT -> {
                s.split = Math.max(0, Math.min(100, s.split + (right ? -10 : 10)));
                s.accepted = false;
                companies.ask(s);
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

    private static String next(String[] all, String now) {
        return all[(List.of(all).indexOf(now) + 1) % all.length];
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
