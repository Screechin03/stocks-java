package com.stocks.ledger.api;

import com.stocks.ledger.domain.Hold;
import com.stocks.ledger.domain.LedgerService;
import com.stocks.ledger.domain.PastBalances;
import com.stocks.ledger.domain.Portfolio;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * The trader-facing part of the ledger. Notice there is no {owner} in these URLs: the owner is ALWAYS the subject
 * of the verified token. An endpoint like /accounts/{owner} would need a check that you only ask for yourself, and
 * forgetting that check is the most common API vulnerability there is (IDOR / broken object level authorization).
 */
@RestController
@RequestMapping("/api/me")
public class MeController {

    private final LedgerService ledger;
    private final Portfolio portfolio;
    private final PastBalances past;
    private final long welcomeCash;

    public MeController(LedgerService ledger, Portfolio portfolio, PastBalances past,
                        @Value("${ledger.welcome-cash-paise}") long welcomeCash) {
        this.ledger = ledger;
        this.portfolio = portfolio;
        this.past = past;
        this.welcomeCash = welcomeCash;
    }

    @GetMapping("/portfolio")
    public Portfolio.View portfolio(@AuthenticationPrincipal Jwt jwt) {
        return portfolio.of(jwt.getSubject());
    }

    /** What you owned at {@code frames} moments, evenly spread over that time. */
    @GetMapping("/past")
    public List<PastBalances.Moment> past(@AuthenticationPrincipal Jwt jwt, @RequestParam Instant from,
                                          @RequestParam Instant to, @RequestParam(defaultValue = "1") int frames) {
        if (from.isAfter(to) || frames < 1 || frames > 120) {
            throw new IllegalArgumentException("from must not be after to, and frames must be between 1 and 120");
        }
        return past.of(jwt.getSubject(), from, to, frames);
    }

    /** Practice money. The reference is per trader, so calling this 100 times still credits it once. */
    @PostMapping("/welcome")
    public Portfolio.View welcome(@AuthenticationPrincipal Jwt jwt) {
        ledger.deposit(jwt.getSubject(), Hold.CASH, welcomeCash, "welcome:" + jwt.getSubject());
        return portfolio.of(jwt.getSubject());
    }
}
