package de.serverutilities;

import static org.mockito.Mockito.*;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.junit.jupiter.api.Test;

class ScoreboardTitleTest {
    @Test
    void customTitleUsesConfiguredColorsAndFormatting() throws Exception {
        var config = new YamlConfiguration();
        config.loadFromString("scoreboard:\n  title: \"&b&lMy Server\"");
        var plugin = mock(ServerUtilitiesPlugin.class);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.configString(anyString(), anyString())).thenCallRealMethod();
        when(plugin.isFeatureEnabled("scoreboard-enabled")).thenReturn(true);

        var manager = mock(ScoreboardManager.class);
        var board = mock(Scoreboard.class);
        var objective = mock(Objective.class);
        var player = mock(Player.class);
        when(manager.getNewScoreboard()).thenReturn(board);
        when(board.registerNewObjective("serverutils", "dummy", "§b§lMy Server")).thenReturn(objective);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScoreboardManager).thenReturn(manager);
            new ServerScoreboardManager(plugin, null).apply(player);
            verify(objective).setDisplaySlot(DisplaySlot.SIDEBAR);
            verify(player).setScoreboard(board);
        }
    }
}
