package com.stocks.agent.coach;

import com.stocks.agent.core.Run;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/** The coach's tools: two to look at the learner, one to propose. Proposals are checked by code before anything is kept. */
final class Coaching {

    static final int MAX_PROPOSALS = 4;

    /** A skill as the model writes it. */
    record Draft(String name, String teaches, String reason, List<Skill.Step> steps, Goal goal) {
    }

    record Proposal(List<Draft> skills) {
    }

    private final String profile;
    private final String habits;
    private final Set<String> symbols;
    private final List<Skill> existing;
    private final Run run;
    private final Function<List<Draft>, List<Skill>> keep;
    private int proposals;
    private volatile List<Skill> kept;

    /** @param keep stores accepted drafts and answers them as skills */
    Coaching(String profile, String habits, Set<String> symbols, List<Skill> existing, Run run, Function<List<Draft>, List<Skill>> keep) {
        this.profile = profile;
        this.habits = habits;
        this.symbols = symbols;
        this.existing = existing;
        this.run = run;
        this.keep = keep;
    }

    @Tool(name = "profile", description = "The learner's skills: each with done or not, progress, and what finishes it.")
    String profile() {
        return profile;
    }

    @Tool(name = "habits", description = "How the learner trades, measured from their orders, trips, stops, options and rules.")
    String habits() {
        return habits;
    }

    @Tool(name = "propose", description = "Submit 3 new skills. Returns 'Accepted' or the problems to fix; then call propose again with all 3.")
    synchronized String propose(@ToolParam(description = "the new skills") Proposal proposal) {
        if (kept != null) return "Already accepted. Stop here.";
        if (++proposals > MAX_PROPOSALS) return "No more proposals.";
        List<String> problems = problems(proposal == null ? null : proposal.skills());
        if (!problems.isEmpty()) {
            run.log("coach", "note", "Sent back with " + problems.size() + (problems.size() == 1 ? " problem." : " problems."), problems);
            return "Not accepted. Fix these and call propose again with all the skills:\n- " + String.join("\n- ", problems);
        }
        kept = keep.apply(proposal.skills());
        return "Accepted. They are in the learner's profile now. Stop here.";
    }

    List<String> problems(List<Draft> drafts) {
        List<String> problems = new ArrayList<>();
        if (drafts == null || drafts.isEmpty() || drafts.size() > 3) return List.of("Send 1 to 3 skills (3 is best).");
        Set<String> names = new HashSet<>();
        existing.forEach(s -> names.add(s.name().toLowerCase(Locale.ROOT)));
        Set<Goal> open = new HashSet<>();
        existing.stream().filter(s -> s.doneAt() == null).forEach(s -> open.add(s.goal()));
        for (int i = 0; i < drafts.size(); i++) {
            Draft d = drafts.get(i);
            String at = "Skill " + (i + 1) + ": ";
            if (d == null) {
                problems.add(at + "is empty.");
                continue;
            }
            text(problems, at + "name", d.name(), 3, 60);
            text(problems, at + "teaches", d.teaches(), 10, 200);
            text(problems, at + "reason", d.reason(), 10, 200);
            if (d.name() != null && !d.name().isBlank()) {
                if (!Character.isUpperCase(d.name().strip().charAt(0))) problems.add(at + "start the name with a capital letter (sentence case).");
                if (!names.add(d.name().strip().toLowerCase(Locale.ROOT))) problems.add(at + "the name \"" + d.name().strip() + "\" is taken: the learner has a skill with that name.");
            }
            if (d.steps() == null || d.steps().size() < 2 || d.steps().size() > 5) problems.add(at + "give 2 to 5 steps.");
            else for (int n = 0; n < d.steps().size(); n++) {
                Skill.Step s = d.steps().get(n);
                if (s == null) {
                    problems.add(at + "step " + (n + 1) + " is empty.");
                    continue;
                }
                text(problems, at + "step " + (n + 1), s.text(), 5, 160);
                if (s.page() != null && !Skill.PAGES.contains(s.page())) problems.add(at + "step " + (n + 1) + " page must be one of " + Skill.PAGES + " or null.");
            }
            if (d.goal() == null) problems.add(at + "every skill needs a goal.");
            else {
                d.goal().problems(symbols).forEach(p -> problems.add(at + p + "."));
                if (!open.add(d.goal())) problems.add(at + "another open skill already has this exact goal: choose a different one.");
            }
        }
        return problems;
    }

    /** Length, and the punctuation the interface never shows. */
    private static void text(List<String> problems, String what, String s, int min, int max) {
        if (s == null || s.strip().length() < min || s.strip().length() > max) problems.add(what + " must be " + min + " to " + max + " characters.");
        else if (s.contains("\u2014") || s.contains("\u2013") || s.contains("\u00b7")) problems.add(what + " uses a dash or a middle dot: use a period, comma or colon instead.");
    }

    List<Skill> kept() {
        return kept;
    }

    boolean done() {
        return kept != null || proposals >= MAX_PROPOSALS;
    }
}
