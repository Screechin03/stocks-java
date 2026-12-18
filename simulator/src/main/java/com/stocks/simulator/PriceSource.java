package com.stocks.simulator;

import java.util.Optional;

/** Where real prices come from. An interface, because free sources come and go: a new one is one new class. */
interface PriceSource {

    /** @return empty if the source doesn't know this ticker. @throws SourceUnavailable if it can't tell right now */
    Optional<Reference> look(String ticker);

    class SourceUnavailable extends RuntimeException {
        SourceUnavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Known, but not something that can be traded here. The message is for the user. */
    class Unsuitable extends RuntimeException {
        Unsuitable(String message) {
            super(message);
        }
    }
}
