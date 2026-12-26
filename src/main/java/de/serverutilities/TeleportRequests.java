package de.serverutilities;

import static de.serverutilities.Messages.text;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;

final class TeleportRequests implements TabExecutor, Listener {
    private record Request(Player sender, Player recipient, boolean here, long expires) {}

    private final ServerUtilitiesPlugin plugin;
    private final Clock clock;
    private final List<Request> pending = new ArrayList<>();

    TeleportRequests(ServerUtilitiesPlugin plugin, Clock clock) {
        this.plugin = plugin;
        this.clock = clock;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        pending.removeIf(r -> r.sender == player || r.recipient == player);
    }

    private void expire() {
        long now = clock.millis();
        pending.removeIf(r -> now >= r.expires);
    }

    private Stream<Request> incoming(Player player) {
        return pending.stream().filter(r -> r.recipient == player)
            .filter(r -> r.sender.isOnline() && player.canSee(r.sender) && r.sender.canSee(player));
    }

    private static boolean sending(Command command) {
        return command.getName().equals("tpa") || command.getName().equals("tpahere");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(text("players.only"));
            return true;
        }
        expire();
        if (sending(command)) {
            if (args.length != 1) return false;
            send(player, Bukkit.getPlayerExact(args[0]), command.getName().equals("tpahere"));
        } else {
            if (args.length > 1) return false;
            respond(player, args, command.getName().equals("tpaccept"));
        }
        return true;
    }

    private void send(Player sender, Player recipient, boolean here) {
        if (recipient == sender) {
            sender.sendMessage(text("tp.self"));
        } else if (recipient == null || !sender.canSee(recipient) || !recipient.canSee(sender)) {
            sender.sendMessage(text("tp.offline"));
        } else if (pending.stream().anyMatch(r -> r.sender == sender && r.recipient == recipient)) {
            // A second command must never reverse the direction of an outstanding request.
            sender.sendMessage(text("tp.pending", recipient.getName()));
        } else {
            int seconds = Math.max(1, plugin.configInt("teleport.timeout-seconds", 60));
            pending.add(new Request(sender, recipient, here, clock.millis() + seconds * 1000L));
            sender.sendMessage(text("tp.sent", recipient.getName(), seconds));
            recipient.sendMessage(text(here ? "tp.invite" : "tp.visit", sender.getName())
                + " " + text("tp.reply", seconds, sender.getName(), sender.getName()));
        }
    }

    private void respond(Player player, String[] args, boolean accept) {
        var candidates = incoming(player)
            .filter(p -> args.length == 0 || p.sender.getName().equalsIgnoreCase(args[0])).toList();
        if (candidates.isEmpty()) {
            player.sendMessage(text("tp.none"));
            return;
        }
        if (candidates.size() > 1) {
            player.sendMessage(text("tp.choose", String.join(", ", candidates.stream().map(r -> r.sender.getName()).toList())));
            return;
        }
        Request request = candidates.getFirst();
        Player sender = request.sender;
        pending.remove(request);
        if (!accept) {
            player.sendMessage(text("tp.denied", sender.getName()));
            sender.sendMessage(text("tp.declined", player.getName()));
            return;
        }
        Player traveler = request.here ? player : sender;
        Player destination = request.here ? sender : player;
        traveler.teleportAsync(destination.getLocation(), TeleportCause.COMMAND).whenComplete((ok, error) -> {
            String key = error == null && Boolean.TRUE.equals(ok) ? "tp.done" : "tp.failed";
            String message = text(key, traveler.getName(), destination.getName());
            if (sender.isOnline()) sender.sendMessage(message);
            if (player.isOnline()) player.sendMessage(message);
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player) || args.length != 1) return List.of();
        expire();
        Stream<? extends Player> options = sending(command)
            ? Bukkit.getOnlinePlayers().stream().filter(p -> p != player && player.canSee(p) && p.canSee(player))
            : incoming(player).map(Request::sender);
        return options.map(Player::getName).filter(name -> name.regionMatches(true, 0, args[0], 0, args[0].length()))
            .sorted().toList();
    }
}
