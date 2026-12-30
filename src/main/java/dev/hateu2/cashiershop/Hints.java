package dev.hateu2.cashiershop;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** Tab hints for the plain commands. Always returns a list, so the game never offers player names instead. */
final class Hints implements TabCompleter {
    private final Stores stores;
    private final Orders orders;
    private final Companies companies;

    Hints(Stores stores, Orders orders, Companies companies) {
        this.stores = stores;
        this.orders = orders;
        this.companies = companies;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p) || args.length == 0) return List.of();
        String typed = args[args.length - 1].toLowerCase();
        return options(p, command.getName(), args).stream()
                .filter(o -> o.toLowerCase().startsWith(typed)).distinct().toList();
    }

    private List<String> options(Player p, String command, String[] args) {
        int n = args.length;
        String first = args[0].toLowerCase();
        String second = n > 1 ? args[1].toLowerCase() : "";
        switch (command) {
            case "store" -> {
                if (n == 1) return List.of("name", "desc", "news");
                if (n != 2) return List.of();
                return switch (first) {
                    case "name" -> List.of("<store_name>");
                    case "desc" -> List.of("<description>");
                    case "news" -> List.of("<announcement>", "off");
                    default -> List.of();
                };
            }
            case "shopset" -> {
                if (n == 1) return List.of("bundle", "sale", "coupon", "buy");
                if (n == 2) return switch (first) {
                    case "bundle" -> List.of("add", "clear");
                    case "sale" -> List.of("<percent_1_to_90>", "off");
                    case "coupon" -> List.of("<code>", "off");
                    default -> List.of();
                };
                if (n == 3 && !second.equals("off")) return switch (first) {
                    case "sale" -> List.of("<hours_1_to_168>");
                    case "coupon" -> List.of("<percent_1_to_90>");
                    default -> List.of();
                };
                return List.of();
            }
            case "delivery" -> {
                if (n == 1) return List.of("help", "create", "depot", "auto", "requests", "accept", "drop", "jobs", "hand", "pay");
                Companies.Company mine = companies.all().stream()
                        .filter(c -> c.owner.equals(p.getUniqueId())).findFirst().orElse(null);
                List<String> out = new ArrayList<>();
                if (n == 2 && first.equals("create")) out.add("<company_name>");
                if (n == 2 && first.equals("hand")) {
                    orders.deliveries().stream().filter(o -> companies.job(p, o) != null).forEach(o -> out.add(o.id));
                }
                if (mine != null && (first.equals("accept") || first.equals("drop"))) {
                    for (Store s : stores.all()) {
                        if (!s.courier.equals(mine.id)) continue;
                        if (n == 2 && (first.equals("drop") || !s.accepted)) out.add(s.id);
                        if (n == 3 && first.equals("accept") && s.id.equals(args[1])) out.add(String.valueOf(s.split));
                    }
                }
                return out;
            }
            default -> {
                return List.of(); // /cashier and /value take nothing
            }
        }
    }
}
