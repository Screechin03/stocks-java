package com.stocks.agent.coach;

import com.stocks.agent.coach.Goal.Kind;
import com.stocks.agent.exchange.Exchange.Trigger;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static com.stocks.agent.coach.Fakes.activity;
import static com.stocks.agent.coach.Fakes.at;
import static com.stocks.agent.coach.Fakes.order;
import static com.stocks.agent.coach.Fakes.trade;
import static org.assertj.core.api.Assertions.assertThat;

class GoalTest {

    @Test
    void ordersCountByTypeMarketAndTime() {
        Activity a = activity(List.of(
                order(1, "TCS", "BUY", "NORMAL", "LIMIT", 0, "OPEN"),
                order(2, "TCS", "BUY", "NORMAL", "LIMIT", 10, "FILLED"),
                order(3, "INFY", "BUY", "NORMAL", "LIMIT", 0, "CANCELLED"),
                order(4, "INFY", "BUY", "NORMAL", "MARKET", 10, "FILLED")), List.of());

        assertThat(new Goal(Kind.LIMIT_ORDER, 3, null, null).progress(a, Instant.EPOCH).text()).isEqualTo("3 of 3 limit orders");
        assertThat(new Goal(Kind.LIMIT_ORDER, 3, "TCS", null).progress(a, Instant.EPOCH).have()).isEqualTo(2);
        assertThat(new Goal(Kind.LIMIT_ORDER, 3, null, null).progress(a, at(2)).have()).isEqualTo(2); // only what came after
        assertThat(new Goal(Kind.LIMIT_FILLED, 1, null, null).progress(a, Instant.EPOCH).done()).isTrue();
        assertThat(new Goal(Kind.CANCEL, 1, "TCS", null).progress(a, Instant.EPOCH).done()).isFalse();
        assertThat(new Goal(Kind.MARKET_BUY, 2, null, null).progress(a, Instant.EPOCH).text()).isEqualTo("1 of 2 market buys that filled");
    }

    @Test
    void tripsPairFirstInFirstOutLikeTheAnalyticsPage() {
        Activity a = activity(List.of(), List.of(
                trade(1, "TCS", "BUY", 10, 100_00),
                trade(2, "TCS", "BUY", 10, 110_00),
                trade(3, "TCS", "SELL", 15, 120_00),   // closes all of the first lot and half of the second
                trade(4, "INFY", "SELL", 5, 50_00),    // a short
                trade(5, "INFY", "BUY", 5, 55_00)));   // bought back at a loss

        List<Activity.Trip> trips = a.trips();
        assertThat(trips).hasSize(3);
        assertThat(trips.get(0).pnlPaise()).isEqualTo(10 * 20_00);
        assertThat(trips.get(1).pnlPaise()).isEqualTo(5 * 10_00);
        assertThat(trips.get(2).longTrip()).isFalse();
        assertThat(trips.get(2).gain()).isEqualTo(-0.10);
        assertThat(new Goal(Kind.WINNING_TRIPS, 2, null, null).progress(a, Instant.EPOCH).done()).isTrue();
        assertThat(new Goal(Kind.MARKETS, 2, null, null).progress(a, at(4)).text()).isEqualTo("1 of 2 markets traded");
    }

    @Test
    void streaksAndRatiosCanGoBack() {
        Activity a = activity(List.of(), List.of(
                trade(1, "TCS", "BUY", 1, 100_00), trade(2, "TCS", "SELL", 1, 95_00),    // -5%
                trade(3, "TCS", "BUY", 1, 100_00), trade(4, "TCS", "SELL", 1, 99_00),    // -1%
                trade(5, "TCS", "BUY", 1, 100_00), trade(6, "TCS", "SELL", 1, 103_00))); // +3%

        Goal.Progress small = new Goal(Kind.SMALL_LOSSES, 3, null, 2.0).progress(a, Instant.EPOCH);
        assertThat(small.have()).isEqualTo(2); // the -5% trip broke the streak
        assertThat(small.text()).isEqualTo("2 of 3 trips in a row under a 2% loss");
        Goal.Progress factor = new Goal(Kind.PROFIT_FACTOR, 3, null, null).progress(a, Instant.EPOCH);
        assertThat(factor.done()).isFalse(); // wins 3, losses 6
        assertThat(factor.text()).isEqualTo("Last 3 trips: wins over losses 0.50. It needs to be above 1");
        assertThat(Kind.SMALL_LOSSES.monotonic()).isFalse();
    }

    @Test
    void stopsAndTargetsDependOnWhichWayTheTriggerCloses() {
        var sellStop = new Trigger(1, "TCS", "SELL", 95.0, null, false, "WAITING", at(1));
        var coverStop = new Trigger(2, "TCS", "BUY", null, 105.0, false, "FIRED", at(2));
        var forced = new Trigger(3, "TCS", "BUY", null, 130.0, true, "WAITING", at(3)); // the exchange's, not the learner's
        Activity a = new Activity(List.of(), List.of(), List.of(sellStop, coverStop, forced), List.of(), List.of());

        assertThat(new Goal(Kind.STOP, 3, null, null).progress(a, Instant.EPOCH).have()).isEqualTo(2);
        assertThat(new Goal(Kind.TARGET, 1, null, null).progress(a, Instant.EPOCH).have()).isZero();
        assertThat(new Goal(Kind.TRIGGER_FIRED, 1, null, null).progress(a, Instant.EPOCH).done()).isTrue();
    }

    @Test
    void theModelsGoalsAreCheckedAgainstTheMenu() {
        assertThat(new Goal(Kind.MARKETS, 9, null, null).problems(Set.of("TCS"))).singleElement().asString().contains("2 to 6");
        assertThat(new Goal(Kind.LIMIT_ORDER, 2, "ACME", null).problems(Set.of("TCS"))).singleElement().asString().contains("not a market here");
        assertThat(new Goal(Kind.SMALL_LOSSES, 5, null, null).problems(Set.of())).singleElement().asString().contains("0.5 to 5");
        assertThat(new Goal(Kind.OPTION_DEAL, 1, "TCS", null).problems(Set.of("TCS"))).singleElement().asString().contains("can't be used");
        assertThat(new Goal(null, 1, null, null).problems(Set.of())).singleElement().asString().startsWith("goal.kind must be one of");
    }
}
