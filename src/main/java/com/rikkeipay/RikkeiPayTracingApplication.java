package com.rikkeipay;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * RikkeiPay Assistant - Resilient Distributed Tracing Application.
 * Entry point for banking AI tracing and OTel telemetry pipeline.
 */
@SpringBootApplication
public class RikkeiPayTracingApplication {

    public static void main(String[] args) {
        SpringApplication.run(RikkeiPayTracingApplication.class, args);
    }
}
