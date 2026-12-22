package com.stocks.ledger.api;

import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;
import com.stocks.ledger.domain.Hold;
import com.stocks.ledger.domain.LedgerService;
import com.stocks.ledger.domain.LedgerService.Balance;
import com.stocks.ledger.domain.Reconciliation;
import com.stocks.ledger.domain.ShortPosition;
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
import java.util.Map;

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

    /**
     * @param purpose        missing = NORMAL, for callers that don't know about borrowed shares
     * @param holdPricePaise BUY or SHORT: the highest price it could trade at. What that means for the trader (pay it all,
     *                       or only a deposit) is decided here: the ledger owns the rules about money.
     */
    public record HoldRequest(@Positive long orderId, @NotBlank String owner, @NotBlank String symbol,
                              @NotNull Side side, Purpose purpose, @Positive long quantity, @PositiveOrZero long holdPricePaise) {
    }

    /** 201 = reserved now. 200 = was already reserved (safe retry). 422 = the trader can't do this. */
    @PostMapping("/holds")
    public ResponseEntity<Void> placeHold(@Valid @RequestBody HoldRequest r) {
        Purpose purpose = r.purpose() == null ? Purpose.NORMAL : r.purpose();
        long perShare = switch (purpose) {
            case NORMAL -> r.side() == Side.BUY ? r.holdPricePaise() : 0;
            case SHORT -> ShortPosition.depositPerShare(r.holdPricePaise());
            case COVER -> 0;
        };
        if (perShare <= 0 && (purpose == Purpose.SHORT || purpose == Purpose.NORMAL && r.side() == Side.BUY)) {
            throw new IllegalArgumentException("this hold needs a positive hold price");
        }
        boolean created = ledger.placeHold(new Hold(r.orderId(), r.owner(), r.symbol(), r.side(), purpose, perShare,
                r.quantity(), r.quantity()));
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

    /** What an order has bought or sold so far. All zero for an unknown one: "not booked yet" is the normal reason. */
    @GetMapping("/accounts/{owner}/orders/{orderId}/filled")
    public LedgerService.Filled filled(@PathVariable String owner, @PathVariable long orderId) {
        return ledger.filled(owner, orderId);
    }

    /** @param gives what the trader gives, {@code gets} what they get for it. Amounts in paise or pieces */
    public record Exchange(@NotBlank String reference, @NotBlank String owner, @NotBlank String gives, @Positive long givesAmount,
                           @NotBlank String gets, @Positive long getsAmount) {
    }

    /** 201 = done now. 200 = was done before (safe retry). 422 = the trader doesn't have that much. */
    @PostMapping("/exchanges")
    public ResponseEntity<Void> exchange(@Valid @RequestBody Exchange e) {
        boolean created = ledger.exchange(e.reference(), e.owner(), e.gives(), e.givesAmount(), e.gets(), e.getsAmount());
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).build();
    }

    public record Redemption(@NotBlank String asset, @PositiveOrZero long paisePerPiece) {
    }

    /** Pays out everybody who holds this asset. Calling it again finds nobody. */
    @PostMapping("/redemptions")
    public Map<String, Integer> redeem(@Valid @RequestBody Redemption r) {
        return Map.of("holders", ledger.redeem(r.asset(), r.paisePerPiece()));
    }

    @GetMapping("/reconciliation")
    public Reconciliation.Report reconcile() {
        return reconciliation.run();
    }
}
