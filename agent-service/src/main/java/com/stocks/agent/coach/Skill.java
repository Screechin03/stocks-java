package com.stocks.agent.coach;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * One skill as the learner sees it: what it teaches, the steps to follow, and how far they are.
 *
 * @param suggested written by the coach for this learner (counts only what they did after it was suggested);
 *                  false = one of the basics everyone has (counts everything)
 * @param reason    why the coach suggested it to this learner; null for the basics
 * @param doneAt    when code first saw it done. Kept: a skill once done stays done, even when the orders that
 *                  showed it are no longer in the exchange's recent lists
 */
public record Skill(String id, boolean suggested, String name, String teaches, String reason, List<Step> steps, Goal goal,
                    Instant createdAt, Instant doneAt, int have, int need, String progress) {

    /** @param page where to do it: one of PAGES, or null */
    public record Step(String text, String page) {
    }

    public static final Set<String> PAGES = Set.of("trade", "options", "strategies", "rewind", "analytics", "agents");
}
