package com.rikkeipay.controller;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * Controller providing banking transaction endpoints with distributed tracing.
 */
@RestController
@RequestMapping("/api/v1/transactions")
public class BankingTransactionController {

    private static final Logger log = LoggerFactory.getLogger(BankingTransactionController.class);
    private final Tracer tracer;

    public BankingTransactionController(Tracer tracer) {
        this.tracer = tracer;
    }

    @PostMapping("/transfer")
    public ResponseEntity<Map<String, Object>> processTransfer(@RequestBody Map<String, Object> request) {
        String sender = (String) request.getOrDefault("sender", "guest_user");
        String toAccount = (String) request.getOrDefault("toAccount", "1903999999");
        double amount = Double.parseDouble(request.getOrDefault("amount", "0").toString());

        // 1. Create Root Span for Banking Transaction
        Span span = tracer.spanBuilder("banking.process_transfer")
                .setAttribute("banking.sender", sender)
                .setAttribute("banking.to_account", toAccount)
                .setAttribute("banking.amount", amount)
                .setAttribute("banking.currency", "VND")
                .startSpan();

        try (Scope scope = span.makeCurrent()) {
            log.info("Processing transfer transaction for user: {}, amount: {}", sender, amount);

            if (amount <= 0) {
                span.setStatus(StatusCode.ERROR, "Invalid transfer amount");
                return ResponseEntity.badRequest().body(Map.of(
                        "status", "FAILED",
                        "message", "Số tiền chuyển phải lớn hơn 0"
                ));
            }

            // Simulate business process
            String txnId = "TXN-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            span.setAttribute("banking.transaction_id", txnId);
            span.setStatus(StatusCode.OK);

            return ResponseEntity.ok(Map.of(
                    "status", "SUCCESS",
                    "transaction_id", txnId,
                    "message", "Giao dịch chuyển tiền hoàn tất"
            ));

        } catch (Exception e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of(
                    "status", "ERROR",
                    "message", e.getMessage()
            ));
        } finally {
            // Span is ended and dispatched to BatchSpanProcessor asynchronously (non-blocking)
            span.end();
        }
    }

    @GetMapping("/health-check")
    public ResponseEntity<Map<String, String>> healthCheck() {
        return ResponseEntity.ok(Map.of(
                "status", "UP",
                "service", "rikkeipay-assistant-tracing-service",
                "tracing", "OTel-BatchProcessor-Active"
        ));
    }
}
