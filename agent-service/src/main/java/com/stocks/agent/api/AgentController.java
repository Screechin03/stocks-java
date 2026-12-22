package com.stocks.agent.api;

import com.stocks.agent.core.Brain;
import com.stocks.agent.core.Run;
import com.stocks.agent.core.Runs;
import com.stocks.agent.director.Director;
import com.stocks.agent.eval.Evaluation;
import com.stocks.agent.memory.Memory;
import com.stocks.agent.research.Researcher;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Starting work is a POST that answers at once (202) with the run; the screen then asks for what is new every
 * second with ?after=n. Polling instead of a stream: an EventSource can't send our Authorization header, and a
 * second a step is plenty for watching an agent think.
 */
@RestController
@RequestMapping("/api/agents")
class AgentController {

    private final Brain brain;
    private final Runs runs;
    private final Researcher researcher;
    private final Director director;
    private final Evaluation evaluation;
    private final Memory memory;

    AgentController(Brain brain, Runs runs, Researcher researcher, Director director, Evaluation evaluation, Memory memory) {
        this.brain = brain;
        this.runs = runs;
        this.researcher = researcher;
        this.director = director;
        this.evaluation = evaluation;
        this.memory = memory;
    }

    /** @param memory whether the research memory can be used (a key, and Cassandra answering) */
    record Status(boolean ready, String model, boolean memory) {
    }

    /** @param events only those after `after`; eventCount says where to ask from next time */
    record RunView(String id, Run.Kind kind, Run.Stage stage, Instant created, long tokens, int eventCount,
                   List<Run.Event> events, Object result, String error) {
        static RunView of(Run r, int after) {
            List<Run.Event> events = r.since(after);
            return new RunView(r.id(), r.kind(), r.stage(), r.created(), r.tokens(), after + events.size(), events, r.result(), r.error());
        }
    }

    record Brief(String brief) {
    }

    @GetMapping("/status")
    Status status() {
        return new Status(brain.ready(), brain.name(), brain.ready() && memory.on());
    }

    @PostMapping("/evaluations")
    @ResponseStatus(HttpStatus.ACCEPTED)
    RunView evaluate(@AuthenticationPrincipal Jwt jwt, @RequestBody Evaluation.Request r) {
        return RunView.of(evaluation.start(jwt.getSubject(), jwt.getTokenValue(), r), 0);
    }

    @PostMapping("/research")
    @ResponseStatus(HttpStatus.ACCEPTED)
    RunView research(@AuthenticationPrincipal Jwt jwt, @RequestBody Researcher.Request r) {
        return RunView.of(researcher.start(jwt.getSubject(), jwt.getTokenValue(), r), 0);
    }

    @PostMapping("/director")
    @ResponseStatus(HttpStatus.ACCEPTED)
    RunView direct(@AuthenticationPrincipal Jwt jwt, @RequestBody Brief b) {
        return RunView.of(director.plan(jwt.getSubject(), jwt.getTokenValue(), b.brief()), 0);
    }

    @GetMapping("/runs")
    List<RunView> mine(@AuthenticationPrincipal Jwt jwt) {
        return runs.of(jwt.getSubject()).stream().map(r -> new RunView(r.id(), r.kind(), r.stage(), r.created(), r.tokens(), 0, List.of(), null, r.error())).toList();
    }

    @GetMapping("/runs/{id}")
    RunView one(@AuthenticationPrincipal Jwt jwt, @PathVariable String id, @RequestParam(defaultValue = "0") int after) {
        return RunView.of(find(jwt, id), after);
    }

    @PostMapping("/runs/{id}/approve")
    RunView approve(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        Run run = find(jwt, id);
        director.approve(run, jwt.getTokenValue());
        return RunView.of(run, 0);
    }

    @PostMapping("/runs/{id}/reject")
    RunView reject(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        Run run = find(jwt, id);
        director.reject(run);
        return RunView.of(run, 0);
    }

    /** Thinking stops at the next turn; a running plan stops within a fifth of a second and puts the markets back. */
    @PostMapping("/runs/{id}/cancel")
    RunView cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        Run run = find(jwt, id);
        run.cancel();
        run.move(Set.of(Run.Stage.AWAITING_APPROVAL), Run.Stage.CANCELLED);
        return RunView.of(run, 0);
    }

    private Run find(Jwt jwt, String id) {
        return runs.find(id, jwt.getSubject()).orElseThrow(NotFound::new);
    }

    static class NotFound extends RuntimeException {
    }
}
