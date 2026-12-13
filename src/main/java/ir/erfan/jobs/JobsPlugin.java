package ir.erfan.jobs;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class JobsPlugin extends JavaPlugin {

    private Economy economy;
    private Menus menus;
    private File dataFile;
    private NamespacedKey itemKey;
    private final Map<UUID, PlayerData> data = new ConcurrentHashMap<>();
    private final Map<UUID, Long> abilityCooldowns = new HashMap<>();
    private Progress progress;
    private Enchanter enchanter;
    private PassEditor passEditor;
    /** Month the monthly leaderboard is currently counting (e.g. 2026-12). */
    public String metaMonth = "";

    // ------------------------------------------------------------------
    // Enable / disable
    // ------------------------------------------------------------------
    @Override
    public void onEnable() {
        saveDefaultConfig();
        itemKey = new NamespacedKey(this, "job_item");

        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            getLogger().severe("No economy found. Vault and an economy plugin (like EssentialsX) are required.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        economy = rsp.getProvider();

        dataFile = new File(getDataFolder(), "data.yml");
        loadAll();

        menus = new Menus(this);
        getServer().getPluginManager().registerEvents(menus, this);
        getServer().getPluginManager().registerEvents(new JobListener(this), this);

        for (Player p : Bukkit.getOnlinePlayers()) updateDisplay(p);

        enchanter = new Enchanter(this);
        passEditor = new PassEditor(this);
        getServer().getPluginManager().registerEvents(passEditor, this);
        getServer().getPluginManager().registerEvents(new CraftListener(this), this);
        progress = new Progress(this);
        progress.checkMonth();
        Bukkit.getScheduler().runTaskTimer(this, progress::checkMonth, 20L * 600, 20L * 600);

        // PlaceholderAPI placeholders (only if PlaceholderAPI is installed)
        if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new JobsExpansion(this).register();
        }
    }

    @Override
    public void onDisable() {
        if (economy != null) {
            saveAll();
            for (Player p : Bukkit.getOnlinePlayers()) removeDisplay(p);
        }
    }

    public Menus menus() {
        return menus;
    }

    public PassEditor passEditor() {
        return passEditor;
    }

    public Enchanter enchanter() {
        return enchanter;
    }

    public Progress progress() {
        return progress;
    }

    public Economy economy() {
        return economy;
    }

    public Map<UUID, PlayerData> allData() {
        return data;
    }

    // ------------------------------------------------------------------
    // /job command
    // ------------------------------------------------------------------
    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        String sub = a.length == 0 ? "menu" : a[0].toLowerCase();

        switch (sub) {
            case "help", "?" -> sendHelp(s);
            case "top" -> sendTop(s, a.length > 1 ? a[1] : null);
            case "monthly" -> progress.sendMonthly(s);
            case "quests", "pass" -> {
                if (!(s instanceof Player p)) {
                    s.sendMessage("This command is for players only.");
                    return true;
                }
                if (sub.equals("quests")) progress.sendQuests(p);
                else progress.sendPass(p);
            }
            case "reload" -> {
                if (!s.hasPermission("jobs.admin")) {
                    s.sendMessage(plain("You don't have permission.").color(NamedTextColor.RED));
                    return true;
                }
                reloadConfig();
                for (Player p : Bukkit.getOnlinePlayers()) updateDisplay(p);
                s.sendMessage(plain("Config reloaded.").color(NamedTextColor.GREEN));
            }
            case "premium" -> premiumCommand(s, a);
            case "passedit" -> {
                if (!s.hasPermission("jobs.admin")) {
                    s.sendMessage(plain("You don't have permission.").color(NamedTextColor.RED));
                } else if (s instanceof Player p) {
                    passEditor.openOverview(p, "free", 0);
                } else {
                    s.sendMessage("This command is for players only.");
                }
            }
            case "menu", "upgrade", "info", "item", "enchant" -> {
                if (!(s instanceof Player p)) {
                    s.sendMessage("This command is for players only.");
                    return true;
                }
                switch (sub) {
                    case "menu" -> menus.openChoose(p);
                    case "upgrade" -> menus.openUpgrade(p); // put this command on your NPC
                    case "info" -> sendInfo(p);
                    case "enchant" -> enchanter.handle(p, a);
                    default -> reclaimItem(p);
                }
            }
            default -> sendHelp(s);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String alias, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            for (String x : List.of("help", "upgrade", "info", "item", "top", "quests", "pass", "monthly", "enchant", "passedit", "premium", "reload")) {
                if (x.startsWith(a[0].toLowerCase())) out.add(x);
            }
        } else if (a[0].equalsIgnoreCase("premium") && a.length == 2) {
            for (String x : List.of("give", "remove")) if (x.startsWith(a[1].toLowerCase())) out.add(x);
        } else if (a[0].equalsIgnoreCase("premium") && a.length == 3) {
            for (Player pl : Bukkit.getOnlinePlayers()) {
                if (pl.getName().toLowerCase().startsWith(a[2].toLowerCase())) out.add(pl.getName());
            }
        } else if (a[0].equalsIgnoreCase("enchant") && a.length == 2) {
            Registry.ENCHANTMENT.stream().map(e -> e.getKey().getKey())
                    .filter(k -> k.startsWith(a[1].toLowerCase())).forEach(out::add);
        } else if (a[0].equalsIgnoreCase("enchant") && a.length == 3) {
            for (int i = 1; i <= 10; i++) out.add(String.valueOf(i));
        } else if (a.length == 2 && a[0].equalsIgnoreCase("top")) {
            ConfigurationSection jobs = getConfig().getConfigurationSection("jobs");
            if (jobs != null) {
                for (String k : jobs.getKeys(false)) {
                    if (k.toLowerCase().startsWith(a[1].toLowerCase())) out.add(k);
                }
            }
        }
        return out;
    }

    /** /job premium give|remove <player> [days]  (also usable from the console and from store plugins). */
    private void premiumCommand(CommandSender s, String[] a) {
        if (!s.hasPermission("jobs.admin")) {
            s.sendMessage(plain("You don't have permission.").color(NamedTextColor.RED));
            return;
        }
        if (a.length < 3 || !(a[1].equalsIgnoreCase("give") || a[1].equalsIgnoreCase("remove"))) {
            s.sendMessage(plain("Usage: /job premium give <player> [days]   or   /job premium remove <player>")
                    .color(NamedTextColor.YELLOW));
            return;
        }
        boolean give = a[1].equalsIgnoreCase("give");
        String days = a.length > 3 ? a[3] : String.valueOf(getConfig().getInt("battle-pass.premium.default-days", 30));
        if (give) {
            try {
                if (Integer.parseInt(days) < 1) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                s.sendMessage(plain("Days must be a positive number.").color(NamedTextColor.RED));
                return;
            }
        }
        String template = getConfig().getString(give ? "battle-pass.premium.grant-command"
                : "battle-pass.premium.remove-command", "");
        if (template.isBlank()) {
            s.sendMessage(plain("This command is not set in config.yml (battle-pass.premium).").color(NamedTextColor.RED));
            return;
        }
        String cmd = template.replace("%player%", a[2]).replace("%days%", days);
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
        s.sendMessage(plain((give ? "Premium given to " : "Premium removed from ") + a[2]
                + (give ? " for " + days + " days." : ".")).color(NamedTextColor.GREEN));
        if (give) {
            // pay the premium rewards of levels the player already reached (permission may need a moment to apply)
            Bukkit.getScheduler().runTaskLater(this, () -> {
                Player target = Bukkit.getPlayerExact(a[2]);
                if (target != null) {
                    progress.refreshPass(target);
                    msg(target, "Your Premium Battle Pass is now active! Type /job pass", NamedTextColor.GOLD);
                }
            }, 20L);
        }
    }

    private void reclaimItem(Player p) {
        PlayerData d = data(p.getUniqueId());
        if (d.job == null) {
            msg(p, "You don't have a job yet.", NamedTextColor.RED);
        } else if (!getConfig().getBoolean("item-protection.allow-reclaim", true)) {
            msg(p, "Reclaiming the item is disabled.", NamedTextColor.RED);
        } else if (hasJobItem(p)) {
            msg(p, "You already have your item.", NamedTextColor.YELLOW);
        } else {
            giveJobItem(p);
        }
    }

    private void sendHelp(CommandSender s) {
        s.sendMessage(Component.empty());
        s.sendMessage(Component.text("✦ Jobs Help ✦", NamedTextColor.GOLD, TextDecoration.BOLD));
        helpLine(s, "/job", "Open the job menu to choose or change your job");
        helpLine(s, "/job upgrade", "Open the upgrade page: see and upgrade your age, item and skills");
        helpLine(s, "/job info", "Show your job, age, XP and item level");
        helpLine(s, "/job item", "Get your special item back if you lost it");
        helpLine(s, "/job top [job]", "Show the leaderboard, e.g. /job top MINER");
        helpLine(s, "/job quests", "Show your daily quests and their rewards");
        helpLine(s, "/job pass", "Show your monthly battle pass progress");
        helpLine(s, "/job monthly", "Show the monthly leaderboard and its prizes");
        helpLine(s, "/job enchant <name> <level>", "Enchanters only: craft an enchanted book up to level 10");
        helpLine(s, "/job help", "Show this help");
        if (s.hasPermission("jobs.admin")) {
            helpLine(s, "/job passedit", "Edit the battle pass item rewards (admins only)");
            helpLine(s, "/job premium give <player> [days]", "Give the premium pass (admins only)");
            helpLine(s, "/job premium remove <player>", "Remove the premium pass (admins only)");
            helpLine(s, "/job reload", "Reload the config (admins only)");
        }
        s.sendMessage(Component.empty());
    }

    private void helpLine(CommandSender s, String cmd, String desc) {
        s.sendMessage(Component.text(cmd, NamedTextColor.YELLOW)
                .append(Component.text(" » ", NamedTextColor.DARK_GRAY))
                .append(Component.text(desc, NamedTextColor.GRAY)));
    }

    private void sendInfo(Player p) {
        PlayerData d = data(p.getUniqueId());
        if (d.job == null) {
            msg(p, "You don't have a job yet. Type /job", NamedTextColor.RED);
            return;
        }
        String ageName = getConfig().getString("ages.list." + d.age + ".name", String.valueOf(d.age));
        p.sendMessage(Component.empty());
        p.sendMessage(Component.text("Job: ", NamedTextColor.GRAY)
                .append(Component.text(job(d.job).getString("name", d.job), jobColor(d.job), TextDecoration.BOLD)));
        p.sendMessage(Component.text("Age: ", NamedTextColor.GRAY)
                .append(Component.text(ageName + " (" + d.age + "/8)", ageColor(d.age))));
        p.sendMessage(Component.text("XP: ", NamedTextColor.GRAY)
                .append(Component.text(String.valueOf(d.xp), NamedTextColor.GOLD)));
        ConfigurationSection n = getConfig().getConfigurationSection("ages.list." + (d.age + 1));
        if (n != null) {
            p.sendMessage(Component.text("Next age: ", NamedTextColor.GRAY)
                    .append(Component.text(n.getString("name", "") + " at " + n.getInt("required-xp") + " XP", NamedTextColor.YELLOW)));
        }
        p.sendMessage(Component.text("Item level: ", NamedTextColor.GRAY)
                .append(Component.text(String.valueOf(d.itemLevel), NamedTextColor.GREEN)));
        p.sendMessage(Component.empty());
    }

    private void sendTop(CommandSender s, String filter) {
        List<Map.Entry<UUID, PlayerData>> list = new ArrayList<>();
        for (Map.Entry<UUID, PlayerData> e : data.entrySet()) {
            PlayerData d = e.getValue();
            if (d.job == null) continue;
            if (filter != null && !d.job.equalsIgnoreCase(filter)) continue;
            list.add(e);
        }
        list.sort((x, y) -> {
            int c = Integer.compare(y.getValue().age, x.getValue().age);
            return c != 0 ? c : Integer.compare(y.getValue().xp, x.getValue().xp);
        });

        s.sendMessage(Component.empty());
        s.sendMessage(Component.text("✦ Leaderboard" + (filter != null ? " " + filter.toUpperCase() : "") + " ✦",
                NamedTextColor.GOLD, TextDecoration.BOLD));
        if (list.isEmpty()) {
            s.sendMessage(Component.text("Nobody is on this list yet.", NamedTextColor.GRAY));
        }
        for (int i = 0; i < Math.min(10, list.size()); i++) {
            Map.Entry<UUID, PlayerData> e = list.get(i);
            PlayerData d = e.getValue();
            String name = Bukkit.getOfflinePlayer(e.getKey()).getName();
            if (name == null) name = "?";
            NamedTextColor rank = i == 0 ? NamedTextColor.GOLD : i == 1 ? NamedTextColor.WHITE
                    : i == 2 ? NamedTextColor.RED : NamedTextColor.GRAY;
            s.sendMessage(Component.text("#" + (i + 1) + " ", rank, TextDecoration.BOLD)
                    .append(Component.text(name, NamedTextColor.WHITE))
                    .append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(job(d.job).getString("name", d.job), jobColor(d.job)))
                    .append(Component.text(" | Age " + d.age + " | " + d.xp + " XP", NamedTextColor.GRAY)));
        }
        s.sendMessage(Component.empty());
    }

    // ------------------------------------------------------------------
    // Message helpers
    // ------------------------------------------------------------------
    public static Component plain(String s) {
        return Component.text(s).decoration(TextDecoration.ITALIC, false);
    }

    public void msg(Player p, String text, TextColor color) {
        p.sendMessage(plain(text).color(color));
    }

    // ------------------------------------------------------------------
    // Data
    // ------------------------------------------------------------------
    public PlayerData data(UUID id) {
        return data.computeIfAbsent(id, k -> new PlayerData());
    }

    private void loadAll() {
        data.clear();
        if (!dataFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        metaMonth = y.getString("meta.month", "");
        ConfigurationSection players = y.getConfigurationSection("players");
        if (players == null) return;
        for (String id : players.getKeys(false)) {
            ConfigurationSection s = players.getConfigurationSection(id);
            if (s == null) continue;
            PlayerData d = new PlayerData();
            d.job = s.getString("job");
            d.xp = s.getInt("xp");
            d.age = s.getInt("age", 1);
            d.itemLevel = s.getInt("itemLevel", 1);
            d.lastChange = s.getLong("lastChange");
            d.readyNotified = s.getBoolean("readyNotified");
            d.dailyKills = s.getInt("dailyKills");
            d.dailyKillsDay = s.getString("dailyKillsDay", "");
            d.dailyEarned = s.getDouble("dailyEarned");
            d.dailyEarnedDay = s.getString("dailyEarnedDay", "");
            d.enchantDay = s.getString("enchantDay", "");
            d.enchantCount = s.getInt("enchantCount");
            d.questDay = s.getString("questDay", "");
            for (int i = 0; i < d.questProgress.length; i++) d.questProgress[i] = s.getInt("questProgress." + i);
            d.questDone = s.getInt("questDone");
            d.passMonth = s.getString("passMonth", "");
            d.passPoints = s.getInt("passPoints");
            d.passClaimed = s.getInt("passClaimed");
            d.passPremiumClaimed = s.getInt("passPremiumClaimed");
            d.monthKey = s.getString("monthKey", "");
            d.monthEarned = s.getDouble("monthEarned");
            ConfigurationSection sk = s.getConfigurationSection("skills");
            if (sk != null) for (String k : sk.getKeys(false)) d.skills.put(k, sk.getInt(k));
            ConfigurationSection vi = s.getConfigurationSection("victims");
            if (vi != null) for (String k : vi.getKeys(false)) d.victims.put(k, vi.getLong(k));
            try {
                data.put(UUID.fromString(id), d);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public synchronized void saveAll() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("meta.month", metaMonth);
        long now = System.currentTimeMillis();
        long cd = getConfig().getLong("pvp.same-victim-cooldown-hours", 24) * 3600000L;
        for (Map.Entry<UUID, PlayerData> e : data.entrySet()) {
            String p = "players." + e.getKey();
            PlayerData d = e.getValue();
            y.set(p + ".job", d.job);
            y.set(p + ".xp", d.xp);
            y.set(p + ".age", d.age);
            y.set(p + ".itemLevel", d.itemLevel);
            y.set(p + ".lastChange", d.lastChange);
            y.set(p + ".readyNotified", d.readyNotified);
            y.set(p + ".dailyKills", d.dailyKills);
            y.set(p + ".dailyKillsDay", d.dailyKillsDay);
            y.set(p + ".dailyEarned", d.dailyEarned);
            y.set(p + ".dailyEarnedDay", d.dailyEarnedDay);
            y.set(p + ".enchantDay", d.enchantDay);
            y.set(p + ".enchantCount", d.enchantCount);
            y.set(p + ".questDay", d.questDay);
            for (int i = 0; i < d.questProgress.length; i++) y.set(p + ".questProgress." + i, d.questProgress[i]);
            y.set(p + ".questDone", d.questDone);
            y.set(p + ".passMonth", d.passMonth);
            y.set(p + ".passPoints", d.passPoints);
            y.set(p + ".passClaimed", d.passClaimed);
            y.set(p + ".passPremiumClaimed", d.passPremiumClaimed);
            y.set(p + ".monthKey", d.monthKey);
            y.set(p + ".monthEarned", d.monthEarned);
            d.skills.forEach((k, v) -> y.set(p + ".skills." + k, v));
            d.victims.entrySet().removeIf(v -> now - v.getValue() > cd);
            d.victims.forEach((k, v) -> y.set(p + ".victims." + k, v));
        }
        try {
            getDataFolder().mkdirs();
            y.save(dataFile);
        } catch (IOException ex) {
            getLogger().warning("Could not save data.yml: " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Job config
    // ------------------------------------------------------------------
    /** Always returns a section (an empty one if the job is missing from the config, so nothing crashes). */
    public ConfigurationSection job(String key) {
        ConfigurationSection s = key == null ? null : getConfig().getConfigurationSection("jobs." + key);
        return s != null ? s : new YamlConfiguration();
    }

    public TextColor ageColor(int age) {
        TextColor c = TextColor.fromHexString(getConfig().getString("ages.list." + age + ".color", "#FFFFFF"));
        return c != null ? c : NamedTextColor.WHITE;
    }

    public TextColor jobColor(String key) {
        TextColor c = TextColor.fromHexString(job(key).getString("color", "#FFFFFF"));
        return c != null ? c : NamedTextColor.WHITE;
    }

    /** Is the player's job a PvP job? (pvp: true in the job's config section) */
    public boolean isPvper(Player p) {
        PlayerData d = data(p.getUniqueId());
        return d.job != null && job(d.job).getBoolean("pvp", false);
    }

    // ------------------------------------------------------------------
    // Money and XP
    // ------------------------------------------------------------------
    public boolean charge(Player p, double amount) {
        if (amount <= 0) return true;
        if (!economy.has(p, amount)) {
            msg(p, "You don't have enough money. Needed: " + amount, NamedTextColor.RED);
            return false;
        }
        return economy.withdrawPlayer(p, amount).transactionSuccess();
    }

    /** Pays for one action (with the earn skill and the daily cap), adds XP and applies the age effect. */
    public void reward(Player p, double base) {
        PlayerData d = data(p.getUniqueId());
        if (d.job == null) return;

        double mult = 1 + d.skill("EARN_BOOST") * getConfig().getDouble("skills.EARN_BOOST.bonus-per-level", 0.10);
        double amount = Math.round(base * mult * 100.0) / 100.0;

        double cap = job(d.job).getDouble("daily-cap", 0);
        if (cap > 0) {
            String today = LocalDate.now().toString();
            if (!today.equals(d.dailyEarnedDay)) {
                d.dailyEarnedDay = today;
                d.dailyEarned = 0;
            }
            if (d.dailyEarned >= cap) {
                p.sendActionBar(Component.text("You reached today's income cap for this job", NamedTextColor.RED));
                return;
            }
            amount = Math.min(amount, cap - d.dailyEarned);
            d.dailyEarned += amount;
        }

        economy.depositPlayer(p, amount);
        p.sendActionBar(Component.text("+" + amount + " $", NamedTextColor.GREEN));
        addXp(p, job(d.job).getInt("xp-per-action", 1));
        applyAgeEffect(p);
        progress.onAction(p, amount);
    }

    public void addXp(Player p, double base) {
        PlayerData d = data(p.getUniqueId());
        double mult = 1 + d.skill("XP_BOOST") * getConfig().getDouble("skills.XP_BOOST.bonus-per-level", 0.10);
        d.xp += Math.max(1, (int) Math.round(base * mult));
        int next = d.age + 1;
        ConfigurationSection n = getConfig().getConfigurationSection("ages.list." + next);
        if (!d.readyNotified && n != null && d.xp >= n.getInt("required-xp")) {
            d.readyNotified = true;
            msg(p, "You are ready to age up to \"" + n.getString("name") + "\"! Go back to the spawn NPC.", NamedTextColor.GOLD);
        }
    }

    public void applyAgeEffect(Player p) {
        PlayerData d = data(p.getUniqueId());
        String s = getConfig().getString("ages.list." + d.age + ".effect");
        if (s == null || s.isBlank()) return;
        String[] parts = s.split(":");
        PotionEffectType type = Registry.EFFECT.get(NamespacedKey.minecraft(parts[0].toLowerCase()));
        if (type == null) return;
        int amp = 0;
        if (parts.length > 1) {
            try {
                amp = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) {
            }
        }
        int ticks = getConfig().getInt("ages.effect-duration-seconds", 30) * 20;
        p.addPotionEffect(new PotionEffect(type, ticks, amp, true, false, true));
    }

    // ------------------------------------------------------------------
    // Ability cooldown
    // ------------------------------------------------------------------
    public boolean tryUseAbility(Player p) {
        long now = System.currentTimeMillis();
        Long until = abilityCooldowns.get(p.getUniqueId());
        if (until != null && until > now) {
            p.sendActionBar(Component.text("Cooldown: " + ((until - now) / 1000 + 1) + "s", NamedTextColor.RED));
            return false;
        }
        PlayerData d = data(p.getUniqueId());
        int base = job(d.job).getInt("special-item.cooldown-seconds",
                getConfig().getInt("abilities.base-cooldown-seconds", 30));
        int reduce = d.skill("ABILITY_COOLDOWN") * getConfig().getInt("skills.ABILITY_COOLDOWN.reduce-seconds-per-level", 4);
        abilityCooldowns.put(p.getUniqueId(), now + Math.max(3, base - reduce) * 1000L);
        return true;
    }

    // ------------------------------------------------------------------
    // Job and special item
    // ------------------------------------------------------------------
    public void setJob(Player p, String key) {
        PlayerData d = data(p.getUniqueId());
        boolean first = d.job == null;
        removeJobItems(p);
        d.job = key;
        d.xp = 0;
        d.age = 1;
        d.itemLevel = 1;
        d.skills.clear();
        d.readyNotified = false;
        if (!first) d.lastChange = System.currentTimeMillis();
        giveJobItem(p);
        updateDisplay(p);
        msg(p, "Your job is now \"" + job(key).getString("name", key) + "\". Your special item is in your inventory.", NamedTextColor.GREEN);
        saveAll();
    }

    public ItemStack buildJobItem(String jobKey, int level) {
        ConfigurationSection s = job(jobKey).getConfigurationSection("special-item");
        if (s == null) s = new YamlConfiguration();
        Material m = Material.matchMaterial(s.getString("material", "STICK"));
        ItemStack it = new ItemStack(m != null ? m : Material.STICK);
        ItemMeta meta = it.getItemMeta();

        meta.displayName(plain(s.getString("name", jobKey)).color(jobColor(jobKey)).decoration(TextDecoration.BOLD, true));

        List<Component> lore = new ArrayList<>();
        lore.add(plain("Level " + level).color(NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true));
        lore.add(plain(" "));
        for (String line : s.getStringList("lore")) lore.add(plain(line).color(NamedTextColor.GRAY));
        double dmg = s.getDouble("damage-bonus-per-level", 0);
        if (dmg > 0 && level > 1) {
            lore.add(plain("Bonus damage: +" + Math.round(dmg * (level - 1) * 100) + "%").color(NamedTextColor.RED));
        }
        List<String> info = s.getStringList("upgrade-info");
        if (!info.isEmpty()) {
            lore.add(plain(" "));
            for (String line : info) lore.add(plain(line).color(NamedTextColor.AQUA));
        }
        meta.lore(lore);
        meta.setUnbreakable(true);

        // Enchantments that grow with the item level
        ConfigurationSection en = s.getConfigurationSection("enchants");
        if (en != null) {
            for (String name : en.getKeys(false)) {
                Enchantment ench = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(name.toLowerCase()));
                ConfigurationSection c = en.getConfigurationSection(name);
                if (ench == null || c == null) continue;
                double start = c.getDouble("start", 1);
                double per = c.getDouble("per-level", 1);
                int max = c.getInt("max", 10);
                int lvl = (int) Math.min(max, Math.floor(start + (level - 1) * per));
                if (lvl > 0) meta.addEnchant(ench, lvl, true);
            }
        }
        if (meta.getEnchants().isEmpty()) meta.setEnchantmentGlintOverride(true);

        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, jobKey);
        it.setItemMeta(meta);
        return it;
    }

    /** Returns the job key if the item is a job's special item, otherwise null. */
    public String jobOfItem(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }

    public boolean hasJobItem(Player p) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (jobOfItem(it) != null) return true;
        }
        return false;
    }

    public void removeJobItems(Player p) {
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            if (jobOfItem(contents[i]) != null) p.getInventory().setItem(i, null);
        }
    }

    public void giveJobItem(Player p) {
        PlayerData d = data(p.getUniqueId());
        if (d.job == null) return;
        Map<Integer, ItemStack> left = p.getInventory().addItem(buildJobItem(d.job, d.itemLevel));
        if (!left.isEmpty()) {
            msg(p, "Your inventory is full. Make some room and type /job item", NamedTextColor.RED);
        }
    }

    // ------------------------------------------------------------------
    // Job icon above the head / in tab / in chat
    // ------------------------------------------------------------------
    private String teamName(Player p) {
        return "j" + p.getUniqueId().toString().replace("-", "").substring(0, 15);
    }

    public Component iconComponent(Player p) {
        PlayerData d = data(p.getUniqueId());
        String icon = job(d.job).getString("icon", "");
        TextColor color = getConfig().getBoolean("display.color-by-age", true) ? ageColor(d.age) : NamedTextColor.WHITE;
        return Component.text(icon).color(color);
    }

    /** Puts the icon as a scoreboard team prefix, so it shows above the head and in the tab list. */
    public void updateDisplay(Player p) {
        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        String name = teamName(p);
        PlayerData d = data(p.getUniqueId());
        boolean show = d.job != null
                && (getConfig().getBoolean("display.show-above-head", true)
                || getConfig().getBoolean("display.show-in-tab", true));
        Team t = board.getTeam(name);
        if (!show) {
            if (t != null) t.unregister();
            return;
        }
        if (t == null) t = board.registerNewTeam(name);
        t.prefix(iconComponent(p).append(Component.text(" ")));
        if (!t.hasEntry(p.getName())) t.addEntry(p.getName());
    }

    public void removeDisplay(Player p) {
        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        Team t = board.getTeam(teamName(p));
        if (t != null) t.unregister();
    }
}
