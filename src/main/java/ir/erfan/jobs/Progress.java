package ir.erfan.jobs;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Daily quests, the monthly battle pass and the monthly leaderboard rewards. */
public class Progress {

    private final JobsPlugin plugin;

    public Progress(JobsPlugin plugin) {
        this.plugin = plugin;
    }

    private static String today() {
        return LocalDate.now().toString();
    }

    private static String month() {
        return YearMonth.now().toString();
    }

    private void pay(Player p, double amount) {
        if (amount > 0) plugin.economy().depositPlayer(p, amount);
    }

    private static String fmt(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format("%.1f", v);
    }

    // ------------------------------------------------------------------
    // Values for placeholders (no side effects)
    // ------------------------------------------------------------------
    public int questsTotal() {
        return quests().size();
    }

    public int questsDone(PlayerData d) {
        if (!today().equals(d.questDay)) return 0;
        return Integer.bitCount(d.questDone & ((1 << questsTotal()) - 1));
    }

    public int passLevel(PlayerData d) {
        if (!month().equals(d.passMonth)) return 0;
        int perLevel = Math.max(1, plugin.getConfig().getInt("battle-pass.points-per-level", 100));
        return Math.min(plugin.getConfig().getInt("battle-pass.max-level", 50), d.passPoints / perLevel);
    }

    public double monthEarned(PlayerData d) {
        return month().equals(d.monthKey) ? d.monthEarned : 0;
    }

    // ------------------------------------------------------------------
    // Called after every paid job action
    // ------------------------------------------------------------------
    public void onAction(Player p, double earned) {
        PlayerData d = plugin.data(p.getUniqueId());

        // monthly leaderboard counter
        if (!month().equals(d.monthKey)) {
            d.monthKey = month();
            d.monthEarned = 0;
        }
        d.monthEarned += earned;

        if (plugin.getConfig().getBoolean("daily-quests.enabled", true)) questStep(p, d);
        if (plugin.getConfig().getBoolean("battle-pass.enabled", true)) passStep(p, d);
    }

    // ------------------------------------------------------------------
    // Daily quests
    // ------------------------------------------------------------------
    private void resetQuestsIfNewDay(PlayerData d) {
        if (!today().equals(d.questDay)) {
            d.questDay = today();
            d.questDone = 0;
            java.util.Arrays.fill(d.questProgress, 0);
        }
    }

    private List<ConfigurationSection> quests() {
        List<ConfigurationSection> out = new ArrayList<>();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("daily-quests.list");
        if (s == null) return out;
        for (String k : s.getKeys(false)) {
            ConfigurationSection q = s.getConfigurationSection(k);
            if (q != null && out.size() < 5) out.add(q);
        }
        return out;
    }

    private void questStep(Player p, PlayerData d) {
        resetQuestsIfNewDay(d);
        List<ConfigurationSection> list = quests();
        for (int i = 0; i < list.size(); i++) {
            if ((d.questDone & (1 << i)) != 0) continue;
            ConfigurationSection q = list.get(i);
            d.questProgress[i]++;
            if (d.questProgress[i] >= q.getInt("actions", 100)) {
                d.questDone |= 1 << i;
                double reward = q.getDouble("reward", 0);
                pay(p, reward);
                plugin.msg(p, "Quest complete: " + q.getString("name", "Quest") + "  +" + fmt(reward) + " $",
                        NamedTextColor.GOLD);
            }
        }
    }

    public void sendQuests(Player p) {
        PlayerData d = plugin.data(p.getUniqueId());
        resetQuestsIfNewDay(d);
        p.sendMessage(Component.empty());
        p.sendMessage(Component.text("✦ Daily Quests ✦", NamedTextColor.GOLD, TextDecoration.BOLD));
        if (d.job == null) {
            plugin.msg(p, "Choose a job first with /job", NamedTextColor.RED);
            return;
        }
        List<ConfigurationSection> list = quests();
        if (list.isEmpty()) p.sendMessage(Component.text("No quests are configured.", NamedTextColor.GRAY));
        for (int i = 0; i < list.size(); i++) {
            ConfigurationSection q = list.get(i);
            int need = q.getInt("actions", 100);
            boolean done = (d.questDone & (1 << i)) != 0;
            int have = done ? need : d.questProgress[i];
            p.sendMessage(Component.text(done ? "✔ " : "✘ ", done ? NamedTextColor.GREEN : NamedTextColor.RED)
                    .append(Component.text(q.getString("name", "Quest"), NamedTextColor.WHITE))
                    .append(Component.text("  " + have + "/" + need, NamedTextColor.GRAY))
                    .append(Component.text("  Reward: " + fmt(q.getDouble("reward", 0)) + " $", NamedTextColor.YELLOW)));
        }
        p.sendMessage(Component.text("Quests reset every day. Rewards are paid automatically.", NamedTextColor.DARK_GRAY));
        p.sendMessage(Component.empty());
    }

    // ------------------------------------------------------------------
    // Battle pass (points are never lost if you skip days)
    // ------------------------------------------------------------------
    private void resetPassIfNewMonth(PlayerData d) {
        if (!month().equals(d.passMonth)) {
            d.passMonth = month();
            d.passPoints = 0;
            d.passClaimed = 0;
            d.passPremiumClaimed = 0;
        }
    }

    private double passReward(int level) {
        var c = plugin.getConfig();
        double r = c.getDouble("battle-pass.reward-base", 100) + c.getDouble("battle-pass.reward-per-level", 20) * (level - 1);
        int every = c.getInt("battle-pass.bonus-every", 5);
        if (every > 0 && level % every == 0) r += c.getDouble("battle-pass.bonus-reward", 500);
        return r;
    }

    private double premiumReward(int level) {
        var c = plugin.getConfig();
        return c.getDouble("battle-pass.premium.reward-base", 250)
                + c.getDouble("battle-pass.premium.reward-per-level", 40) * (level - 1);
    }

    /** Is the premium pass active for this player? (granted with a permission, e.g. after a store purchase) */
    public boolean hasPremium(Player p) {
        var c = plugin.getConfig();
        return c.getBoolean("battle-pass.premium.enabled", true)
                && p.hasPermission(c.getString("battle-pass.premium.permission", "jobs.pass.premium"));
    }

    /** Text of the extra rewards of a level (config description + GUI items), or null. */
    private String rewardText(String track, int level) {
        List<String> parts = new ArrayList<>();
        ConfigurationSection r = plugin.getConfig().getConfigurationSection("battle-pass." + track + "-rewards." + level);
        if (r != null && r.getString("description") != null) parts.add(r.getString("description"));
        List<ItemStack> items = plugin.passEditor().items(track, level);
        if (!items.isEmpty()) parts.add(plugin.passEditor().describe(items));
        return parts.isEmpty() ? null : String.join(", ", parts);
    }

    /** Runs the commands and gives the items of one level (track = free or premium). */
    private String runRewards(Player p, String track, int level) {
        ConfigurationSection r = plugin.getConfig().getConfigurationSection("battle-pass." + track + "-rewards." + level);
        if (r != null) {
            for (String cmd : r.getStringList("commands")) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%player%", p.getName()));
            }
        }
        for (ItemStack it : plugin.passEditor().items(track, level)) {
            for (ItemStack left : p.getInventory().addItem(it).values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), left);
            }
        }
        return rewardText(track, level);
    }

    private void claimPremium(Player p, PlayerData d, int level) {
        if (!hasPremium(p)) return;
        while (d.passPremiumClaimed < level) {
            d.passPremiumClaimed++;
            int lv = d.passPremiumClaimed;
            double r = premiumReward(lv);
            pay(p, r);
            String extra = runRewards(p, "premium", lv);
            plugin.msg(p, "Premium level " + lv + " reward!  +" + fmt(r) + " $" + (extra != null ? "  + " + extra : ""),
                    NamedTextColor.GOLD);
        }
    }

    /** Called on join: resets the pass on a new month and pays premium levels if the player just got premium. */
    public void refreshPass(Player p) {
        if (!plugin.getConfig().getBoolean("battle-pass.enabled", true)) return;
        PlayerData d = plugin.data(p.getUniqueId());
        resetPassIfNewMonth(d);
        claimPremium(p, d, passLevel(d));
    }

    private void passStep(Player p, PlayerData d) {
        resetPassIfNewMonth(d);
        var c = plugin.getConfig();
        int max = c.getInt("battle-pass.max-level", 50);
        d.passPoints += c.getInt("battle-pass.points-per-action", 1);
        int perLevel = Math.max(1, c.getInt("battle-pass.points-per-level", 100));
        int level = Math.min(max, d.passPoints / perLevel);
        while (d.passClaimed < level) {
            d.passClaimed++;
            double r = passReward(d.passClaimed);
            pay(p, r);
            String extra = runRewards(p, "free", d.passClaimed);
            plugin.msg(p, "Battle pass level " + d.passClaimed + " reached!  +" + fmt(r) + " $"
                    + (extra != null ? "  + " + extra : ""), NamedTextColor.LIGHT_PURPLE);
        }
        claimPremium(p, d, level);
    }

    public void sendPass(Player p) {
        PlayerData d = plugin.data(p.getUniqueId());
        resetPassIfNewMonth(d);
        claimPremium(p, d, passLevel(d));
        var c = plugin.getConfig();
        int max = c.getInt("battle-pass.max-level", 50);
        int perLevel = Math.max(1, c.getInt("battle-pass.points-per-level", 100));
        int level = passLevel(d);
        boolean premium = hasPremium(p);
        p.sendMessage(Component.empty());
        p.sendMessage(Component.text("✦ Battle Pass " + month() + " ✦", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        p.sendMessage(Component.text("Level: ", NamedTextColor.GRAY)
                .append(Component.text(level + "/" + max, NamedTextColor.GOLD))
                .append(Component.text("   Premium: ", NamedTextColor.GRAY))
                .append(premium ? Component.text("ACTIVE", NamedTextColor.GREEN, TextDecoration.BOLD)
                        : Component.text("not owned", NamedTextColor.RED)));
        if (level < max) {
            int into = d.passPoints - level * perLevel;
            int next = level + 1;
            p.sendMessage(Component.text("Next level: ", NamedTextColor.GRAY)
                    .append(Component.text(into + "/" + perLevel + " points", NamedTextColor.YELLOW)));
            String fr = rewardText("free", next);
            p.sendMessage(Component.text("  Free: ", NamedTextColor.GREEN)
                    .append(Component.text(fmt(passReward(next)) + " $" + (fr != null ? " + " + fr : ""),
                            NamedTextColor.WHITE)));
            if (c.getBoolean("battle-pass.premium.enabled", true)) {
                String pr = rewardText("premium", next);
                p.sendMessage(Component.text("  Premium: ", NamedTextColor.GOLD)
                        .append(Component.text(fmt(premiumReward(next)) + " $" + (pr != null ? " + " + pr : ""),
                                premium ? NamedTextColor.WHITE : NamedTextColor.DARK_GRAY)));
            }
        } else {
            p.sendMessage(Component.text("You finished the whole pass this month!", NamedTextColor.GREEN));
        }
        if (!premium && c.getBoolean("battle-pass.premium.enabled", true)) {
            p.sendMessage(Component.text(c.getString("battle-pass.premium.buy-message",
                    "Get the Premium pass for bigger rewards!"), NamedTextColor.GOLD));
        }
        p.sendMessage(Component.text("Every job action gives points. Skipped days are never lost. The pass resets monthly.",
                NamedTextColor.DARK_GRAY));
        p.sendMessage(Component.empty());
    }

    // ------------------------------------------------------------------
    // Monthly leaderboard
    // ------------------------------------------------------------------
    private List<Map.Entry<UUID, PlayerData>> ranking(String monthKey) {
        List<Map.Entry<UUID, PlayerData>> list = new ArrayList<>();
        for (Map.Entry<UUID, PlayerData> e : plugin.allData().entrySet()) {
            PlayerData d = e.getValue();
            if (d.job != null && monthKey.equals(d.monthKey) && d.monthEarned > 0) list.add(e);
        }
        list.sort((x, y) -> Double.compare(y.getValue().monthEarned, x.getValue().monthEarned));
        return list;
    }

    private static String nameOf(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "?" : n;
    }

    /** Pays the top players of the finished month when a new month starts. */
    public void checkMonth() {
        String now = month();
        if (plugin.metaMonth.isEmpty()) {
            plugin.metaMonth = now;
            return;
        }
        if (plugin.metaMonth.equals(now)) return;

        String old = plugin.metaMonth;
        plugin.metaMonth = now; // set first so prizes are never paid twice
        if (plugin.getConfig().getBoolean("monthly-rewards.enabled", true)) {
            List<Double> prizes = plugin.getConfig().getDoubleList("monthly-rewards.prizes");
            List<Map.Entry<UUID, PlayerData>> top = ranking(old);
            Bukkit.broadcast(Component.text("✦ Monthly leaderboard winners (" + old + ") ✦", NamedTextColor.GOLD, TextDecoration.BOLD));
            for (int i = 0; i < Math.min(prizes.size(), top.size()); i++) {
                UUID id = top.get(i).getKey();
                OfflinePlayer op = Bukkit.getOfflinePlayer(id);
                plugin.economy().depositPlayer(op, prizes.get(i));
                Bukkit.broadcast(Component.text("#" + (i + 1) + " " + nameOf(id) + " earned " + fmt(top.get(i).getValue().monthEarned)
                        + " $ and wins " + fmt(prizes.get(i)) + " $", NamedTextColor.YELLOW));
            }
            if (top.isEmpty()) Bukkit.broadcast(Component.text("Nobody played last month.", NamedTextColor.GRAY));
        }
        plugin.saveAll();
    }

    public void sendMonthly(CommandSender s) {
        List<Double> prizes = plugin.getConfig().getDoubleList("monthly-rewards.prizes");
        List<Map.Entry<UUID, PlayerData>> top = ranking(month());
        s.sendMessage(Component.empty());
        s.sendMessage(Component.text("✦ Monthly Leaderboard " + month() + " ✦", NamedTextColor.GOLD, TextDecoration.BOLD));
        if (top.isEmpty()) s.sendMessage(Component.text("Nobody is on this list yet.", NamedTextColor.GRAY));
        for (int i = 0; i < Math.min(10, top.size()); i++) {
            Map.Entry<UUID, PlayerData> e = top.get(i);
            Component line = Component.text("#" + (i + 1) + " ", i == 0 ? NamedTextColor.GOLD : NamedTextColor.GRAY, TextDecoration.BOLD)
                    .append(Component.text(nameOf(e.getKey()), NamedTextColor.WHITE))
                    .append(Component.text(" | " + fmt(e.getValue().monthEarned) + " $ earned", NamedTextColor.GRAY));
            if (i < prizes.size()) line = line.append(Component.text(" | Prize: " + fmt(prizes.get(i)) + " $", NamedTextColor.GREEN));
            s.sendMessage(line);
        }
        s.sendMessage(Component.text("Prizes are paid automatically when the month ends.", NamedTextColor.DARK_GRAY));
        s.sendMessage(Component.empty());
    }
}
