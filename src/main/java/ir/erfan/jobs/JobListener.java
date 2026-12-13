package ir.erfan.jobs;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.FurnaceExtractEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class JobListener implements Listener {

    private static final Set<Material> CROPS = EnumSet.of(
            Material.WHEAT, Material.CARROTS, Material.POTATOES, Material.BEETROOTS, Material.NETHER_WART);

    private final JobsPlugin plugin;
    /** Blocks placed by players, so place-and-break farming pays nothing. */
    private final Set<String> placed = new HashSet<>();
    /** Chunks an explorer has already visited this session. */
    private final Map<UUID, Set<String>> visited = new HashMap<>();

    public JobListener(JobsPlugin plugin) {
        this.plugin = plugin;
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    private String abilityOf(String jobKey) {
        return plugin.job(jobKey).getString("special-item.ability", "");
    }

    // ------------------------------------------------------------------
    // Join / quit / respawn
    // ------------------------------------------------------------------
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        PlayerData d = plugin.data(p.getUniqueId());
        plugin.updateDisplay(p);
        plugin.progress().refreshPass(p);
        if (d.job == null && plugin.getConfig().getBoolean("general.open-menu-on-first-join", true)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && plugin.data(p.getUniqueId()).job == null) plugin.menus().openChoose(p);
            }, 20L);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.removeDisplay(e.getPlayer());
        plugin.saveAll();
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && plugin.data(p.getUniqueId()).job != null && !plugin.hasJobItem(p)) {
                plugin.giveJobItem(p);
            }
        }, 2L);
    }

    // ------------------------------------------------------------------
    // Earning money: placing and breaking blocks (builder, miner, farmer, lumberjack)
    // ------------------------------------------------------------------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (placed.size() > 20000) placed.clear();
        placed.add(key(e.getBlock()));

        Player p = e.getPlayer();
        PlayerData d = plugin.data(p.getUniqueId());
        if (d.job == null) return;
        double base = plugin.job(d.job).getDouble("place-reward", -1);
        if (base > 0) plugin.reward(p, base);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        PlayerData d = plugin.data(p.getUniqueId());
        if (d.job == null) return;
        Block b = e.getBlock();
        double base = plugin.job(d.job).getDouble("break-rewards." + b.getType().name(), -1);
        if (base < 0) return;
        if (b.getBlockData() instanceof Ageable a) {
            if (a.getAge() < a.getMaximumAge()) return; // unripe crops pay nothing
        } else if (placed.remove(key(b))) {
            return; // player-placed block
        }
        plugin.reward(p, base);
    }

    // ------------------------------------------------------------------
    // Cook: taking cooked food out of a furnace
    // ------------------------------------------------------------------
    @EventHandler
    public void onFurnace(FurnaceExtractEvent e) {
        Player p = e.getPlayer();
        PlayerData d = plugin.data(p.getUniqueId());
        if (d.job == null) return;
        double base = plugin.job(d.job).getDouble("furnace-rewards." + e.getItemType().name(), -1);
        if (base <= 0) return;
        plugin.reward(p, base * e.getItemAmount());
    }

    // ------------------------------------------------------------------
    // Explorer: discovering a new chunk
    // ------------------------------------------------------------------
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        if (to == null) return;
        Location from = e.getFrom();
        if ((from.getBlockX() >> 4) == (to.getBlockX() >> 4) && (from.getBlockZ() >> 4) == (to.getBlockZ() >> 4)) return;

        Player p = e.getPlayer();
        PlayerData d = plugin.data(p.getUniqueId());
        if (d.job == null) return;
        double base = plugin.job(d.job).getDouble("explore-reward", -1);
        if (base <= 0) return;

        Set<String> set = visited.computeIfAbsent(p.getUniqueId(), k -> new HashSet<>());
        if (set.size() > 4000) set.clear();
        String k = to.getWorld().getName() + ":" + (to.getBlockX() >> 4) + ":" + (to.getBlockZ() >> 4);
        if (set.add(k)) plugin.reward(p, base);
    }

    // ------------------------------------------------------------------
    // Earning money: killing mobs and players
    // ------------------------------------------------------------------
    @EventHandler(ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent e) {
        if (e.getEntity() instanceof Player) return;
        Player k = e.getEntity().getKiller();
        if (k == null) return;
        PlayerData d = plugin.data(k.getUniqueId());
        if (d.job == null) return;
        double base = plugin.job(d.job).getDouble("kill-rewards." + e.getEntityType().name(), -1);
        if (base < 0) return;
        plugin.reward(k, base);
        // Butcher axe ability: double drops
        if ("DOUBLE_DROPS".equals(abilityOf(d.job))
                && d.job.equals(plugin.jobOfItem(k.getInventory().getItemInMainHand()))) {
            List<ItemStack> extra = new ArrayList<>();
            for (ItemStack i : e.getDrops()) extra.add(i.clone());
            e.getDrops().addAll(extra);
        }
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        // Special items must not drop, so nobody else can pick them up
        if (!plugin.getConfig().getBoolean("item-protection.drop-on-death", false)) {
            e.getDrops().removeIf(i -> plugin.jobOfItem(i) != null);
        }

        Player killer = victim.getKiller();
        if (killer == null || killer.equals(victim)) return;
        PlayerData d = plugin.data(killer.getUniqueId());
        if (d.job == null || !plugin.job(d.job).contains("player-kill-reward")) return;
        // Only killing another PvPer pays
        if (!plugin.isPvper(victim)) return;

        long now = System.currentTimeMillis();
        String today = LocalDate.now().toString();
        if (!today.equals(d.dailyKillsDay)) {
            d.dailyKillsDay = today;
            d.dailyKills = 0;
        }
        long cd = plugin.getConfig().getLong("pvp.same-victim-cooldown-hours", 24) * 3600000L;
        String vid = victim.getUniqueId().toString();
        Long last = d.victims.get(vid);
        if (last != null && now - last < cd) {
            plugin.msg(killer, "You just killed this player, no payment.", NamedTextColor.RED);
            return;
        }
        if (d.dailyKills >= plugin.getConfig().getInt("pvp.daily-paid-kill-limit", 10)) {
            plugin.msg(killer, "You reached today's paid kill limit.", NamedTextColor.RED);
            return;
        }
        d.victims.put(vid, now);
        d.dailyKills++;
        plugin.reward(killer, plugin.job(d.job).getDouble("player-kill-reward", 0));
    }

    // ------------------------------------------------------------------
    // PvP: only PvPers can damage each other + item bonus damage
    // ------------------------------------------------------------------
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Player attacker = null;
        if (e.getDamager() instanceof Player pl) {
            attacker = pl;
        } else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player pl2) {
            attacker = pl2;
        }
        if (attacker == null) return;

        // PvP rule
        if (e.getEntity() instanceof Player victim && !victim.equals(attacker)
                && plugin.getConfig().getBoolean("pvp.restrict", true)
                && !attacker.hasPermission("jobs.pvp.bypass")) {
            if (!plugin.isPvper(attacker) || !plugin.isPvper(victim)) {
                e.setCancelled(true);
                attacker.sendActionBar(Component.text(
                        plugin.getConfig().getString("pvp.message", "Only PvPers can damage each other"),
                        NamedTextColor.RED));
                return;
            }
        }

        // Special item bonus damage (grows with item level)
        if (e.getEntity() instanceof LivingEntity && e.getDamager() instanceof Player) {
            String itemJob = plugin.jobOfItem(attacker.getInventory().getItemInMainHand());
            PlayerData d = plugin.data(attacker.getUniqueId());
            if (itemJob != null && itemJob.equals(d.job)) {
                double perLevel = plugin.job(itemJob).getDouble("special-item.damage-bonus-per-level", 0);
                double bonus = perLevel * (d.itemLevel - 1);
                if (bonus > 0) e.setDamage(e.getDamage() * (1 + bonus));
            }
        }
    }

    // ------------------------------------------------------------------
    // Fishing
    // ------------------------------------------------------------------
    @EventHandler
    public void onFish(PlayerFishEvent e) {
        Player p = e.getPlayer();
        PlayerData d = plugin.data(p.getUniqueId());
        if (d.job == null) return;

        if (e.getState() == PlayerFishEvent.State.CAUGHT_FISH) {
            double base = plugin.job(d.job).getDouble("fish-reward", -1);
            if (base > 0) plugin.reward(p, base);
        } else if (e.getState() == PlayerFishEvent.State.CAUGHT_ENTITY && e.getCaught() instanceof Player target) {
            if ("PULL_PLAYER".equals(abilityOf(d.job))
                    && d.job.equals(plugin.jobOfItem(p.getInventory().getItemInMainHand()))
                    && plugin.tryUseAbility(p)) {
                Vector v = p.getLocation().toVector().subtract(target.getLocation().toVector()).normalize()
                        .multiply(1.0 + 0.1 * d.itemLevel);
                v.setY(0.4);
                target.setVelocity(v);
            }
        }
    }

    // ------------------------------------------------------------------
    // Special item ability (right click)
    // ------------------------------------------------------------------
    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Action act = e.getAction();
        if (act != Action.RIGHT_CLICK_BLOCK && act != Action.RIGHT_CLICK_AIR) return;

        String itemJob = plugin.jobOfItem(e.getItem());
        if (itemJob == null) return;
        Player p = e.getPlayer();
        PlayerData d = plugin.data(p.getUniqueId());
        if (!itemJob.equals(d.job)) {
            plugin.msg(p, "This item isn't for your job.", NamedTextColor.RED);
            return;
        }

        Block clicked = e.getClickedBlock();
        boolean interactable = clicked != null && clicked.getType().isInteractable();
        int level = d.itemLevel;

        switch (abilityOf(d.job)) {
            case "DASH" -> {
                if (interactable) return;
                if (plugin.tryUseAbility(p)) dash(p, level);
                e.setCancelled(true);
            }
            case "HEAL_NEARBY" -> {
                if (interactable) return;
                if (plugin.tryUseAbility(p)) heal(p, d, level);
                e.setCancelled(true);
            }
            case "BREAK_3X3" -> {
                if (clicked == null || interactable) return;
                if (plugin.tryUseAbility(p)) break3x3(p, clicked, e.getBlockFace());
                e.setCancelled(true);
            }
            case "FELL_TREE" -> {
                if (clicked == null || !Tag.LOGS.isTagged(clicked.getType())) return;
                if (plugin.tryUseAbility(p)) fell(p, clicked, level);
                e.setCancelled(true);
            }
            case "HARVEST_AREA" -> {
                if (clicked == null) return;
                if (clicked.getType() != Material.FARMLAND && !CROPS.contains(clicked.getType())) return;
                if (plugin.tryUseAbility(p)) harvest(p, clicked, level);
                e.setCancelled(true);
            }
            case "BUILD_WAND" -> {
                if (clicked == null || interactable) return;
                if (plugin.tryUseAbility(p)) buildWand(p, clicked, e.getBlockFace(), level);
                e.setCancelled(true);
            }
            case "LEAP" -> {
                if (interactable) return;
                if (plugin.tryUseAbility(p)) leap(p, level);
                e.setCancelled(true);
            }
            case "FEAST" -> {
                if (interactable) return;
                if (plugin.tryUseAbility(p)) feast(p, d, level);
                e.setCancelled(true);
            }
            case "ENCHANT_BOOKS" -> {
                plugin.menus().openEnchantList(p, 0);
                e.setCancelled(true);
            }
            default -> { /* passive abilities (double drops, hook pull) */ }
        }
    }

    /** Breaks a block through an event so protection plugins (WorldGuard etc.) can veto it. */
    private boolean breakBlock(Player p, Block t, ItemStack tool) {
        if (t.isEmpty() || t.isLiquid() || t.getType().getHardness() < 0) return false;
        BlockBreakEvent ev = new BlockBreakEvent(t, p);
        Bukkit.getPluginManager().callEvent(ev);
        if (ev.isCancelled()) return false;
        t.breakNaturally(tool);
        return true;
    }

    private void dash(Player p, int level) {
        Vector v = p.getLocation().getDirection().normalize().multiply(1.5 + 0.1 * level);
        v.setY(Math.max(v.getY(), 0.25));
        p.setVelocity(v);
    }

    private void leap(Player p, int level) {
        Vector v = p.getLocation().getDirection().normalize().multiply(1.2 + 0.1 * level);
        v.setY(0.9 + 0.05 * level);
        p.setVelocity(v);
        PotionEffectType slow = Registry.EFFECT.get(NamespacedKey.minecraft("slow_falling"));
        if (slow != null) p.addPotionEffect(new PotionEffect(slow, 120, 0, true, false, true));
    }

    private void heal(Player p, PlayerData d, int level) {
        double amount = 4 + level;
        int healed = 0;
        for (Entity en : p.getNearbyEntities(6, 6, 6)) {
            if (!(en instanceof Player t)) continue;
            AttributeInstance ai = t.getAttribute(Attribute.MAX_HEALTH);
            double max = ai != null ? ai.getValue() : 20.0;
            if (t.getHealth() >= max) continue;
            t.setHealth(Math.min(max, t.getHealth() + amount));
            t.sendActionBar(Component.text("Healed", NamedTextColor.GREEN));
            healed++;
        }
        if (healed > 0) plugin.reward(p, plugin.job(d.job).getDouble("heal-reward", 0) * healed);
    }

    private void feast(Player p, PlayerData d, int level) {
        int boost = 6 + level / 2;
        p.setFoodLevel(Math.min(20, p.getFoodLevel() + boost));
        p.setSaturation(Math.min(20f, p.getSaturation() + boost));
        int fed = 0;
        for (Entity en : p.getNearbyEntities(6, 6, 6)) {
            if (!(en instanceof Player t) || t.getFoodLevel() >= 20) continue;
            t.setFoodLevel(Math.min(20, t.getFoodLevel() + boost));
            t.setSaturation(Math.min(20f, t.getSaturation() + boost));
            t.sendActionBar(Component.text("Fed", NamedTextColor.GREEN));
            fed++;
        }
        if (fed > 0) plugin.reward(p, plugin.job(d.job).getDouble("feed-reward", 0) * fed);
    }

    private void break3x3(Player p, Block center, BlockFace face) {
        ItemStack tool = p.getInventory().getItemInMainHand();
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    boolean skip;
                    if (face == BlockFace.UP || face == BlockFace.DOWN) skip = y != 0;
                    else if (face == BlockFace.NORTH || face == BlockFace.SOUTH) skip = z != 0;
                    else skip = x != 0;
                    if (skip) continue;
                    breakBlock(p, center.getRelative(x, y, z), tool);
                }
            }
        }
    }

    private void fell(Player p, Block start, int level) {
        int max = 40 + 20 * level;
        ItemStack tool = p.getInventory().getItemInMainHand();
        Deque<Block> queue = new ArrayDeque<>();
        Set<Block> seen = new HashSet<>();
        queue.add(start);
        seen.add(start);
        int count = 0;
        while (!queue.isEmpty() && count < max) {
            Block b = queue.poll();
            if (breakBlock(p, b, tool)) count++;
            for (int x = -1; x <= 1; x++) {
                for (int y = -1; y <= 1; y++) {
                    for (int z = -1; z <= 1; z++) {
                        Block n = b.getRelative(x, y, z);
                        if (Tag.LOGS.isTagged(n.getType()) && seen.add(n)) queue.add(n);
                    }
                }
            }
        }
    }

    private void harvest(Player p, Block center, int level) {
        int r = 2 + level / 4;
        ItemStack tool = p.getInventory().getItemInMainHand();
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                for (int y = 0; y <= 1; y++) {
                    Block t = center.getRelative(x, y, z);
                    if (!CROPS.contains(t.getType())) continue;
                    if (!(t.getBlockData() instanceof Ageable a) || a.getAge() < a.getMaximumAge()) continue;
                    Material m = t.getType();
                    if (!breakBlock(p, t, tool)) continue;
                    t.setType(m); // replant
                    if (t.getBlockData() instanceof Ageable na) {
                        na.setAge(0);
                        t.setBlockData(na);
                    }
                }
            }
        }
    }

    /**
     * Builder wand: copies the clicked block across a plane next to it.
     * The radius grows with item level and blocks are taken from the inventory.
     */
    private void buildWand(Player p, Block clicked, BlockFace face, int level) {
        Material m = clicked.getType();
        if (!m.isBlock() || !m.isItem() || m.isAir()) return;
        int r = 1 + level / 4;
        boolean creative = p.getGameMode() == GameMode.CREATIVE;

        outer:
        for (int a = -r; a <= r; a++) {
            for (int b = -r; b <= r; b++) {
                int ox = 0, oy = 0, oz = 0;
                switch (face) {
                    case UP, DOWN -> {
                        ox = a;
                        oz = b;
                    }
                    case NORTH, SOUTH -> {
                        ox = a;
                        oy = b;
                    }
                    default -> {
                        oz = a;
                        oy = b;
                    }
                }
                Block src = clicked.getRelative(ox, oy, oz);
                if (src.getType() != m) continue;
                Block t = src.getRelative(face);
                if (!t.isEmpty()) continue;
                if (!creative && !p.getInventory().contains(m)) break outer;

                BlockState replaced = t.getState();
                t.setBlockData(src.getBlockData(), false);
                BlockPlaceEvent ev = new BlockPlaceEvent(t, replaced, src,
                        p.getInventory().getItemInMainHand(), p, true, EquipmentSlot.HAND);
                Bukkit.getPluginManager().callEvent(ev);
                if (ev.isCancelled() || !ev.canBuild()) {
                    replaced.update(true, false);
                    continue;
                }
                if (!creative) p.getInventory().removeItem(new ItemStack(m, 1));
            }
        }
    }

    // ------------------------------------------------------------------
    // Special item protection
    // ------------------------------------------------------------------
    private boolean special(ItemStack it) {
        return plugin.jobOfItem(it) != null;
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (plugin.getConfig().getBoolean("item-protection.prevent-drop-by-hand", true)
                && special(e.getItemDrop().getItemStack())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!plugin.getConfig().getBoolean("item-protection.prevent-moving-to-chest", true)) return;
        if (e.getView().getTopInventory().getHolder() instanceof Menus.Holder) return;
        if (e.getView().getTopInventory().getType() == InventoryType.CRAFTING) return;
        if (!(e.getWhoClicked() instanceof Player p)) return;

        boolean inTop = e.getClickedInventory() == e.getView().getTopInventory();
        boolean block = false;
        if (inTop && special(e.getCursor())) block = true;
        if (e.getClick().isShiftClick() && special(e.getCurrentItem())) block = true;
        if (inTop && e.getClick() == ClickType.NUMBER_KEY && e.getHotbarButton() >= 0
                && special(p.getInventory().getItem(e.getHotbarButton()))) block = true;
        if (block) e.setCancelled(true);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (!plugin.getConfig().getBoolean("item-protection.prevent-moving-to-chest", true)) return;
        if (e.getView().getTopInventory().getType() == InventoryType.CRAFTING) return;
        if (!special(e.getOldCursor())) return;
        int topSize = e.getView().getTopInventory().getSize();
        for (int slot : e.getRawSlots()) {
            if (slot < topSize) {
                e.setCancelled(true);
                return;
            }
        }
    }

    // ------------------------------------------------------------------
    // Chat: job icon next to the name
    // ------------------------------------------------------------------
    @EventHandler
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        PlayerData d = plugin.data(p.getUniqueId());
        if (d.job == null || !plugin.getConfig().getBoolean("display.show-in-chat", true)) return;
        Component prefix = plugin.iconComponent(p).append(Component.text(" "));
        e.renderer(ChatRenderer.viewerUnaware((source, name, msg) ->
                prefix.append(name).append(Component.text(": ")).append(msg)));
    }
}
