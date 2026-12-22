package com.stocks.ledger.api;

import com.stocks.ledger.domain.LedgerExceptions.HoldVoidedException;
import com.stocks.ledger.domain.LedgerExceptions.InsufficientFundsException;
import com.stocks.ledger.domain.LedgerExceptions.LedgerInvariantException;
import com.stocks.ledger.domain.LedgerExceptions.MissingHoldException;
import com.stocks.ledger.domain.LedgerExceptions.ShortNotPossibleException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    /** 422: the request is valid, but the business says no. order-service turns this into "insufficient funds". */
    @ExceptionHandler(InsufficientFundsException.class)
    ProblemDetail insufficient(InsufficientFundsException e) {
        return problem(HttpStatusCode.valueOf(422), "Insufficient funds", e.getMessage());
    }

    @ExceptionHandler(ShortNotPossibleException.class)
    ProblemDetail notPossible(ShortNotPossibleException e) {
        ProblemDetail pd = problem(HttpStatusCode.valueOf(422), "Not possible", e.getMessage());
        pd.setProperty("code", e.code()); // for programs. The text is for people, and may change
        return pd;
    }

    @ExceptionHandler(MissingHoldException.class)
    ProblemDetail missing(MissingHoldException e) {
        return problem(HttpStatus.NOT_FOUND, "Hold not found", e.getMessage());
    }

    @ExceptionHandler(HoldVoidedException.class)
    ProblemDetail voided(HoldVoidedException e) {
        return problem(HttpStatus.CONFLICT, "Hold voided", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
    }

    @ExceptionHandler(LedgerInvariantException.class)
    ProblemDetail invariant(LedgerInvariantException e) {
        return problem(HttpStatus.CONFLICT, "Ledger invariant violated", e.getMessage());
    }

    private static ProblemDetail problem(HttpStatusCode status, String title, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        return pd;
    }
}
