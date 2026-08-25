package com.rikkeipay.config;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.semconv.ServiceAttributes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * OpenTelemetry Configuration for Langfuse OTLP Ingestion.
 * Implements non-blocking BatchSpanProcessor with defensive drop-on-queue-full mechanism
 * to ensure Core Banking application threads are never blocked.
 */
@Configuration
public class OpenTelemetryConfig {

    private static final Logger log = LoggerFactory.getLogger(OpenTelemetryConfig.class);

    @Value("${management.otlp.tracing.endpoint:http://localhost:3000/api/public/otel/v1/traces}")
    private String otlpEndpoint;

    @Value("${management.otlp.tracing.headers.Authorization:Basic cGstbGYtMTIzNDU2Nzg5MGFiY2RlZjA5ODc2NTQzMjE6c2stbGYtMDk4NzY1NDMyMWZlZGNiYTEyMzQ1Njc4OTA=}")
    private String authorizationHeader;

    @Value("${opentelemetry.batch-processor.max-queue-size:2048}")
    private int maxQueueSize;

    @Value("${opentelemetry.batch-processor.schedule-delay:5000ms}")
    private Duration scheduleDelay;

    @Value("${opentelemetry.batch-processor.max-export-batch-size:512}")
    private int maxExportBatchSize;

    @Value("${opentelemetry.batch-processor.export-timeout:30000ms}")
    private Duration exportTimeout;

    @Bean
    public OpenTelemetry openTelemetry() {
        log.info("Configuring Resilient OpenTelemetry Pipeline connecting to OTLP Endpoint: [{}]", otlpEndpoint);
        log.info("BatchSpanProcessor Settings -> maxQueueSize: {}, scheduleDelay: {}, maxExportBatchSize: {}, exportTimeout: {}",
                maxQueueSize, scheduleDelay, maxExportBatchSize, exportTimeout);

        // 1. Configure OTLP HTTP Span Exporter
        OtlpHttpSpanExporter spanExporter = OtlpHttpSpanExporter.builder()
                .setEndpoint(otlpEndpoint)
                .addHeader("Authorization", authorizationHeader)
                .setTimeout(exportTimeout)
                .build();

        // 2. Configure Non-blocking BatchSpanProcessor (Defense Against Queue Overflow)
        BatchSpanProcessor batchSpanProcessor = BatchSpanProcessor.builder(spanExporter)
                .setMaxQueueSize(maxQueueSize)
                .setScheduleDelay(scheduleDelay)
                .setMaxExportBatchSize(maxExportBatchSize)
                .setExporterTimeout(exportTimeout)
                .build();

        // 3. Define Service Resource Attributes
        Resource serviceResource = Resource.getDefault().merge(
                Resource.create(Attributes.of(
                        ServiceAttributes.SERVICE_NAME, "rikkeipay-assistant-service",
                        ServiceAttributes.SERVICE_VERSION, "1.0.0-PROD"
                ))
        );

        // 4. Build SdkTracerProvider
        SdkTracerProvider tracerProvider = SdkTracerProvider.builder()
                .addSpanProcessor(batchSpanProcessor)
                .setResource(serviceResource)
                .build();

        // 5. Register OpenTelemetrySdk instance
        OpenTelemetry openTelemetry = OpenTelemetrySdk.builder()
                .setTracerProvider(tracerProvider)
                .build();

        log.info("OpenTelemetry SDK initialized successfully with Non-blocking Resilience Policy.");
        return openTelemetry;
    }

    @Bean
    public Tracer tracer(OpenTelemetry openTelemetry) {
        return openTelemetry.getTracer("com.rikkeipay.banking.tracer", "1.0.0");
    }
}
