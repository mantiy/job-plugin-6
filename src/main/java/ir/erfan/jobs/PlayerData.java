package ir.erfan.jobs;

import java.util.HashMap;
import java.util.Map;

/** Saved data of one player. */
public class PlayerData {
    public String job;                 // job key (e.g. MINER). null = no job chosen yet
    public int xp;                     // job XP
    public int age = 1;                // current age (1 to 8)
    public int itemLevel = 1;          // level of the special item
    public long lastChange;            // last time the player changed jobs
    public boolean readyNotified;      // "ready to age up" message already sent?

    public int dailyKills;             // paid player kills today (PvPer)
    public String dailyKillsDay = "";  // date of the counter above

    public double dailyEarned;         // money earned from the job today (for the daily cap)
    public String dailyEarnedDay = ""; // date of the counter above

    // Enchanter: books made today
    public String enchantDay = "";
    public int enchantCount;

    // Daily quests
    public String questDay = "";       // date of the quest progress below
    public final int[] questProgress = new int[5];
    public int questDone;              // bitmask of completed quests

    // Battle pass (resets every month)
    public String passMonth = "";
    public int passPoints;
    public int passPremiumClaimed;     // highest level whose premium reward was paid
    public int passClaimed;            // highest level whose reward was paid

    // Monthly leaderboard (money earned from the job this month)
    public String monthKey = "";
    public double monthEarned;

    public final Map<String, Integer> skills = new HashMap<>(); // skill levels
    public final Map<String, Long> victims = new HashMap<>();   // victim -> time of last paid kill

    public int skill(String id) {
        return skills.getOrDefault(id, 0);
    }
}
