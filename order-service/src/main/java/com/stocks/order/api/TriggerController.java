package com.stocks.order.api;

import com.stocks.contracts.Purpose;
import com.stocks.contracts.Side;
import com.stocks.order.domain.Money;
import com.stocks.order.domain.Trigger;
import com.stocks.order.service.TriggerService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Stop-loss and target orders. Prices in rupees, like in /api/orders. */
@RestController
@RequestMapping("/api/triggers")
public class TriggerController {

    private final TriggerService triggers;

    public TriggerController(TriggerService triggers) {
        this.triggers = triggers;
    }

    public record NewTrigger(@NotBlank @Size(max = 20) String symbol, @NotNull Side side, Purpose purpose, @Positive long quantity,
                             BigDecimal lower, BigDecimal upper) {
    }

    public record ChangedTrigger(@Positive long quantity, BigDecimal lower, BigDecimal upper) {
    }

    public record TriggerResponse(long id, String symbol, Side side, Purpose purpose, boolean forced, long quantity, BigDecimal lower, BigDecimal upper,
                                  Trigger.Status status, BigDecimal firedPrice, Long orderId, String reason,
                                  Instant createdAt, Instant updatedAt) {

        static TriggerResponse from(Trigger t) {
            return new TriggerResponse(t.id(), t.symbol(), t.side(), t.purpose(), t.forced(), t.quantity(), rupees(t.lowerPaise()),
                    rupees(t.upperPaise()), t.status(), rupees(t.firedPaise()), t.orderId(), t.reason(), t.createdAt(),
                    t.updatedAt());
        }

        private static BigDecimal rupees(Long paise) {
            return paise == null ? null : Money.toRupees(paise);
        }
    }

    @GetMapping
    public List<TriggerResponse> mine(@AuthenticationPrincipal Jwt jwt) {
        return triggers.of(jwt.getSubject()).stream().map(TriggerResponse::from).toList();
    }

    /** 201, not 202 as for orders: the trigger itself exists from now on, there is nothing left to wait for. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TriggerResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NewTrigger t) {
        return TriggerResponse.from(triggers.create(jwt.getSubject(), t.symbol(), t.side(),
                t.purpose() == null ? Purpose.NORMAL : t.purpose(), t.quantity(), t.lower(), t.upper()));
    }

    /** PUT = "make it look like this". Sending it twice is harmless. */
    @PutMapping("/{id}")
    public TriggerResponse change(@AuthenticationPrincipal Jwt jwt, @PathVariable long id, @Valid @RequestBody ChangedTrigger t) {
        return TriggerResponse.from(triggers.change(jwt.getSubject(), id, t.quantity(), t.lower(), t.upper()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        triggers.cancel(jwt.getSubject(), id);
    }
}
