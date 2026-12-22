package com.stocks.agent.coach;

import java.time.Instant;
import java.util.List;

/**
 * Where a learner's profile is kept. For a basic skill only its progress is stored (have, doneAt); for a suggested
 * one, the whole skill, since the coach wrote it for this learner alone.
 */
public interface SkillStore {

    /** One stored row. For basics, name, teaches, reason, steps and goal are null. */
    record Row(String id, String name, String teaches, String reason, List<Skill.Step> steps, Goal goal, Instant createdAt,
               Instant doneAt, int have) {
        Row progress(int have, Instant doneAt) {
            return new Row(id, name, teaches, reason, steps, goal, createdAt, doneAt, have);
        }
    }

    List<Row> of(String user);

    void save(String user, Row row);

    void delete(String user, String id);
}
