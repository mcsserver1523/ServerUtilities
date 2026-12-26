package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class BanManagerTest {
    @Test
    void quotedReasonAndExpiryAreRecalculatedAtLogin() {
        var ban = BanManager.parse(new String[]{"Steve", "\"Damaged", "the", "spawn\"", "2"}, 1000);
        assertEquals(1000 + Duration.ofDays(2).toMillis(), ban.expires());
        assertEquals("You are banned. Reason: \"Damaged the spawn\"\nPlease come back in 02d 00h 00m 00s. "
            + "If you believe this was a mistake, please contact a staff member.", ban.message(1000));
        assertTrue(ban.message(1000 + 1000 * (3600 + 60 + 1)).contains("01d 22h 58m 59s"));
        assertTrue(ban.message(ban.expires() - 1).contains("00d 00h 00m 01s"));
        assertTrue(ban.active(ban.expires() - 1));
        assertFalse(ban.active(ban.expires()));
        assertTrue(BanManager.parse(new String[]{"Steve", "\"Reason\"", "0"}, 0).active(Long.MAX_VALUE));
    }

    @Test
    void malformedBansAreRejected() {
        for (String invalid : new String[]{"-1", "1.5", "days", "2147483648"}) {
            assertThrows(IllegalArgumentException.class,
                () -> BanManager.parse(new String[]{"Alex", "\"reason\"", invalid}, 0));
        }
        for (String reason : new String[]{"reason", "\"\"", "\"   \"", "\"bad", "bad\""}) {
            assertThrows(IllegalArgumentException.class,
                () -> BanManager.parse(new String[]{"Alex", reason, "1"}, 0));
        }
    }

    @Test
    void pardonHandlesOfflinePluginBansAndFallsBackToVanilla() {
        var store = mock(DataStore.class);
        var bans = new BanManager(store);
        var sender = mock(CommandSender.class);
        var command = mock(Command.class);
        when(command.getName()).thenReturn("pardon");
        var id = UUID.randomUUID();
        var offline = mock(org.bukkit.OfflinePlayer.class);
        when(offline.getUniqueId()).thenReturn(id);
        String[] args = {"Alex"};
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayerIfCached("Alex")).thenReturn(offline);
            bans.onCommand(sender, command, "pardon", args);
            verifyNoInteractions(store);
            when(sender.hasPermission("minecraft.command.pardon")).thenReturn(true);
            when(store.bannedPlayers(anyLong())).thenReturn(java.util.List.of("Alex", "Bob"));
            assertEquals(java.util.List.of("Alex"), bans.onTabComplete(sender, command, "pardon", new String[]{"al"}));
            when(store.activeBan(eq(id), anyLong())).thenReturn(PlayerBan.create("Reason", 0, 0), (PlayerBan) null);
            when(store.unban(id)).thenReturn(true);
            assertTrue(bans.onCommand(sender, command, "pardon", args));
            verify(store).unban(id);
            bukkit.verify(() -> Bukkit.dispatchCommand(sender, "minecraft:pardon Alex"), never());
            assertTrue(bans.onCommand(sender, command, "pardon", args));
            bukkit.verify(() -> Bukkit.dispatchCommand(sender, "minecraft:pardon Alex"));
            when(sender.hasPermission("minecraft.command.pardon")).thenReturn(false);
            when(sender.hasPermission("serverutilities.admin")).thenReturn(true);
            assertTrue(bans.onCommand(sender, command, "pardon", new String[]{id.toString()}));
            verify(store, times(2)).unban(id);
        }
    }

    @Test
    void onlyAdminCanBanByNameAndUnbanById() {
        var store = mock(DataStore.class);
        var bans = new BanManager(store);
        var sender = mock(CommandSender.class);
        var command = mock(Command.class);
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(command.getName()).thenReturn("ban");
        when(sender.getName()).thenReturn("Operator");
        String[] args = {"Alex", "\"Spawn", "damage\"", "0"};
        bans.onCommand(sender, command, "ban", args);
        verifyNoInteractions(store);
        when(sender.hasPermission("serverutilities.admin")).thenReturn(true);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Alex")).thenReturn(player);
            bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
            assertTrue(bans.onCommand(sender, command, "ban", args));
            var recorded = ArgumentCaptor.forClass(PlayerBan.class);
            verify(store).ban(eq(id), recorded.capture(), anyLong(), eq("Operator"));
            assertEquals("Spawn damage", recorded.getValue().reason());
            verify(player).kick(Component.text(recorded.getValue().message(0)));
            when(command.getName()).thenReturn("unban");
            when(store.unban(id)).thenReturn(true);
            assertTrue(bans.onCommand(sender, command, "unban", new String[]{id.toString()}));
            verify(store).unban(id);
        }
    }
}
