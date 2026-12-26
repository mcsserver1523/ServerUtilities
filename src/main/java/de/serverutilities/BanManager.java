package de.serverutilities;

import static de.serverutilities.Messages.text;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.TreeSet;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

final class BanManager implements TabExecutor, Listener {
    private static final Pattern UUID_FORMAT = Pattern.compile("(?i)[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}");
    private static final Pattern ARGUMENTS = Pattern.compile("\"([^\"]+)\" +([0-9]+)");
    private final DataStore store;

    BanManager(DataStore store) {
        this.store = store;
    }

    static PlayerBan parse(String[] args, long now) {
        if (args.length < 3) {
            throw new IllegalArgumentException();
        }
        var input = ARGUMENTS.matcher(String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
        if (!input.matches()) {
            throw new IllegalArgumentException();
        }
        return PlayerBan.create(input.group(1).trim(), Integer.parseInt(input.group(2)), now);
    }

    private UUID resolve(String target) {
        if (UUID_FORMAT.matcher(target).matches()) {
            return UUID.fromString(target);
        }
        if (!target.matches("[A-Za-z0-9_]{1,16}")) {
            return null;
        }
        var online = Bukkit.getPlayerExact(target);
        if (online != null) {
            return online.getUniqueId();
        }
        var cached = Bukkit.getOfflinePlayerIfCached(target);
        if (cached != null) {
            return cached.getUniqueId();
        }
        var accounts = store.players().getConfigurationSection("players");
        if (accounts != null) {
            for (String id : accounts.getKeys(false)) {
                if (target.equalsIgnoreCase(accounts.getString(id + ".name"))) {
                    return UUID.fromString(id);
                }
            }
        }
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean pardon = command.getName().equalsIgnoreCase("pardon");
        boolean vanillaPardon = pardon && sender.hasPermission("minecraft.command.pardon");
        if (!vanillaPardon && !sender.hasPermission("serverutilities.admin")) {
            sender.sendMessage(ChatColor.RED + text("command.denied"));
            return true;
        }
        boolean remove = pardon || command.getName().equalsIgnoreCase("unban");
        if (remove ? args.length != 1 : args.length < 3) {
            return false;
        }
        UUID id = resolve(args[0]);
        // Vanilla can resolve profiles that are no longer in the server cache.
        if (vanillaPardon && args[0].matches("[A-Za-z0-9_]{1,16}") &&
                (id == null || store.activeBan(id, System.currentTimeMillis()) == null)) {
            Bukkit.dispatchCommand(sender, "minecraft:pardon " + args[0]);
            return true;
        }
        if (id == null) {
            sender.sendMessage(ChatColor.RED + text("ban.unknown"));
            return true;
        }
        if (remove) {
            boolean removed = store.unban(id);
            sender.sendMessage((removed ? ChatColor.GREEN : ChatColor.RED)
                + text(removed ? "ban.removed" : "ban.none", args[0]));
            return true;
        }
        long now = System.currentTimeMillis();
        PlayerBan ban;
        try {
            ban = parse(args, now);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        store.ban(id, ban, now, sender.getName());
        Player player = Bukkit.getPlayer(id);
        if (player != null) {
            player.kick(Component.text(ban.message(now)));
        }
        sender.sendMessage(ChatColor.GREEN + text("ban.added", args[0], ban.reason()));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        boolean vanillaPardon = command.getName().equalsIgnoreCase("pardon")
            && sender.hasPermission("minecraft.command.pardon");
        if (args.length != 1 || (!vanillaPardon && !sender.hasPermission("serverutilities.admin"))) {
            return List.of();
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        if (!command.getName().equalsIgnoreCase("ban")) {
            var names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            names.addAll(store.bannedPlayers(System.currentTimeMillis()));
            if (vanillaPardon) {
                for (var player : Bukkit.getBannedPlayers()) {
                    if (player.getName() != null) {
                        names.add(player.getName());
                    }
                }
            }
            return names.stream().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }
        return Bukkit.getOnlinePlayers().stream().map(Player::getName)
            .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(AsyncPlayerPreLoginEvent event) {
        long now = System.currentTimeMillis();
        PlayerBan ban = store.activeBan(event.getUniqueId(), now);
        if (ban != null) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, Component.text(ban.message(now)));
        }
    }

    // Also cover a ban issued between async authentication and the actual join, or a plugin reload.
    boolean admit(Player player) {
        long now = System.currentTimeMillis();
        PlayerBan ban = store.activeBan(player.getUniqueId(), now);
        if (ban != null) {
            player.kick(Component.text(ban.message(now)));
            return false;
        }
        store.unban(player.getUniqueId()); // Remove an expired row only after a successful login.
        return true;
    }
}
