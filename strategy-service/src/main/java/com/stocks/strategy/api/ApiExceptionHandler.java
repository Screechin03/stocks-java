package com.stocks.strategy.api;

import com.stocks.strategy.Rule.BadRule;
import com.stocks.strategy.past.PastPrices.NoPrices;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;

@RestControllerAdvice
class ApiExceptionHandler {

    @ExceptionHandler(BadRule.class)
    ProblemDetail badRule(BadRule e) {
        String m = e.getMessage();
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, Character.toUpperCase(m.charAt(0)) + m.substring(1));
    }

    @ExceptionHandler(NoPrices.class)
    ProblemDetail noPrices(NoPrices e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler(RestClientException.class)
    ProblemDetail otherServiceDown(RestClientException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Part of the exchange doesn't answer. Try again in a moment.");
    }
}
