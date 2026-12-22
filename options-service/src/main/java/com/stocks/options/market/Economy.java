package com.stocks.options.market;

import org.springframework.stereotype.Component;

/**
 * The conditions every option is priced in, as a player has set them. Shared by everyone who plays, like the market.
 * One field that is swapped as a whole: a reader always sees a rate and a fear that were set together.
 */
@Component
public class Economy {

    /**
     * @param rate what money earns without risk, per year: 0.065 = 6.5%. Higher makes calls dearer and puts cheaper,
     *             because buying later instead of now leaves your money in the bank longer.
     * @param fear how nervous the market is, as a multiple of the usual volatility: 0.5 to 3. Every option costs more
     *             when people expect big moves. Real markets publish this as a "fear index" (VIX, India VIX).
     */
    public record Conditions(double rate, double fear) {
        public static final Conditions NORMAL = new Conditions(0.065, 1);

        public Conditions {
            if (!(rate >= 0 && rate <= 0.2)) throw new IllegalArgumentException("the rate must be between 0% and 20%");
            if (!(fear >= 0.5 && fear <= 3)) throw new IllegalArgumentException("fear must be between 0.5 and 3 times the usual");
        }
    }

    private volatile Conditions now = Conditions.NORMAL;

    public Conditions now() {
        return now;
    }

    public Conditions set(Conditions conditions) {
        now = conditions;
        return conditions;
    }
}
