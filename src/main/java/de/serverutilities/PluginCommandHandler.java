package de.serverutilities;

import static de.serverutilities.Messages.text;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public final class PluginCommandHandler implements CommandExecutor, TabCompleter {
    private final ServerUtilitiesPlugin plugin;
    private final EconomyManager economyManager;
    private final MarketManager marketManager;
    private final ServerScoreboardManager scoreboardManager;
    private final Map<UUID, DonationRequest> pendingDonations = new HashMap<>();

    public PluginCommandHandler(ServerUtilitiesPlugin plugin, EconomyManager economyManager, MarketManager marketManager, ServerScoreboardManager scoreboardManager) {
        this.plugin = plugin;
        this.economyManager = economyManager;
        this.marketManager = marketManager;
        this.scoreboardManager = scoreboardManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase()) {
            case "market" -> market(sender, args);
            case "balance" -> balance(sender, args);
            case "checkbalance" -> checkBalance(sender, args);
            case "checkhistory" -> checkHistory(sender, args);
            case "tode" -> deaths(sender, args);
            case "checktode" -> checkDeaths(sender, args);
            case "resetmarket" -> resetMarket(sender, args);
            case "sell" -> sell(sender);
            case "sellall" -> sellAll(sender);
            case "setmarket" -> setMarket(sender);
            case "settings" -> settings(sender, args);
            case "donate" -> donate(sender, args);
            case "donateconfirm" -> donateConfirm(sender, args);
            case "serverbank" -> serverBank(sender, args);
            default -> false;
        };
    }

    private boolean market(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(text("players.only"));
            return true;
        }
        if (!plugin.isFeatureEnabled("market-enabled")) {
            player.sendMessage(ChatColor.RED + text("market.off"));
            return true;
        }
        if (args.length == 0) {
            MarketGui.openMain(player, marketManager, false);
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("search")) {
            if (!plugin.isFeatureEnabled("market-search")) {
                player.sendMessage(ChatColor.RED + text("market.searchOff"));
                return true;
            }
            Material material = Material.matchMaterial(args[1]);
            if (material == null || !marketManager.isSellable(material)) {
                player.sendMessage(ChatColor.RED + text("market.missing"));
                return true;
            }
            MarketItem item = marketManager.getItem(material);
            MarketGui.openTrade(player, marketManager, material, item.category(), MarketGui.pageForItem(marketManager, item.category(), material), false);
            return true;
        }
        if (args.length != 3 || (!args[0].equalsIgnoreCase("buy") && !args[0].equalsIgnoreCase("sell"))) {
            player.sendMessage(ChatColor.RED + text("usage.market"));
            return true;
        }
        if (!plugin.isFeatureEnabled("direct-market-commands")) {
            player.sendMessage(ChatColor.RED + text("market.directOff"));
            return true;
        }
        Material material = Material.matchMaterial(args[1]);
        if (material == null || !marketManager.isSellable(material)) {
            player.sendMessage(ChatColor.RED + text("market.missing"));
            return true;
        }
        int amount;
        try {
            amount = Integer.parseInt(args[2]);
        } catch (NumberFormatException exception) {
            player.sendMessage(ChatColor.RED + text("number.invalid"));
            return true;
        }
        if (amount <= 0) {
            player.sendMessage(ChatColor.RED + text("number.positive"));
            return true;
        }
        if (args[0].equalsIgnoreCase("buy")) {
            commandBuy(player, material, amount);
        } else {
            commandSell(player, material, amount);
        }
        scoreboardManager.apply(player);
        return true;
    }

    private void commandBuy(Player player, Material material, int amount) {
        if (!hasInventorySpace(player, material, amount)) {
            player.sendMessage(ChatColor.RED + text("inventory.full"));
            return;
        }
        TradeQuote quote = marketManager.quote(material, TradeType.BUY, amount);
        if (!economyManager.withdraw(player, quote.total())) {
            player.sendMessage(ChatColor.RED + text("balance.low"));
            return;
        }
        addItems(player, material, amount);
        marketManager.applyTradeMovement(material, quote);
        economyManager.recordTrade(player, TradeType.BUY, material, amount, quote.unitPrice(), quote.total());
        player.sendMessage(ChatColor.GREEN + text("trade.bought", amount, MarketGui.readable(material), Money.format(quote.total())));
    }

    private void commandSell(Player player, Material material, int amount) {
        if (countMaterial(player, material) < amount) {
            player.sendMessage(ChatColor.RED + text("inventory.low"));
            return;
        }
        TradeQuote quote = marketManager.quote(material, TradeType.SELL, amount);
        if (quote.total().signum() <= 0) {
            player.sendMessage(ChatColor.RED + text("sell.tooSmall"));
            return;
        }
        removeMaterial(player, material, amount);
        economyManager.settleSale(player, material, quote, marketManager);
        player.sendMessage(ChatColor.GREEN + text("trade.sold", amount, MarketGui.readable(material), Money.format(quote.total())));
        refreshScoreboards();
    }

    private boolean hasInventorySpace(Player player, Material material, int amount) {
        int remaining = amount;
        int maxStackSize = material.getMaxStackSize();
        for (ItemStack content : player.getInventory().getStorageContents()) {
            if (content == null || content.getType().isAir()) {
                remaining -= maxStackSize;
            } else if (content.getType() == material && content.getAmount() < content.getMaxStackSize()) {
                remaining -= content.getMaxStackSize() - content.getAmount();
            }
            if (remaining <= 0) {
                return true;
            }
        }
        return false;
    }

    private void addItems(Player player, Material material, int amount) {
        int remaining = amount;
        int maxStackSize = material.getMaxStackSize();
        while (remaining > 0) {
            int stackAmount = Math.min(maxStackSize, remaining);
            player.getInventory().addItem(new ItemStack(material, stackAmount)).values()
                .forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
            remaining -= stackAmount;
        }
    }

    private int countMaterial(Player player, Material material) {
        int count = 0;
        for (ItemStack content : player.getInventory().getStorageContents()) {
            if (content != null && content.getType() == material) {
                count += content.getAmount();
            }
        }
        return count;
    }

    private void removeMaterial(Player player, Material material, int amount) {
        int remaining = amount;
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int index = 0; index < contents.length && remaining > 0; index++) {
            ItemStack content = contents[index];
            if (content == null || content.getType() != material) {
                continue;
            }
            int removed = Math.min(content.getAmount(), remaining);
            content.setAmount(content.getAmount() - removed);
            remaining -= removed;
            if (content.getAmount() <= 0) {
                contents[index] = null;
            }
        }
        player.getInventory().setStorageContents(contents);
    }

    private boolean balance(CommandSender sender, String[] args) {
        if (!commandEnabled(sender, "balance")) {
            return true;
        }
        if (!hasAdmin(sender)) {
            return true;
        }
        if (args.length != 3 && args.length != 2) {
            sender.sendMessage(ChatColor.RED + text("usage.balance"));
            return true;
        }
        String operation = args.length == 2 ? "set" : args[1].toLowerCase();
        BigDecimal value;
        try {
            value = Money.cents(Money.parse(args.length == 2 ? args[1] : args[2]));
        } catch (NumberFormatException exception) {
            sender.sendMessage(ChatColor.RED + text("number.invalid"));
            return true;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);
        if (!applyMoneyOperation(sender, target, operation, value)) {
            sender.sendMessage(ChatColor.RED + text("usage.balance"));
            return true;
        }
        if (target.getPlayer() != null) {
            scoreboardManager.apply(target.getPlayer());
        }
        if (sender instanceof Player admin) {
            scoreboardManager.apply(admin);
        }
        sender.sendMessage(ChatColor.GREEN + text("balance.player", target.getName(), Money.format(economyManager.getBalanceExact(target.getUniqueId()))));
        return true;
    }

    private boolean checkBalance(CommandSender sender, String[] args) {
        if (!commandEnabled(sender, "checkbalance")) {
            return true;
        }
        if (!hasAdmin(sender)) {
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(text("players.only"));
            return true;
        }
        if (args.length != 1) {
            sender.sendMessage(ChatColor.RED + text("usage.checkbalance"));
            return true;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);
        if (!plugin.isFeatureEnabled("balance-graphs")) {
            sender.sendMessage(ChatColor.GOLD + text("balance.player", target.getName(), Money.format(economyManager.getBalanceExact(target.getUniqueId()))));
            return true;
        }
        MarketGui.openPlayerHistory(player, economyManager, target, TimeRange.DAY);
        return true;
    }

    private boolean checkHistory(CommandSender sender, String[] args) {
        if (!commandEnabled(sender, "checkhistory")) {
            return true;
        }
        if (!hasAdmin(sender)) {
            return true;
        }
        if (args.length < 1 || args.length > 2) {
            sender.sendMessage(ChatColor.RED + text("usage.checkhistory"));
            return true;
        }
        int amount = plugin.configInt("history.default-command-amount", 25);
        if (args.length == 2) {
            try {
                amount = Integer.parseInt(args[1]);
            } catch (NumberFormatException exception) {
                sender.sendMessage(ChatColor.RED + text("number.invalid"));
                return true;
            }
            if (amount <= 0) {
                sender.sendMessage(ChatColor.RED + text("number.positive"));
                return true;
            }
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);
        List<String> history = economyManager.getHistory(target);
        sender.sendMessage(ChatColor.GOLD + text("history.player", amount, target.getName(), plugin.configInt("history.trade-retention-hours", 48)));
        if (history.isEmpty()) {
            sender.sendMessage(ChatColor.GRAY + text("history.empty"));
            return true;
        }
        history.stream().limit(amount).forEach(entry -> sender.sendMessage(ChatColor.GRAY + entry));
        return true;
    }

    private boolean deaths(CommandSender sender, String[] args) {
        if (!commandEnabled(sender, "tode")) {
            return true;
        }
        if (!hasAdmin(sender)) {
            return true;
        }
        if (args.length != 2) {
            sender.sendMessage(ChatColor.RED + text("usage.tode"));
            return true;
        }
        int value;
        try {
            value = Integer.parseInt(args[1]);
        } catch (NumberFormatException exception) {
            sender.sendMessage(ChatColor.RED + text("number.integer"));
            return true;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);
        economyManager.setDeaths(target, value);
        if (target.getPlayer() != null) {
            scoreboardManager.apply(target.getPlayer());
        }
        sender.sendMessage(ChatColor.GREEN + text("deaths.set", target.getName(), Math.max(0, value)));
        return true;
    }

    private boolean checkDeaths(CommandSender sender, String[] args) {
        if (!commandEnabled(sender, "checktode")) {
            return true;
        }
        if (!hasAdmin(sender)) {
            return true;
        }
        if (args.length != 1) {
            sender.sendMessage(ChatColor.RED + text("usage.checktode"));
            return true;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);
        sender.sendMessage(ChatColor.GOLD + text("deaths.player", target.getName(), economyManager.getDeaths(target.getUniqueId())));
        return true;
    }

    private boolean resetMarket(CommandSender sender, String[] args) {
        if (!commandEnabled(sender, "resetmarket")) {
            return true;
        }
        if (!hasAdmin(sender)) {
            return true;
        }
        if (args.length > 1) {
            sender.sendMessage(ChatColor.RED + text("usage.resetmarket"));
            return true;
        }
        if (args.length == 0) {
            int count = marketManager.resetAllPrices();
            sender.sendMessage(ChatColor.GREEN + text("market.resetAll", count));
            return true;
        }
        Material material = Material.matchMaterial(args[0]);
        if (material == null || !material.isItem() || material.isAir()) {
            sender.sendMessage(ChatColor.RED + text("market.unknown"));
            return true;
        }
        marketManager.resetPrice(material);
        sender.sendMessage(ChatColor.GREEN + text("market.reset", MarketGui.readable(material)));
        return true;
    }

    private boolean sell(CommandSender sender) {
        if (!plugin.isFeatureEnabled("sell-gui")) {
            sender.sendMessage(ChatColor.RED + text("sell.off"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(text("players.only"));
            return true;
        }
        if (!plugin.isFeatureEnabled("market-enabled")) {
            player.sendMessage(ChatColor.RED + text("market.off"));
            return true;
        }
        MarketGui.openSell(player, marketManager);
        return true;
    }

    private boolean sellAll(CommandSender sender) {
        if (!plugin.isFeatureEnabled("sellall")) {
            sender.sendMessage(ChatColor.RED + text("sell.allOff"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(text("players.only"));
            return true;
        }
        if (!plugin.isFeatureEnabled("market-enabled")) {
            player.sendMessage(ChatColor.RED + text("market.off"));
            return true;
        }
        MarketGui.openSellAll(player, marketManager);
        return true;
    }

    private boolean setMarket(CommandSender sender) {
        if (!commandEnabled(sender, "setmarket")) {
            return true;
        }
        if (!hasAdmin(sender)) {
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(text("players.only"));
            return true;
        }
        MarketGui.openMain(player, marketManager, true);
        player.sendMessage(ChatColor.YELLOW + text("market.help"));
        return true;
    }

    private boolean settings(CommandSender sender, String[] args) {
        if (!hasAdmin(sender)) {
            return true;
        }
        if (args.length > 0) {
            new SettingsCommand(plugin, marketManager, scoreboardManager).execute(sender, args);
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(ChatColor.YELLOW + text("players.only"));
            return true;
        }
        MarketGui.openSettings(player, plugin);
        return true;
    }

    private boolean donate(CommandSender sender, String[] args) {
        if (!plugin.isFeatureEnabled("donations") || !plugin.configBool("donations.enabled", true)) {
            sender.sendMessage(ChatColor.RED + text("donate.off"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(text("players.only"));
            return true;
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("serverkasse") || args[0].equalsIgnoreCase("serverbank"))) {
            if (!economyManager.serverBankEnabled()) {
                player.sendMessage(ChatColor.RED + text("bank.off"));
                return true;
            }
            BigDecimal amount = parsePositiveAmount(player, args[1]);
            if (amount == null) {
                return true;
            }
            sendDonationConfirmation(player, DonationRequest.serverBank(amount));
            return true;
        }
        if (args.length == 2 || (args.length == 3 && args[0].equalsIgnoreCase("player"))) {
            BigDecimal amount = parsePositiveAmount(player, args[args.length - 1]);
            if (amount == null) {
                return true;
            }
            String name = args[args.length - 2];
            OfflinePlayer target = Bukkit.getOfflinePlayer(name);
            if (!target.isOnline() && !target.hasPlayedBefore()) {
                player.sendMessage(ChatColor.RED + text("donate.unknown"));
                return true;
            }
            sendDonationConfirmation(player, DonationRequest.player(target.getUniqueId(), name, amount));
            return true;
        }
        player.sendMessage(ChatColor.RED + text("usage.donate"));
        return true;
    }

    private boolean donateConfirm(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(text("players.only"));
            return true;
        }
        if (args.length != 1) {
            return true;
        }
        DonationRequest request = pendingDonations.remove(player.getUniqueId());
        if (request == null || !request.token().equals(args[0])) {
            player.sendMessage(ChatColor.RED + text("donate.expired"));
            return true;
        }
        if (!plugin.isFeatureEnabled("donations") || !plugin.configBool("donations.enabled", true)
                || (request.serverBank() && !economyManager.serverBankEnabled())) {
            player.sendMessage(ChatColor.RED + text("donate.blocked"));
            return true;
        }
        if (!economyManager.withdraw(player, request.amount())) {
            player.sendMessage(ChatColor.RED + text("balance.low"));
            return true;
        }
        if (request.serverBank()) {
            BigDecimal serverAmount = request.amount();
            economyManager.addServerBank(serverAmount, text("log.donation", player.getName()));
            if (plugin.configBool("donations.broadcast-server-bank-donations", true)) {
                Bukkit.broadcastMessage(ChatColor.GOLD + text("donate.broadcast", player.getName(), Money.format(serverAmount)));
            }
        } else {
            BigDecimal bankShare = playerDonationTax(request.amount());
            BigDecimal playerShare = Money.cents(request.amount().subtract(bankShare));
            OfflinePlayer target = Bukkit.getOfflinePlayer(request.target());
            economyManager.addBalance(target, playerShare);
            economyManager.addServerBank(bankShare, text("log.tax", player.getName(), request.targetName()));
            player.sendMessage(ChatColor.GREEN + text("donate.sent", Money.format(playerShare), request.targetName(), Money.format(bankShare)));
            if (target.getPlayer() != null) {
                target.getPlayer().sendMessage(ChatColor.GREEN + text("donate.received", player.getName(), Money.format(playerShare)));
                scoreboardManager.apply(target.getPlayer());
            }
        }
        scoreboardManager.apply(player);
        refreshScoreboards();
        return true;
    }

    private boolean serverBank(CommandSender sender, String[] args) {
        if (!commandEnabled(sender, "serverbank")) {
            return true;
        }
        if (!hasAdmin(sender)) {
            return true;
        }
        if (!economyManager.serverBankEnabled()) {
            sender.sendMessage(ChatColor.RED + text("bank.off"));
            return true;
        }
        if (args.length >= 1 && (args[0].equalsIgnoreCase("in") || args[0].equalsIgnoreCase("out"))) {
            return showServerBankHistory(sender, args);
        }
        if (args.length != 2) {
            sender.sendMessage(ChatColor.RED + text("usage.serverbank"));
            return true;
        }
        BigDecimal amount;
        try {
            amount = Money.parse(args[1]);
        } catch (NumberFormatException exception) {
            sender.sendMessage(ChatColor.RED + text("number.invalid"));
            return true;
        }
        if (!applyServerBankOperation(sender, args[0].toLowerCase(), amount)) {
            sender.sendMessage(ChatColor.RED + text("usage.serverbank"));
            return true;
        }
        sender.sendMessage(ChatColor.GREEN + text("bank.balance", Money.format(economyManager.getServerBank())));
        refreshScoreboards();
        return true;
    }

    private boolean showServerBankHistory(CommandSender sender, String[] args) {
        if (args.length > 2) {
            sender.sendMessage(ChatColor.RED + text("usage.bankHistory"));
            return true;
        }
        int amount = plugin.configInt("server-bank.history.default-command-amount", 25);
        if (args.length == 2) {
            try {
                amount = Integer.parseInt(args[1]);
            } catch (NumberFormatException exception) {
                sender.sendMessage(ChatColor.RED + text("number.invalid"));
                return true;
            }
            if (amount <= 0) {
                sender.sendMessage(ChatColor.RED + text("number.positive"));
                return true;
            }
        }
        String direction = args[0].equalsIgnoreCase("in") ? "in" : "out";
        List<String> entries = economyManager.getServerBankEntries(direction);
        sender.sendMessage(ChatColor.GOLD + text("bank." + direction, amount));
        if (entries.isEmpty()) {
            sender.sendMessage(ChatColor.GRAY + text("history.empty"));
            return true;
        }
        entries.stream().limit(amount).forEach(entry -> sender.sendMessage(ChatColor.GRAY + entry));
        return true;
    }

    private void sendDonationConfirmation(Player player, DonationRequest request) {
        String token = UUID.randomUUID().toString().substring(0, 8);
        request = request.withToken(token);
        pendingDonations.put(player.getUniqueId(), request);
        BigDecimal bankShare = request.serverBank() ? request.amount() : playerDonationTax(request.amount());
        BigDecimal playerShare = request.serverBank() ? BigDecimal.ZERO : Money.cents(request.amount().subtract(bankShare));
        TextComponent message = new TextComponent(ChatColor.GREEN + text("donate.confirm"));
        message.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/donateconfirm " + token));
        message.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder(
            String.join("\n", text("donate.recipient", request.serverBank() ? text("bank.name") : request.targetName()),
                text("donate.player", Money.format(playerShare)), text("donate.bank", Money.format(bankShare)),
                text("donate.total", Money.format(request.amount())))
        ).create()));
        if (plugin.configBool("donations.require-click-confirmation", true)) {
            player.sendMessage(ChatColor.YELLOW + text("donate.hint"));
            player.spigot().sendMessage(message);
        } else {
            player.performCommand("donateconfirm " + token);
        }
    }

    private BigDecimal parsePositiveAmount(Player player, String raw) {
        try {
            BigDecimal amount = Money.cents(Money.parse(raw));
            if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                player.sendMessage(ChatColor.RED + text("amount.positive"));
                return null;
            }
            return amount;
        } catch (NumberFormatException exception) {
            player.sendMessage(ChatColor.RED + text("amount.invalid"));
            return null;
        }
    }

    private boolean applyMoneyOperation(CommandSender sender, OfflinePlayer target, String operation, BigDecimal amount) {
        if (amount.compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        switch (operation) {
            case "set" -> economyManager.setBalance(target, amount);
            case "add" -> economyManager.addBalance(target, amount);
            case "withdraw" -> {
                BigDecimal current = economyManager.getBalanceExact(target.getUniqueId());
                BigDecimal withdrawn = plugin.configBool("economy.allow-negative-admin-withdraw", false)
                    ? amount : withdrawableAmount(current, amount);
                economyManager.setBalance(target, current.subtract(withdrawn));
                creditAdmin(sender, withdrawn, text("withdraw.player", target.getName()));
            }
            case "remove" -> {
                BigDecimal current = economyManager.getBalanceExact(target.getUniqueId());
                economyManager.setBalance(target, current.subtract(withdrawableAmount(current, amount)));
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean applyServerBankOperation(CommandSender sender, String operation, BigDecimal amount) {
        if (amount.compareTo(BigDecimal.ZERO) < 0) {
            return false;
        }
        switch (operation) {
            case "set" -> economyManager.setServerBank(amount, text("log.set"));
            case "add" -> economyManager.addServerBank(amount, text("log.add"));
            case "withdraw" -> {
                BigDecimal current = economyManager.getServerBank();
                BigDecimal withdrawn = withdrawableAmount(current, amount);
                if (withdrawn.signum() == 0 || !economyManager.withdrawServerBank(withdrawn, text("log.adminWithdraw"))) {
                    sender.sendMessage(ChatColor.RED + text("withdraw.empty"));
                    return true;
                }
                creditAdmin(sender, withdrawn, text("withdraw.bank"));
            }
            case "remove" -> economyManager.setServerBank(economyManager.getServerBank().subtract(amount), text("log.remove"));
            default -> {
                return false;
            }
        }
        return true;
    }

    private BigDecimal withdrawableAmount(BigDecimal current, BigDecimal requested) {
        return current.min(requested).max(BigDecimal.ZERO);
    }

    private void creditAdmin(CommandSender sender, BigDecimal amount, String reason) {
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        if (sender instanceof Player admin) {
            economyManager.addBalance(admin, amount);
            admin.sendMessage(ChatColor.GREEN + text("withdraw.credit", reason, Money.format(amount)));
        } else {
            sender.sendMessage(ChatColor.YELLOW + text("withdraw.console", reason, Money.format(amount)));
        }
    }

    private boolean commandEnabled(CommandSender sender, String name) {
        if (plugin.configBool("commands." + name + "-enabled", true)) {
            return true;
        }
        sender.sendMessage(ChatColor.RED + text("command.off"));
        return false;
    }

    private BigDecimal playerDonationTax(BigDecimal amount) {
        return economyManager.serverBankEnabled()
            ? amount.multiply(percent("donations.player-tax-percent", 10.0)) : BigDecimal.ZERO;
    }

    private BigDecimal percent(String path, double fallback) {
        return BigDecimal.valueOf(Math.max(0.0, Math.min(100.0, plugin.configDouble(path, fallback))) / 100.0);
    }

    private void refreshScoreboards() {
        for (Player online : Bukkit.getOnlinePlayers()) {
            scoreboardManager.apply(online);
        }
    }

    private boolean hasAdmin(CommandSender sender) {
        if (sender.hasPermission("serverutilities.admin")) {
            return true;
        }
        sender.sendMessage(ChatColor.RED + text("command.denied"));
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> suggestions = new ArrayList<>();
        if (command.getName().equalsIgnoreCase("market")) {
            if (args.length == 1) {
                for (String option : List.of("buy", "sell", "search")) {
                    if (option.startsWith(args[0].toLowerCase())) {
                        suggestions.add(option);
                    }
                }
                return suggestions;
            }
            if (args.length == 2 && List.of("buy", "sell").contains(args[0].toLowerCase())) {
                String prefix = args[1].toUpperCase();
                for (MarketItem item : marketManager.allItems()) {
                    Material material = item.material();
                    if (material.name().startsWith(prefix)) {
                        suggestions.add(material.name().toLowerCase());
                        if (suggestions.size() >= 50) {
                            break;
                        }
                    }
                }
                return suggestions;
            }
            if (args.length == 2 && args[0].equalsIgnoreCase("search")) {
                return marketItemSuggestions(args[1]);
            }
            if (args.length == 3 && List.of("buy", "sell").contains(args[0].toLowerCase())) {
                return List.of("1", "8", "32", "64");
            }
            return suggestions;
        }
        if (command.getName().equalsIgnoreCase("donate")) {
            return donateSuggestions(args);
        }
        if (!sender.hasPermission("serverutilities.admin")) {
            return suggestions;
        }
        if (command.getName().equalsIgnoreCase("settings")) {
            return new SettingsCommand(plugin, marketManager, scoreboardManager).suggest(args);
        }
        if (args.length == 1 && List.of("balance", "checkbalance", "checkhistory", "tode", "checktode").contains(command.getName().toLowerCase())) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.getName().toLowerCase().startsWith(args[0].toLowerCase())) {
                    suggestions.add(player.getName());
                }
            }
        }
        if (args.length == 2 && command.getName().equalsIgnoreCase("balance")) {
            return List.of("set", "add", "withdraw", "remove");
        }
        if (args.length == 1 && command.getName().equalsIgnoreCase("serverbank")) {
            return List.of("set", "add", "withdraw", "remove", "in", "out");
        }
        if (args.length == 2 && command.getName().equalsIgnoreCase("serverbank") && List.of("in", "out").contains(args[0].toLowerCase())) {
            return List.of("10", "25", "50", "100");
        }
        if (args.length == 2 && command.getName().equalsIgnoreCase("checkhistory")) {
            return List.of("10", "25", "50", "100");
        }
        if (args.length == 1 && command.getName().equalsIgnoreCase("resetmarket")) {
            String prefix = args[0].toUpperCase();
            for (Material material : Material.values()) {
                if (material.isItem() && !material.isAir() && material.name().startsWith(prefix)) {
                    suggestions.add(material.name().toLowerCase());
                    if (suggestions.size() >= 50) {
                        break;
                    }
                }
            }
        }
        return suggestions;
    }

    private List<String> donateSuggestions(String[] args) {
        if (args.length == 1) {
            List<String> suggestions = new ArrayList<>();
            for (String option : List.of(Messages.language().equals("de") ? "serverkasse" : "serverbank", "player")) {
                if (option.startsWith(args[0].toLowerCase())) {
                    suggestions.add(option);
                }
            }
            suggestions.addAll(onlinePlayerSuggestions(args[0]));
            return suggestions;
        }
        if (args.length == 2) {
            if (args[0].equalsIgnoreCase("player")) {
                return onlinePlayerSuggestions(args[1]);
            }
            return amountSuggestions(args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("player")) {
            return amountSuggestions(args[2]);
        }
        return List.of();
    }

    private List<String> onlinePlayerSuggestions(String rawPrefix) {
        List<String> suggestions = new ArrayList<>();
        String prefix = rawPrefix.toLowerCase();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getName().toLowerCase().startsWith(prefix)) {
                suggestions.add(player.getName());
            }
        }
        return suggestions;
    }

    private List<String> amountSuggestions(String rawPrefix) {
        List<String> suggestions = new ArrayList<>();
        for (String amount : List.of("10", "100", "1000", "10000")) {
            if (amount.startsWith(rawPrefix)) {
                suggestions.add(amount);
            }
        }
        return suggestions;
    }

    private List<String> marketItemSuggestions(String rawPrefix) {
        List<String> suggestions = new ArrayList<>();
        String prefix = rawPrefix.toUpperCase();
        for (MarketItem item : marketManager.allItems()) {
            Material material = item.material();
            if (material.name().startsWith(prefix)) {
                suggestions.add(material.name().toLowerCase());
                if (suggestions.size() >= 50) {
                    break;
                }
            }
        }
        return suggestions;
    }

    private record DonationRequest(UUID target, String targetName, BigDecimal amount, boolean serverBank, String token) {
        private static DonationRequest player(UUID target, String targetName, BigDecimal amount) {
            return new DonationRequest(target, targetName, amount, false, "");
        }

        private static DonationRequest serverBank(BigDecimal amount) {
            return new DonationRequest(null, text("bank.name"), amount, true, "");
        }

        private DonationRequest withToken(String token) {
            return new DonationRequest(target, targetName, amount, serverBank, token);
        }
    }
}
