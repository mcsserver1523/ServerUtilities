package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.COMMAND;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class TeleportRequestsTest {
    private final Clock clock = mock(Clock.class);
    private final ServerUtilitiesPlugin plugin = mock(ServerUtilitiesPlugin.class);
    private final TeleportRequests requests = new TeleportRequests(plugin, clock);
    private MockedStatic<Bukkit> bukkit;
    private Player alex, steve, bob;

    @BeforeEach
    void setup() {
        bukkit = mockStatic(Bukkit.class);
        when(plugin.configInt("teleport.timeout-seconds", 60)).thenReturn(10);
        alex = player("Alex");
        steve = player("Steve");
        bob = player("Bob");
    }

    @AfterEach
    void close() {
        bukkit.close();
    }

    private Player player(String name) {
        var player = mock(Player.class);
        when(player.getName()).thenReturn(name);
        when(player.isOnline()).thenReturn(true);
        when(player.canSee(any(Player.class))).thenReturn(true);
        when(player.getLocation()).thenReturn(new Location(null, name.length(), 64, 0));
        when(player.teleportAsync(any(Location.class), eq(COMMAND))).thenReturn(CompletableFuture.completedFuture(true));
        bukkit.when(() -> Bukkit.getPlayerExact(name)).thenReturn(player);
        return player;
    }

    private Command command(String name) {
        var command = mock(Command.class);
        when(command.getName()).thenReturn(name);
        return command;
    }

    private void run(Player player, String name, String... args) {
        assertTrue(requests.onCommand(player, command(name), name, args));
    }

    @Test
    void visitRequiresRecipientConsentAndCannotBeReversedOrReplayed() {
        run(alex, "tpa", "Steve");
        run(alex, "tpahere", "Steve");
        run(bob, "tpaccept", "Alex");
        verify(alex, never()).teleportAsync(any(Location.class), eq(COMMAND));
        var location = new Location(null, 10, 70, 20);
        when(steve.getLocation()).thenReturn(location);
        run(steve, "tpaccept");
        run(steve, "tpaccept");
        verify(alex).teleportAsync(location, COMMAND);
        verify(steve, never()).teleportAsync(any(Location.class), eq(COMMAND));
    }

    @Test
    void namedReplySelectsInviteAndDenialConsumesOtherRequest() {
        run(alex, "tpa", "Steve");
        run(bob, "tpahere", "Steve");
        run(steve, "tpaccept");
        assertEquals(List.of("Alex", "Bob"), requests.onTabComplete(steve, command("tpaccept"), "", new String[]{""}));
        run(steve, "tpaccept", "bob");
        verify(steve).teleportAsync(bob.getLocation(), COMMAND);
        run(steve, "tpdeny");
        run(steve, "tpaccept");
        verify(alex, never()).teleportAsync(any(Location.class), eq(COMMAND));
        verify(alex).sendMessage(Messages.text("tp.declined", "Steve"));
    }

    @Test
    void timeoutAndQuitInvalidateBothDirections() {
        run(alex, "tpa", "Steve");
        when(clock.millis()).thenReturn(10000L);
        run(steve, "tpaccept");
        run(alex, "tpa", "Steve");
        run(steve, "tpahere", "Alex");
        var quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(alex);
        requests.onQuit(quit);
        run(steve, "tpaccept");
        run(alex, "tpaccept");
        verify(alex, never()).teleportAsync(any(Location.class), eq(COMMAND));
    }

    @Test
    void rejectsSelfHiddenAndOfflineTargets() {
        run(alex, "tpa", "Alex");
        run(alex, "tpa", "Missing");
        when(alex.canSee(steve)).thenReturn(false);
        run(alex, "tpa", "Steve");
        when(alex.canSee(steve)).thenReturn(true);
        run(steve, "tpaccept");
        run(alex, "tpaccept");
        verify(alex, never()).teleportAsync(any(Location.class), eq(COMMAND));
    }

    @Test
    void reportsCancelledTeleportToBothPlayers() {
        when(alex.teleportAsync(any(Location.class), eq(COMMAND))).thenReturn(CompletableFuture.completedFuture(false));
        run(alex, "tpa", "Steve");
        run(steve, "tpaccept");
        String failure = Messages.text("tp.failed", "Alex", "Steve");
        verify(alex).sendMessage(failure);
        verify(steve).sendMessage(failure);
    }
}
