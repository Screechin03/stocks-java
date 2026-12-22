package com.stocks.agent.director;

import com.stocks.agent.core.AgentLoop;
import com.stocks.agent.core.Run;
import com.stocks.agent.core.Scripted;
import com.stocks.agent.exchange.Exchange;
import org.junit.jupiter.api.Test;
import org.springframework.ai.model.tool.DefaultToolCallingManager;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlanningTest {

    private final Exchange exchange = mock(Exchange.class);
    private final List<Exchange.Instrument> ours = List.of(new Exchange.Instrument("TCS", "Tata Consultancy Services", null),
            new Exchange.Instrument("HDFCBANK", "HDFC Bank", null));
    private final Run run = new Run("r", "me", Run.Kind.DIRECTOR, Instant.EPOCH);

    @Test
    void theModelSeesThePlanAsAStructuredTool() {
        ToolCallback[] tools = ToolCallbacks.from(new Planning(exchange, "t", ours, run));
        String schema = Arrays.stream(tools).filter(t -> t.getToolDefinition().name().equals("propose")).findFirst().orElseThrow()
                .getToolDefinition().inputSchema();
        assertThat(schema).contains("\"steps\"").contains("\"DIALS\"").contains("\"SHOCK\"").contains("\"ECONOMY\"").contains("\"says\"");
    }

    @Test
    void aRejectedPlanIsFixedAndAccepted() {
        when(exchange.dials(anyString(), anyString())).thenAnswer(i -> new Exchange.Settings(i.getArgument(1), 3_500_00, false, Exchange.Dials.NORMAL));
        Planning planning = new Planning(exchange, "t", ours, run);
        Scripted model = new Scripted()
                .calls("Look first.", "markets", "{}")
                .calls("A rate hike.", "propose", """
                        {"plan":{"title":"Rate hike","expectation":"Banks hold up, IT falls.","steps":[
                          {"second":0,"action":"ECONOMY","rate":7.5,"says":"The RBI raises rates."}]}}""")
                .calls("Fixed the rate.", "propose", """
                        {"plan":{"title":"Rate hike","expectation":"Banks hold up, IT falls.","steps":[
                          {"second":0,"action":"ECONOMY","rate":0.075,"fear":1.4,"says":"The RBI raises rates."},
                          {"second":15,"action":"SHOCK","symbol":"TCS","percent":-2.5,"says":"IT sells off."}]}}""");

        AgentLoop.Outcome outcome = new AgentLoop(model, DefaultToolCallingManager.builder().build(), 8)
                .run("s", "t", List.of(ToolCallbacks.from(planning)), planning::done, () -> false, AgentLoop.logTo(run, "planner"));

        assertThat(outcome.done()).isTrue();
        assertThat(planning.accepted().steps()).hasSize(2);
        assertThat(planning.accepted().steps().get(1).percent()).isEqualTo(-2.5);
        List<String> results = run.since(0).stream().filter(e -> e.type().equals("result")).map(Run.Event::text).toList();
        assertThat(results.get(0)).contains("TCS (Tata Consultancy Services), sector IT, price 3500.00");
        assertThat(results.get(1)).contains("rate is a fraction: 0.075 means 7.5%");
        assertThat(results.get(2)).contains("Accepted");
    }
}
