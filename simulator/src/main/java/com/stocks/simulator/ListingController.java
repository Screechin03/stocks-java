package com.stocks.simulator;

import com.stocks.simulator.Listings.NotPossible;
import com.stocks.simulator.Listings.Status;
import com.stocks.simulator.PriceSource.SourceUnavailable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Real indices and shares, to practise with. Prices in paise. */
@RestController
@RequestMapping("/api/listings")
class ListingController {

    private final Listings listings;

    ListingController(Listings listings) {
        this.listings = listings;
    }

    record NewListing(String link) {
    }

    @GetMapping
    List<Status> all() {
        return listings.all();
    }

    @PostMapping
    Status add(@RequestBody NewListing listing) {
        if (listing.link() == null || listing.link().isBlank() || listing.link().length() > 500) {
            throw new NotPossible("Paste a link first.");
        }
        return listings.add(listing.link());
    }

    @ExceptionHandler(NotPossible.class)
    ProblemDetail notPossible(NotPossible e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(SourceUnavailable.class)
    ProblemDetail sourceDown(SourceUnavailable e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "The price source doesn't answer right now. Try again in a minute.");
    }
}
