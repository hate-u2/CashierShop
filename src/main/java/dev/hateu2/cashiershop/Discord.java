package dev.hateu2.cashiershop;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.logging.Logger;

/** Talks to DiscordSRV by reflection, so it is not needed to build the plugin. */
public final class Discord {
    enum Result { SENT, NOT_LINKED, UNAVAILABLE }

    private final Logger log;

    Discord(Logger log) { this.log = log; }

    boolean post(String channel, String message) {
        try {
            var srv = org.bukkit.Bukkit.getPluginManager().getPlugin("DiscordSRV");
            if (srv == null || !srv.isEnabled()) return false;
            Class<?> util = Class.forName("github.scarsz.discordsrv.util.DiscordUtil", true, srv.getClass().getClassLoader());
            Object target = util.getMethod("getTextChannelById", String.class).invoke(null, channel);
            if (target == null) return false;
            for (Method m : util.getMethods()) {
                if (m.getName().equals("sendMessage") && m.getParameterCount() == 2
                        && m.getParameterTypes()[0].isInstance(target) && m.getParameterTypes()[1] == String.class) {
                    m.invoke(null, target, message);
                    return true;
                }
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            log.warning("Could not post to Discord: " + e);
        }
        return false;
    }

    Result send(UUID player, String message) {
        try {
            var srv = org.bukkit.Bukkit.getPluginManager().getPlugin("DiscordSRV");
            if (srv == null || !srv.isEnabled()) return Result.UNAVAILABLE;
            ClassLoader loader = srv.getClass().getClassLoader();
            Object links = srv.getClass().getMethod("getAccountLinkManager").invoke(srv);
            if (links == null) return Result.UNAVAILABLE;
            Class<?> manager = Class.forName("github.scarsz.discordsrv.objects.managers.AccountLinkManager", true, loader);
            String id = (String) manager.getMethod("getDiscordId", UUID.class).invoke(links, player);
            if (id == null) return Result.NOT_LINKED;
            Class<?> util = Class.forName("github.scarsz.discordsrv.util.DiscordUtil", true, loader);
            Object user = util.getMethod("getUserById", String.class).invoke(null, id);
            if (user == null) return Result.UNAVAILABLE;
            for (Method m : util.getMethods()) {
                if (m.getName().equals("privateMessage") && m.getParameterCount() == 2) {
                    m.invoke(null, user, message);
                    return Result.SENT;
                }
            }
            return Result.UNAVAILABLE;
        } catch (ReflectiveOperationException | LinkageError e) {
            log.warning("Could not reach DiscordSRV: " + e);
            return Result.UNAVAILABLE;
        }
    }
}
