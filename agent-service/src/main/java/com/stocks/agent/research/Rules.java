package com.stocks.agent.research;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The three rules strategy-service knows, as the agent names them: a type and two numbers. Checked here first, so a
 * wrong number costs no backtest and the model gets a sentence it can act on instead of an HTTP error.
 */
final class Rules {

    private Rules() {
    }

    /** @return the rule as strategy-service wants it. @throws IllegalArgumentException with what to change */
    static Map<String, Object> of(String type, double first, double second) {
        String t = type == null ? "" : type.strip().toUpperCase();
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("type", t);
        switch (t) {
            case "CROSSOVER" -> {
                int fast = bars("first (the short average)", first, 1);
                int slow = bars("second (the long average)", second, 2);
                if (fast >= slow) throw new IllegalArgumentException("the short average (first) must be shorter than the long one (second)");
                rule.put("fast", fast);
                rule.put("slow", slow);
            }
            case "DIP" -> {
                rule.put("average", bars("first (the average)", first, 2));
                if (!(second >= 0.1 && second <= 50)) throw new IllegalArgumentException("second (the dip) must be a percent between 0.1 and 50");
                rule.put("percent", Math.round(second * 10) / 10.0);
            }
            case "BREAKOUT" -> {
                rule.put("high", bars("first (bars for buying)", first, 1));
                rule.put("low", bars("second (bars for selling)", second, 1));
            }
            default -> throw new IllegalArgumentException("type must be CROSSOVER, DIP or BREAKOUT");
        }
        return rule;
    }

    /** "Crossover 10 / 50" */
    static String name(Map<String, Object> rule) {
        return switch ((String) rule.get("type")) {
            case "CROSSOVER" -> "Crossover " + rule.get("fast") + " / " + rule.get("slow");
            case "DIP" -> "Dip " + rule.get("percent") + "% below the " + rule.get("average") + "-bar average";
            default -> "Breakout " + rule.get("high") + " / " + rule.get("low");
        };
    }

    private static int bars(String what, double n, int min) {
        if (!(n >= min && n <= 200) || n != Math.rint(n)) throw new IllegalArgumentException(what + " must be a whole number of bars between " + min + " and 200");
        return (int) n;
    }
}
