package com.luxeretail.inventory.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import software.amazon.awssdk.core.exception.SdkException;

@RestControllerAdvice
public class InventoryExceptionHandler {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(InventoryExceptionHandler.class);

    @ExceptionHandler(SdkException.class)
    public ProblemDetail storageUnavailable(SdkException failure) {
        log.warn("Inventory persistence unavailable: {}", failure.getClass().getSimpleName());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Inventory storage is temporarily unavailable; retry with the same idempotency key");
    }
}
