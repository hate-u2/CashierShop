package dev.hateu2.cashiershop;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

/** /cashiershop for operators. Built with Brigadier, so the game shows hints while typing. */
final class AdminCommand {
    private final CashierShop plugin;
    private final ShopStore shops;
    private final Stores stores;
    private final Orders orders;
    private final Accounts accounts;
    private final Reviews reviews;
    private final StoreGui gui;

    AdminCommand(CashierShop plugin, ShopStore shops, Stores stores, Orders orders, Accounts accounts,
                 Reviews reviews, StoreGui gui) {
        this.plugin = plugin;
        this.shops = shops;
        this.stores = stores;
        this.orders = orders;
        this.accounts = accounts;
        this.reviews = reviews;
        this.gui = gui;
    }

    void register() {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> event.registrar()
                .register(tree().build(), "Manage CashierShop", List.of("cshop")));
    }

    private LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("cashiershop")
                .requires(source -> source.getSender().hasPermission("cashiershop.admin"))
                .executes(c -> run(c, this::help))
                .then(sub("help", this::help))
                .then(sub("reload", s -> reload(s, "all"))
                        .then(sub("all", s -> reload(s, "all")))
                        .then(sub("config", s -> reload(s, "config")))
                        .then(sub("shops", s -> reload(s, "shops")))
                        .then(sub("web", s -> reload(s, "web"))))
                .then(sub("info", this::info))
                .then(Commands.literal("shop")
                        .then(sub("list", s -> listShops(s, null))
                                .then(word("player", () -> shops.all().stream().map(x -> x.ownerName), this::listShops)))
                        .then(sub("info", this::shopInfo))
                        .then(sub("remove", this::removeShop)))
                .then(Commands.literal("store")
                        .then(sub("list", this::listStores))
                        .then(Commands.literal("edit").then(word("id", this::storeIds, this::editStore)))
                        .then(Commands.literal("delete").then(word("id", this::storeIds, this::deleteStore))))
                .then(Commands.literal("order")
                        .then(sub("list", this::listOrders))
                        .then(Commands.literal("cancel").then(word("id", this::orderIds, this::cancelOrder)))
                        .then(Commands.literal("topickup").then(word("id", this::deliveryIds, this::toPickup))))
                .then(Commands.literal("review")
                        .then(Commands.literal("remove").then(Commands.argument("store", StringArgumentType.word())
                                .suggests((c, b) -> suggest(b, storeIds()))
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .suggests((c, b) -> suggest(b, reviews.of(StringArgumentType.getString(c, "store"))
                                                .stream().map(r -> nameOf(r.author()))))
                                        .executes(c -> run(c, s -> removeReview(s,
                                                StringArgumentType.getString(c, "store"),
                                                StringArgumentType.getString(c, "player"))))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> sub(String name, Consumer<CommandSender> action) {
        return Commands.literal(name).executes(c -> run(c, action));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> word(
            String name, Supplier<Stream<String>> options, BiConsumer<CommandSender, String> action) {
        return Commands.argument(name, StringArgumentType.word())
                .suggests((c, b) -> suggest(b, options.get()))
                .executes(c -> run(c, s -> action.accept(s, StringArgumentType.getString(c, name))));
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggest(
            com.mojang.brigadier.suggestion.SuggestionsBuilder builder, Stream<String> options) {
        options.distinct().filter(o -> o.toLowerCase().startsWith(builder.getRemainingLowerCase()))
                .forEach(builder::suggest);
        return builder.buildFuture();
    }

    private static int run(CommandContext<CommandSourceStack> context, Consumer<CommandSender> action) {
        action.accept(context.getSource().getSender());
        return com.mojang.brigadier.Command.SINGLE_SUCCESS;
    }

    private Stream<String> storeIds() {
        return java.util.stream.StreamSupport.stream(stores.all().spliterator(), false).map(s -> s.id);
    }

    private Stream<String> orderIds() { return orders.allOpen().stream().map(o -> o.id); }

    private Stream<String> deliveryIds() { return orders.deliveries().stream().map(o -> o.id); }

    private void help(CommandSender sender) {
        say(sender, "CashierShop (click a line to type it)", NamedTextColor.GOLD);
        line(sender, "reload [all|config|shops|web]", "Re-read files and restart the website");
        line(sender, "info", "Counts and website address");
        line(sender, "shop list [player]", "Shops and their coordinates");
        line(sender, "shop info", "About the shop you look at");
        line(sender, "shop remove", "Remove the shop you look at");
        line(sender, "store list", "All store pages");
        line(sender, "store edit <id>", "Open a store's menu");
        line(sender, "store delete <id>", "Delete an empty store");
        line(sender, "order list", "Open orders");
        line(sender, "order cancel <id>", "Cancel an order");
        line(sender, "order topickup <id>", "Call back a courier");
        line(sender, "review remove <store> <player>", "Delete a review");
    }

    private static void line(CommandSender sender, String usage, String what) {
        int cut = usage.indexOf(" <") < 0 ? usage.indexOf(" [") : usage.indexOf(" <");
        String typed = "/cashiershop " + (cut < 0 ? usage : usage.substring(0, cut) + " ");
        sender.sendMessage(Component.text("/cashiershop " + usage, NamedTextColor.YELLOW)
                .append(Component.text("  " + what, NamedTextColor.GRAY))
                .clickEvent(ClickEvent.suggestCommand(typed))
                .hoverEvent(HoverEvent.showText(Component.text(what))));
    }

    private void reload(CommandSender sender, String what) {
        String problem = plugin.reload(what);
        say(sender, problem == null ? "Reloaded: " + what : problem,
                problem == null ? NamedTextColor.GREEN : NamedTextColor.RED);
    }

    private void info(CommandSender sender) {
        say(sender, "Version " + plugin.getPluginMeta().getVersion() + ": " + shops.all().size() + " shops, "
                + storeIds().count() + " stores, " + orders.allOpen().size() + " open orders, "
                + orders.deliveries().size() + " deliveries", NamedTextColor.GOLD);
        say(sender, "Website: " + plugin.websiteStatus(), NamedTextColor.GRAY);
        var discord = plugin.getServer().getPluginManager().getPlugin("DiscordSRV");
        say(sender, "DiscordSRV: " + (discord != null && discord.isEnabled() ? "running" : "missing, logins are off"),
                NamedTextColor.GRAY);
    }

    private void listShops(CommandSender sender, String player) {
        List<Shop> found = shops.all().stream()
                .filter(s -> player == null || s.ownerName.equalsIgnoreCase(player)).toList();
        say(sender, found.size() + " shops", NamedTextColor.GOLD);
        found.stream().limit(40).forEach(s -> say(sender, s.ownerName + " at " + where(s.chest)
                + " (stock " + s.stock + ", store " + s.store + ")", NamedTextColor.GRAY));
        if (found.size() > 40) say(sender, "Only the first 40 are shown, add a player name.", NamedTextColor.GRAY);
    }

    private Shop lookedAt(CommandSender sender) {
        if (sender instanceof Player player) {
            Block target = player.getTargetBlockExact(5);
            Shop shop = target == null ? null : shops.bySign(target);
            if (shop == null && target != null) shop = shops.byChest(target);
            if (shop != null) return shop;
        }
        say(sender, "Look at a shop sign or chest in game.", NamedTextColor.RED);
        return null;
    }

    private void shopInfo(CommandSender sender) {
        Shop s = lookedAt(sender);
        if (s == null) return;
        Store store = stores.get(s.store);
        say(sender, s.ownerName + "'s shop at " + where(s.chest) + ", stock " + s.stock + ", store "
                + (store == null ? "none" : store.name + " (" + store.id + ")"), NamedTextColor.GOLD);
    }

    private void removeShop(CommandSender sender) {
        Shop s = lookedAt(sender);
        if (s == null) return;
        shops.remove(s);
        say(sender, "Shop removed. Its open orders are cancelled. The chest and items stay.", NamedTextColor.GREEN);
    }

    private void listStores(CommandSender sender) {
        say(sender, storeIds().count() + " stores", NamedTextColor.GOLD);
        for (Store s : stores.all()) say(sender, s.id + "  " + s.name + " (" + nameOf(s.owner) + ")", NamedTextColor.GRAY);
    }

    private void editStore(CommandSender sender, String id) {
        Store s = stores.get(id);
        if (s == null) say(sender, "No store with that id.", NamedTextColor.RED);
        else if (sender instanceof Player player) gui.open(player, s);
        else say(sender, "Only usable in game.", NamedTextColor.RED);
    }

    private void deleteStore(CommandSender sender, String id) {
        Store s = stores.get(id);
        if (s == null) say(sender, "No store with that id.", NamedTextColor.RED);
        else if (shops.all().stream().anyMatch(x -> x.store.equals(id))) {
            say(sender, "Shops still use it. Remove or move them first.", NamedTextColor.RED);
        } else {
            stores.delete(s);
            say(sender, "Store deleted.", NamedTextColor.GREEN);
        }
    }

    private void listOrders(CommandSender sender) {
        var open = orders.allOpen();
        say(sender, open.size() + " open orders", NamedTextColor.GOLD);
        open.stream().limit(40).forEach(o -> say(sender, o.id + "  " + nameOf(o.buyer) + ": " + o.summary, NamedTextColor.GRAY));
    }

    private void cancelOrder(CommandSender sender, String id) {
        boolean done = orders.adminCancel(id);
        say(sender, done ? "Order cancelled." : "No open order with that id.", done ? NamedTextColor.GREEN : NamedTextColor.RED);
    }

    private void toPickup(CommandSender sender, String id) {
        var order = orders.deliveries().stream().filter(o -> o.id.equals(id)).findFirst().orElse(null);
        if (order == null) say(sender, "No delivery with that id.", NamedTextColor.RED);
        else {
            orders.toPickup(order);
            say(sender, "The order now waits at the cashier.", NamedTextColor.GREEN);
        }
    }

    private void removeReview(CommandSender sender, String store, String player) {
        Accounts.Player p = accounts.byName(player);
        boolean done = p != null && reviews.remove(store, p.uuid());
        say(sender, done ? "Review removed." : "No such review.", done ? NamedTextColor.GREEN : NamedTextColor.RED);
    }

    private String nameOf(java.util.UUID uuid) {
        Accounts.Player p = accounts.player(uuid);
        return p == null ? uuid.toString().substring(0, 8) : p.name();
    }

    private static String where(Block b) {
        return b.getX() + " " + b.getY() + " " + b.getZ() + " in " + b.getWorld().getName();
    }

    private static void say(CommandSender sender, String text, NamedTextColor color) {
        sender.sendMessage(Component.text(text, color));
    }
}
