# CashierShop (step 5) by hateu2

Paper 26.3 plugin with chest shops and a built-in website.

## Build and run
1. Needs JDK 25 and Gradle 9.1 or newer. In this folder: `gradle build`
2. Copy `build/libs/CashierShop-0.7.0.jar` into the server's `plugins` folder and start the server.
3. Open https://localhost:8001 on the same PC. The certificate is self-made, so click past the warning once.

## Make a shop
1. Place a chest yourself (chests placed before the plugin was installed must be broken and placed again) and put the stock in it.
2. Put a sign on the chest, type `[shop]`, close the sign.
3. Right-click the sign. Drop the item to sell (left) and the price (right), adjust amounts, press the emerald block.

4. Stand next to the shop, look at the sign or chest and type `/cashier`.

## Log in (needs DiscordSRV)
Link Discord in game with `/discord link`. On the website type your Minecraft name, then the 6 digit code the bot sends you. You must have joined once with this version installed, and allow direct messages. Old passwords are deleted on first start.

## Store pages
`/store` lists your stores (up to `max-stores-per-player`) and opens the decorating menu: name, description, banner wall, two awning colours, painting, 9 shelf decorations. In a shop's setup menu, the middle chest button picks which store it is on.

## Order and collect
Keep an empty shulker box in the shop chest. Order on the website, then right-click the cashier twice with the payment.

## Delivery
In `/store`: stand by your shop and set the delivery section, set the fee, switch delivery on. Keep copper ingots in each shop chest: every delivery uses some up (more for longer trips). Buyers choose "Order with delivery", stay online, and right-click the golem twice with price plus fee. Nothing is taken until then. If they do not collect in time, the order moves to the cashier.

## Reviews and history
Buyers who collected an order can leave one review per store. Sales are kept in `sales.log`. Only the buyer and seller see the buyer's name. Sales from before 0.6.0 are not listed.

## Operator commands
`/cashiershop` (or `/cshop`) shows clickable help; the game suggests the rest while you type. Permission: `cashiershop.admin` (ops).
`reload` re-reads config.yml, values.yml, shops.yml and stores.yml and restarts the website. If a file has a YAML mistake, nothing is reloaded. The game overwrites shops.yml and stores.yml when something changes, so reload right after editing them. Couriers set off again after a shop reload. Replacing the jar still needs a server restart.

## Emeralds (just for fun)
The website shows what each price is "worth" and how much you have spent (counted from the payments you hand over). `/value` shows the worth of the held item. Edit `values.yml` and restart. Custom items go in `custom`; every condition in a rule must match:

    custom:
      - item-model: "myplugin:ruby"
        value: 25
      - name: "Magic Stick"
        value: 5
      - data-key: "myplugin:ruby_id"
        value: 25

## Crashes
Each pickup is written to `trades.log` (BEGIN, then DONE) and the world is saved right after. This shrinks the risk but cannot remove it: a crash in the middle can still lose or duplicate items. After a crash, check the last lines of the log against the chest and the player.

## Website address (plugins/CashierShop/config.yml, restart after editing)
| You want | public-url | Also set |
|---|---|---|
| Local test | `https://localhost:8001` | nothing |
| Server IP, no domain | `""` | forward/open the port |
| Domain behind Caddy (easiest real https) | `https://shop.example.com` | `certificate: proxy` |
| Domain with your own certificate | `https://shop.example.com:8001` | `certificate: file`, `bind: 0.0.0.0` |

A Caddyfile for the proxy option:

    shop.example.com {
        reverse_proxy 127.0.0.1:8001
    }

## Not included
Pictures for banners, beds and a few other special items (they show the name only).
