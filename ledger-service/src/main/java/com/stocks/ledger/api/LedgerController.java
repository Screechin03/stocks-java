package com.stocks.ledger.api;

import com.stocks.contracts.Side;
import com.stocks.ledger.domain.Hold;
import com.stocks.ledger.domain.LedgerService;
import com.stocks.ledger.domain.LedgerService.Balance;
import com.stocks.ledger.domain.Reconciliation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Internal API, called by order-service (holds) and by operators (deposits, reconciliation).
 * Not exposed to traders: the gateway only routes /api/me/** here (see MeController).
 * All amounts are in the smallest unit: paise for INR, shares for stocks.
 */
@RestController
@RequestMapping("/api")
public class LedgerController {

    private final LedgerService ledger;
    private final Reconciliation reconciliation;

    public LedgerController(LedgerService ledger, Reconciliation reconciliation) {
        this.ledger = ledger;
        this.reconciliation = reconciliation;
    }

    public record HoldRequest(@Positive long orderId, @NotBlank String owner, @NotBlank String symbol,
                              @NotNull Side side, @Positive long quantity, @PositiveOrZero long holdPricePaise) {
    }

    /** 201 = reserved now. 200 = was already reserved (safe retry). 422 = insufficient funds. */
    @PostMapping("/holds")
    public ResponseEntity<Void> placeHold(@Valid @RequestBody HoldRequest r) {
        if (r.side() == Side.BUY && r.holdPricePaise() <= 0) {
            throw new IllegalArgumentException("a buy hold needs a positive hold price");
        }
        boolean created = ledger.placeHold(new Hold(r.orderId(), r.owner(), r.symbol(), r.side(),
                r.side() == Side.BUY ? r.holdPricePaise() : 0, r.quantity(), r.quantity()));
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).build();
    }

    /** Compensation from order-service: "this order never made it". Safe even if the hold arrives later. */
    @DeleteMapping("/holds/{orderId}")
    public ResponseEntity<Void> releaseHold(@PathVariable long orderId) {
        ledger.releaseAll(orderId);
        return ResponseEntity.noContent().build();
    }

    /** @param reference caller-chosen idempotency key: sending the same deposit twice credits it once */
    public record DepositRequest(@NotBlank String asset, @Positive long amount, @NotBlank String reference) {
    }

    @PostMapping("/accounts/{owner}/deposits")
    public ResponseEntity<List<Balance>> deposit(@PathVariable String owner, @Valid @RequestBody DepositRequest r) {
        boolean created = ledger.deposit(owner, r.asset(), r.amount(), r.reference());
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).body(ledger.balances(owner));
    }

    @GetMapping("/accounts/{owner}")
    public List<Balance> balances(@PathVariable String owner) {
        return ledger.balances(owner);
    }

    @GetMapping("/reconciliation")
    public Reconciliation.Report reconcile() {
        return reconciliation.run();
    }
}
