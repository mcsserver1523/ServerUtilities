# ServerUtilities

ServerUtilities is a Paper and Purpur Minecraft plugin for the 26.x API series. It provides a scoreboard, economy, dynamic market, server bank, donations, teleport requests, moderation, SQLite storage, and English and German localization.

## Requirements and installation

The plugin requires Java 25 to build and runs on Paper or Purpur 26.x. Build it with `./gradlew build`, then copy `build/libs/ServerUtilities-2.4.1.jar` to the server's `plugins` folder. Stop the server before replacing the JAR.

Player accounts, activity timestamps, bans, market prices, histories, and the server bank are stored in `plugins/ServerUtilities/database.db`. Existing `players.yml`, `history.yml`, and `prices.yml` files are imported automatically once. The original YAML files remain as backups.

The default language is English. Use `language: de` or the settings menu to switch to German. Use `language: en` to switch back.

## Permissions

`serverutilities.admin` is the administrator permission and defaults to server operators. It is required for balance management, market administration, settings, server-bank administration, bans, and history tools. Player commands do not require this permission.

## Player commands

Required arguments use `<angle brackets>`. Optional arguments use `[square brackets]`.

| Command | Usage | Description |
|---|---|---|
| Market | `/market [buy\|sell <item> <quantity>\|search <item>]` | Browse, search, buy, or sell market items |
| Selling | `/sell` or `/sellall` | Open the selling menu or fill it with eligible items |
| Donations | `/donate <player> <amount>` | Prepare a player donation |
| Server donation | `/donate serverbank <amount>` | Prepare a server-bank donation |
| Confirm donation | `/donateconfirm <code>` | Confirm the displayed donation |
| Teleport request | `/tpa <player>` | Request teleportation to a player |
| Teleport invite | `/tpahere <player>` | Invite a player to teleport to you |
| Accept request | `/tpaccept [player]` | Accept a teleport request |
| Decline request | `/tpdeny [player]` | Decline a teleport request |

Teleport requests expire after 60 seconds by default and are cancelled when either player disconnects. Change the timeout with `/settings teleport.timeout-seconds 90`.

## Administrator commands

All commands in this section require `serverutilities.admin`.

| Command | Usage | Description |
|---|---|---|
| Balance | `/balance <player> <amount>` | Set a balance |
| Balance operation | `/balance <player> <set\|add\|withdraw\|remove> <amount>` | Apply a balance operation |
| Balance history | `/checkbalance <player>` | View balance history |
| Trade history | `/checkhistory <player> [count]` | View trade history |
| Death count | `/tode <player> <count>` | Set a player's death count |
| Death lookup | `/checktode <player>` | View a player's death count |
| Reset market | `/resetmarket [item]` | Reset one item or all market prices |
| Market administration | `/setmarket` | Open the market administration menu |
| Settings menu | `/settings` | Open the settings menu |
| Settings list | `/settings list [page]` | List configurable settings |
| Read setting | `/settings <option>` | Show a setting's current value |
| Change setting | `/settings <option> <value>` | Change and save a setting |
| Server bank | `/serverbank <set\|add\|withdraw\|remove> <amount>` | Manage the server-bank balance |
| Bank deposits | `/serverbank in [count]` | View server-bank deposits |
| Bank withdrawals | `/serverbank out [count]` | View server-bank withdrawals |
| Ban | `/ban <player\|UUID> "reason" <days>` | Ban a player. `0` is permanent |
| Pardon | `/pardon <player\|UUID>` | Remove a plugin ban |
| Unban | `/unban <player\|UUID>` | Remove only a ServerUtilities ban |

## Examples

```text
/market buy diamond 4
/donate Alex 25
/donateconfirm 123456
/tpa Alex
/tpaccept Alex
/balance Alex add 50
/settings taxpercent 0.3
/settings taxminimum 15
/settings language en
/ban Alex "Repeated griefing" 7
/pardon Alex
```

## Economy and market

Balances are stored with exactly two decimal places and rounded down. The default sell tax is 0.3%, with a minimum of $15. Set `market.sell-tax-minimum` to `0` to disable the minimum. The percentage tax still applies unless it is also set to `0`.

Prices change with purchases and sales. Minimum and maximum price percentages protect the market from extreme values. A configured value of `0` disables the corresponding percentage limit. The absolute minimum price remains $0.01.

Weekly server-bank payouts include the configured weekly deposit. Players who have not played for 30 days are excluded until their next successful login. Banned players are frozen at the 30-day cutoff until they are unbanned.

## Configuration

The main configuration file is `plugins/ServerUtilities/config.yml`. Important options include `language`, `scoreboard.title`, `teleport.timeout-seconds`, `market.sell-tax-percent`, `market.sell-tax-minimum`, `market.min-price-percent`, `market.max-price-percent`, `server-bank.weekly.*`, and `donations.*`. The `/settings` command provides tab completion and supports full configuration paths. Changes are saved immediately.
