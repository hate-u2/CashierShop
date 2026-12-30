package dev.hateu2.cashiershop;

/** One website row. Plain data, so the web thread never touches Bukkit. */
public record Listing(String id, String offer, String item, String name, int amount, String payItem, String payName,
                      int payAmount, String seller, int stock, boolean custom, String worth,
                      String store, String world, int x, int y, int z, String fee, String feeText) {

    /** "x y z", plus the world when it is not the overworld. */
    String where() {
        return x + " " + y + " " + z + (world.equals("world") ? "" : " (" + world + ")");
    }

    String json() {
        return "{\"id\":" + quote(id) + ",\"offer\":" + quote(offer) + ",\"item\":" + quote(item) + ",\"name\":" + quote(name) + ",\"amount\":" + amount
                + ",\"payItem\":" + quote(payItem) + ",\"payName\":" + quote(payName)
                + ",\"payAmount\":" + payAmount + ",\"seller\":" + quote(seller)
                + ",\"stock\":" + stock + ",\"custom\":" + custom + ",\"worth\":" + quote(worth)
                + ",\"store\":" + quote(store) + ",\"where\":" + quote(where()) + ",\"feeText\":" + quote(feeText) + "}";
    }

    Listing withStock(int left) {
        return new Listing(id, offer, item, name, amount, payItem, payName, payAmount, seller, left, custom, worth,
                store, world, x, y, z, fee, feeText);
    }

    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
}
