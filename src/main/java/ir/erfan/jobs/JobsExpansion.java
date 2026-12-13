package ir.erfan.jobs;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * PlaceholderAPI placeholders:
 * %jobs_job%         job name
 * %jobs_job_key%     job key (e.g. MINER), good for scoreboards
 * %jobs_job_icon%    job icon (resource pack glyph)
 * %jobs_age%         age name
 * %jobs_age_number%  age number (1 to 8)
 * %jobs_xp%          job XP
 * %jobs_item_level%  level of the special item
 * %jobs_quests%      daily quests done, e.g. 2/3
 * %jobs_pass_level%  battle pass level, e.g. 5/30
 * %jobs_pass_premium% yes / no (premium battle pass)
 * %jobs_month_earned% money earned this month
 */
public class JobsExpansion extends PlaceholderExpansion {

    private final JobsPlugin plugin;

    public JobsExpansion(JobsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "jobs";
    }

    @Override
    public @NotNull String getAuthor() {
        return "erfan";
    }

    @Override
    public @NotNull String getVersion() {
        return "1.0.0";
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        if (player == null) return "";
        PlayerData d = plugin.data(player.getUniqueId());
        Progress pr = plugin.progress();
        switch (params) {
            case "quests" -> {
                return pr.questsDone(d) + "/" + pr.questsTotal();
            }
            case "pass_level" -> {
                return pr.passLevel(d) + "/" + plugin.getConfig().getInt("battle-pass.max-level", 50);
            }
            case "pass_premium" -> {
                Player online = player.getPlayer();
                return online != null && pr.hasPremium(online) ? "yes" : "no";
            }
            case "month_earned" -> {
                return String.valueOf(Math.round(pr.monthEarned(d)));
            }
            default -> {
            }
        }
        if (d.job == null) {
            return switch (params) {
                case "job", "job_key", "age" -> "-";
                case "job_icon" -> "";
                case "age_number", "xp", "item_level" -> "0";
                default -> null;
            };
        }
        return switch (params) {
            case "job" -> plugin.job(d.job).getString("name", d.job);
            case "job_key" -> d.job;
            case "job_icon" -> plugin.job(d.job).getString("icon", "");
            case "age" -> plugin.getConfig().getString("ages.list." + d.age + ".name", String.valueOf(d.age));
            case "age_number" -> String.valueOf(d.age);
            case "xp" -> String.valueOf(d.xp);
            case "item_level" -> String.valueOf(d.itemLevel);
            default -> null;
        };
    }
}
