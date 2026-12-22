package com.stocks.agent.coach;

import com.stocks.agent.coach.Goal.Kind;
import com.stocks.agent.coach.Skill.Step;

import java.util.List;

/** The skills every learner starts with. Defined here, not stored: only each learner's progress is stored. */
final class Basics {

    record Basic(String id, String name, String teaches, List<Step> steps, Goal goal) {
    }

    private static Goal goal(Kind kind, int count) {
        return new Goal(kind, count, null, null);
    }

    static final List<Basic> ALL = List.of(
            new Basic("basic-market-buy", "Buy at the market price", "On Trade, buy without setting a price. You pay the best ask, and the spread.", List.of(
                    new Step("Open Trade and pick a market from the list.", "trade"),
                    new Step("In the ticket, choose Buy and leave the price empty.", "trade"),
                    new Step("Place the order and compare what you paid with the last price before you clicked.", "trade")),
                    goal(Kind.MARKET_BUY, 1)),
            new Basic("basic-limit", "Wait at your own price", "Set a price below the market. Your order waits in the book: you earn the spread instead of paying it.", List.of(
                    new Step("On Trade, look at the best bid and ask in the book.", "trade"),
                    new Step("Choose Buy and type a price between the bid and the ask, or below the bid.", "trade"),
                    new Step("Place it and watch your order wait in the book, marked as yours.", "trade")),
                    goal(Kind.LIMIT_ORDER, 1)),
            new Basic("basic-cancel", "Change your mind in time", "Cancel an order that is still waiting.", List.of(
                    new Step("Place a limit order far from the price, so it waits.", "trade"),
                    new Step("Find it under your open orders and cancel it.", "trade")),
                    goal(Kind.CANCEL, 1)),
            new Basic("basic-stop", "Protect a position with a stop", "Add a stop below what you bought. It sells for you if the price falls there.", List.of(
                    new Step("Buy a few shares of any market.", "trade"),
                    new Step("Add a stop a little below the price you paid.", "trade"),
                    new Step("Decide before you need to how much you are willing to lose.", null)),
                    goal(Kind.STOP, 1)),
            new Basic("basic-fired", "Let a stop or target do its job", "Leave one waiting until the price reaches it.", List.of(
                    new Step("Set a stop or a target close to the price.", "trade"),
                    new Step("Wait without moving it. Watch the order it sends when the price gets there.", "trade")),
                    goal(Kind.TRIGGER_FIRED, 1)),
            new Basic("basic-short", "Sell short and buy back", "Sell borrowed shares and buy them back. You profit if the price falls, and can lose without limit if it rises.", List.of(
                    new Step("On Trade, choose Sell short in the ticket and sell a few shares.", "trade"),
                    new Step("Note the deposit the exchange holds while you owe the shares.", "trade"),
                    new Step("Buy them back with Cover and see what the round trip made.", "trade")),
                    goal(Kind.SHORT_COVERED, 1)),
            new Basic("basic-option", "Trade an option", "On Options, buy a call or a put. Watch how the Greeks say it will move.", List.of(
                    new Step("Open Options and pick an expiry and a level on the board.", "options"),
                    new Step("Read its delta: how much it moves when the index moves a point.", "options"),
                    new Step("Buy one unit and follow its value as the index moves.", "options")),
                    goal(Kind.OPTION_DEAL, 1)),
            new Basic("basic-strategy", "Let a rule trade for you", "On Strategies, test a rule on the past, then run it live.", List.of(
                    new Step("Open Strategies, choose a market and a rule.", "strategies"),
                    new Step("Test it on the past and compare it with simply holding.", "strategies"),
                    new Step("Run it live with a small budget and read its decisions.", "strategies")),
                    goal(Kind.STRATEGY, 1)),
            new Basic("basic-markets", "Trade three markets", "Different markets move differently. Diversifying lowers risk only if they do not move together.", List.of(
                    new Step("Trade a second market from a different sector.", "trade"),
                    new Step("Then a third, and see how they move together on Analytics.", "analytics")),
                    goal(Kind.MARKETS, 3)),
            new Basic("basic-trips", "Finish ten round trips", "A trip is shares bought and sold again. Ten are the least that say anything about your way of trading.", List.of(
                    new Step("Buy, then sell the same shares. That is one trip.", "trade"),
                    new Step("Repeat until you have ten, and read your report card.", "analytics")),
                    goal(Kind.TRIPS, 10)),
            new Basic("basic-profit-factor", "Win more than you lose over ten trips", "All wins divided by all losses above 1. Many small losses are fine if the wins are bigger.", List.of(
                    new Step("Before each trip, decide where you will take the loss and where the profit.", "trade"),
                    new Step("Cut losers early and let winners run to the target.", "trade"),
                    new Step("Check your profit factor on Analytics after each trip.", "analytics")),
                    new Goal(Kind.PROFIT_FACTOR, 10, null, null)),
            new Basic("basic-small-losses", "Keep every loss under 2%", "Over five trips in a row. Small losses are what keep traders in the game.", List.of(
                    new Step("Each time you buy, add a stop about 1.5% below the price.", "trade"),
                    new Step("Never move a stop further away once it is set.", "trade"),
                    new Step("Count your trips in a row on this page.", "analytics")),
                    new Goal(Kind.SMALL_LOSSES, 5, null, 2.0)));

    private Basics() {
    }
}
