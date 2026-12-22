package com.stocks.options.api;

import com.stocks.options.deals.Desk;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;

/** Problem details (RFC 9457), like every service. `detail` is written for people. */
@RestControllerAdvice
class ApiExceptionHandler {

    @ExceptionHandler(Desk.Bad.class)
    ProblemDetail bad(Desk.Bad e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, OptionsController.capital(e.getMessage()) + ".");
    }

    /** 409 Conflict, with the new price, so the screen can show it and ask again. */
    @ExceptionHandler(Desk.Moved.class)
    ProblemDetail moved(Desk.Moved e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, OptionsController.capital(e.getMessage()) + ".");
        problem.setProperty("quote", e.quote());
        return problem;
    }

    @ExceptionHandler(Desk.NoPrice.class)
    ProblemDetail noPrice(Desk.NoPrice e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, OptionsController.capital(e.getMessage()) + ".");
    }

    /** Economy settings out of range. */
    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail outOfRange(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, OptionsController.capital(e.getMessage()) + ".");
    }

    @ExceptionHandler(RestClientException.class)
    ProblemDetail otherServiceDown(RestClientException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Part of the exchange doesn't answer. Try again in a moment.");
    }
}
