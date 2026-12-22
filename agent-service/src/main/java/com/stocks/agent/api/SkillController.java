package com.stocks.agent.api;

import com.stocks.agent.coach.Coach;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The learner's skills. Reading the profile also checks it: the service asks the exchange what the learner did,
 * with their own token, and marks what is newly done. The browser never says a skill is done.
 */
@RestController
@RequestMapping("/api/agents/skills")
class SkillController {

    private final Coach coach;

    SkillController(Coach coach) {
        this.coach = coach;
    }

    @GetMapping
    Coach.Profile profile(@AuthenticationPrincipal Jwt jwt) {
        return coach.profile(jwt.getSubject(), jwt.getTokenValue());
    }

    /** Starts the coach; follow it at /api/agents/runs/{id} like any agent. */
    @PostMapping("/suggestions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    AgentController.RunView suggest(@AuthenticationPrincipal Jwt jwt) {
        return AgentController.RunView.of(coach.suggest(jwt.getSubject(), jwt.getTokenValue()), 0);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void drop(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        coach.drop(jwt.getSubject(), id);
    }
}
