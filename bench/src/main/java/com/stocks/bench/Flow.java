package com.stocks.bench;

import com.stocks.contracts.OrderCommand;
import com.stocks.contracts.OrderCommand.CancelOrder;
import com.stocks.contracts.OrderCommand.NewOrder;
import com.stocks.contracts.OrderType;
import com.stocks.contracts.Side;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * An endless, repeatable stream of commands that looks like a real market: most orders rest near the price, some take
 * what is there, and many are cancelled. The book stays about the same size, so the millionth order costs the same as
 * the first. Same seed, same stream: two versions of the engine get exactly the same work.
 */
final class Flow {

    private static final int RESTING = 2_000;

    private final SplittableRandom random = new SplittableRandom(42);
    private final ArrayDeque<Long> resting = new ArrayDeque<>();
    private final String symbol;
    private long nextId = 1;

    Flow(String symbol) {
        this.symbol = symbol;
    }

    OrderCommand next() {
        if (resting.size() > RESTING) {
            return new CancelOrder(resting.pollFirst(), symbol); // often filled already: then the engine has to say so
        }
        long id = nextId++;
        Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
        long quantity = random.nextInt(1, 50);
        if (random.nextInt(100) < 20) {
            return new NewOrder(id, symbol, side, OrderType.MARKET, 0, quantity);
        }
        long away = random.nextInt(0, 60) * 5L;
        resting.addLast(id);
        return new NewOrder(id, symbol, side, OrderType.LIMIT, side == Side.BUY ? 250_000 - away : 250_005 + away, quantity);
    }

    List<OrderCommand> take(int n) {
        List<OrderCommand> result = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            result.add(next());
        }
        return result;
    }
}
