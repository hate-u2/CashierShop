package dev.hateu2.cashiershop;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** A store as the website sees it. Plain data. */
public record StorePage(String id, UUID owner, String ownerName, String skin, String name, String description,
                        String wall, String awning, String stripe, String painting, List<String> decor, String feeText,
                        String courier, String news, String titleColor, String effect, String backdrop) {

    String json(double stars, int reviews) {
        return "{\"id\":" + q(id) + ",\"owner\":" + q(owner.toString()) + ",\"ownerName\":" + q(ownerName)
                + ",\"skin\":" + q(skin) + ",\"name\":" + q(name) + ",\"description\":" + q(description)
                + ",\"wall\":" + q(wall) + ",\"awning\":" + q(awning) + ",\"stripe\":" + q(stripe)
                + ",\"painting\":" + q(painting) + ",\"decor\":"
                + decor.stream().map(Listing::quote).collect(Collectors.joining(",", "[", "]"))
                + ",\"feeText\":" + q(feeText) + ",\"courier\":" + q(courier) + ",\"news\":" + q(news)
                + ",\"titleColor\":" + q(titleColor) + ",\"effect\":" + q(effect) + ",\"backdrop\":" + q(backdrop) + ",\"stars\":" + stars + ",\"reviews\":" + reviews + "}";
    }

    private static String q(String s) { return Listing.quote(s); }
}
