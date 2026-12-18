package com.stocks.gateway;

/**
 * The classic rate-limiting algorithm. A bucket holds up to `burst` tokens and refills at a steady rate; each request
 * takes one, and an empty bucket means "no". Short bursts are fine, a sustained flood is not.
 *
 * (A fixed window, "100 per minute", lets through 200 in two seconds around the minute boundary. This doesn't.)
 */
final class TokenBucket {

    private final double burst;
    private final double perNano;
    private double tokens;
    private long refilledAt;

    TokenBucket(double burst, double perSecond, long now) {
        this.burst = burst;
        this.perNano = perSecond / 1e9;
        this.tokens = burst;
        this.refilledAt = now;
    }

    /** @return 0 if allowed, otherwise how many seconds until the next token */
    synchronized long tryTake(long now) {
        // No background refill thread: we calculate what would have dripped in since last time.
        tokens = Math.min(burst, tokens + (now - refilledAt) * perNano);
        refilledAt = now;
        if (tokens >= 1) {
            tokens -= 1;
            return 0;
        }
        return (long) Math.max(1, Math.ceil((1 - tokens) / perNano / 1e9));
    }
}
