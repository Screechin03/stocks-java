package com.stocks.gateway;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TokenBucketTest {

    private static final long SECOND = 1_000_000_000L;

    @Test
    void allowsABurstThenTheSteadyRate() {
        TokenBucket bucket = new TokenBucket(3, 2, 0);
        for (int i = 0; i < 3; i++) assertEquals(0, bucket.tryTake(0));
        assertEquals(1, bucket.tryTake(0), "empty");

        assertEquals(0, bucket.tryTake(SECOND / 2), "2 per second = one token every half second");
        assertEquals(1, bucket.tryTake(SECOND / 2));
    }

    @Test
    void neverHoldsMoreThanTheBurst() {
        TokenBucket bucket = new TokenBucket(2, 10, 0);
        long muchLater = 3600 * SECOND;
        assertEquals(0, bucket.tryTake(muchLater));
        assertEquals(0, bucket.tryTake(muchLater));
        assertEquals(1, bucket.tryTake(muchLater), "an hour of silence doesn't save up an hour of requests");
    }

    @Test
    void saysHowLongToWait() {
        TokenBucket bucket = new TokenBucket(1, 0.2, 0);
        bucket.tryTake(0);
        assertEquals(5, bucket.tryTake(0));
    }
}
