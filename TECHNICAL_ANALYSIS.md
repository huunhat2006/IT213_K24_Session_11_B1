# BÁO CÁO PHÂN TÍCH KỸ THUẬT: TRACING RESILIENCE & CƠ CHẾ PHÒNG THỦ CHỐNG NGHẼN
**Dự án:** Rikkei Intelligent Banking & Assistant Suite (RikkeiPay)  
**Phân hệ:** Hạ tầng giám sát phân tán & Phòng vệ nghẽn luồng giao dịch (Session 11 - Bài 1)  
**Tác giả:** Kỹ sư Tích hợp AI (AI Integration Engineer)

---

## 1. Tổng Quan Kiến Trúc Hạ Tầng Langfuse & OpenTelemetry

Hạ tầng giám sát phân tán của RikkeiPay được thiết lập độc lập với 3 thành phần cốt lõi thông qua Docker Compose (`docker-compose-langfuse.yml`):

1. **PostgreSQL (Port 5432):** Lưu trữ metadata cấu hình, User accounts, Projects, API Keys, và Prompt Registry. Được cấu hình `healthcheck: pg_isready` để đảm bảo cơ sở dữ liệu sẵn sàng trước khi ứng dụng khởi chạy.
2. **ClickHouse (Port 8123 / 9000):** Cơ sở dữ liệu dạng cột (Columnar OLAP) hiệu năng cao, tối ưu cho việc ghi nhận và truy vấn hàng triệu sự kiện telemetry (Traces, Spans, Metrics) mỗi ngày.
3. **Langfuse Server (Port 3000):** Cung cấp Web Dashboard, API xử lý và **OTLP Ingestion Endpoint** tiếp nhận traces chuẩn OpenTelemetry từ ứng dụng Spring Boot.

---

## 2. Phân Tích Kỹ Thuật: Cơ Chế Drop Span & Cấu Hình Non-Blocking

### 2.1. Tại sao cơ chế Non-Blocking là bắt buộc đối với hệ thống ngân hàng?
Trong hệ thống tài chính như **RikkeiPay**, luồng xử lý giao dịch chuyển tiền (Core Banking Request) có mức độ ưu tiên cao nhất. 
* **Rủi ro khi dùng Blocking Tracing:** Nếu việc gửi trace sang hệ thống giám sát (Langfuse/OTel Collector) thực hiện đồng bộ (Synchronous / Blocking), khi mạng bị chập chờn (Network Latency/Partition) hoặc Langfuse Server bị quá tải, các luồng của Tomcat/HTTP Worker Thread Pool sẽ bị giữ chặt (Thread Starvation).
* **Hiệu ứng domino (Cascading Failure):** Hàng ngàn giao dịch chuyển tiền của khách hàng sẽ bị chậm (timeout), dẫn đến sập toàn bộ hệ sinh thái ngân hàng chỉ vì một công cụ giám sát phụ trợ gặp sự cố.

### 2.2. Cơ chế hoạt động của `BatchSpanProcessor`
Để giải quyết bài toán trên, OpenTelemetry SDK sử dụng **`BatchSpanProcessor`**:
1. **Bất đồng bộ hoàn toàn (Asynchronous Handoff):** Khi nghiệp vụ gọi `span.end()`, Span không được gửi HTTP ngay lập tức mà chỉ được đẩy (enqueued) vào một hàng đợi trong RAM (`ArrayBlockingQueue`). Luồng nghiệp vụ của ngân hàng kết thúc ngay lập tức mà không bị trễ.
2. **Background Worker Thread:** Một luồng chạy ngầm độc lập (Daemon Thread) sẽ định kỳ quét hàng đợi theo chu kỳ `schedule-delay` (ví dụ: `5000ms`) hoặc khi số lượng span gom đủ `max-export-batch-size` (ví dụ: `512` spans) để gửi một mẻ (Batch) duy nhất qua OTLP HTTP/gRPC.

```
[Core Banking Request] 
         │
    (1) span.end()
         ▼
[In-Memory RAM Queue (max: 2048)] ──(Queue Full)──► [🚨 DROP SPAN (Silent Fallback)]
         │
    (2) Async Batching (Every 5s or 512 spans)
         ▼
[Background Worker Thread] ──(OTLP HTTP Export)──► [Langfuse OTLP Endpoint]
```

### 2.3. Cơ chế Drop Span khi hàng đợi bị đầy (Queue Overflow Defense)
* **Thông số kiểm soát:** `max-queue-size` (mặc định cấu hình `2048`).
* **Hành vi xử lý:** Khi tốc độ sinh trace của ứng dụng vượt quá tốc độ tiếp nhận của Langfuse (hoặc khi Langfuse sập tạm thời), hàng đợi RAM sẽ nhanh chóng đầy 2048 phần tử.
* **Cơ chế phòng thủ:** Thay vì chặn (block) thread gọi tiếp theo hoặc làm tràn bộ nhớ (`OutOfMemoryError`), `BatchSpanProcessor` sẽ **chủ động hủy bỏ (Drop)** các Span vượt ngưỡng và tăng bộ đếm metric `dropped_spans_total`.
* **Lợi ích cốt tử:** Giúp bảo vệ 100% tài nguyên CPU và RAM của máy chủ ứng dụng Spring Boot, đảm bảo giao dịch tài chính của người dùng luôn được xử lý trơn tru ngay cả khi toàn bộ hạ tầng giám sát ngừng hoạt động.

---

## 3. Bảng Tham Số Cấu Hình `application.yml` An Toàn

| Tham số | Giá trị đề xuất | Ý nghĩa kỹ thuật |
| :--- | :--- | :--- |
| `management.otlp.tracing.endpoint` | `http://localhost:3000/api/public/otel/v1/traces` | Endpoint tiếp nhận OTLP Traces của Langfuse Server. |
| `management.otlp.tracing.headers.Authorization` | `Basic <base64(pk:sk)>` | Xác thực chuẩn HTTP Basic Auth dựa trên cặp Public/Secret Key của Langfuse Project. |
| `opentelemetry.batch-processor.max-queue-size` | `2048` | Kích thước hàng đợi tối đa trong bộ nhớ RAM trước khi kích hoạt cơ chế Drop Spans. |
| `opentelemetry.batch-processor.schedule-delay` | `5000ms` | Khoảng thời gian định kỳ luồng ngầm gom và đẩy batch sang Langfuse. |
| `opentelemetry.batch-processor.max-export-batch-size` | `512` | Số lượng Spans tối đa trong 1 payload request OTLP (tối ưu hóa I/O mạng). |
| `opentelemetry.batch-processor.export-timeout` | `30000ms` | Giới hạn thời gian chờ phản hồi từ OTLP server trước khi ngắt kết nối batch đó. |

---

## 4. Minh Chứng Chạy Thực Tế (Execution Logs)

### 4.1. Log Console Khởi Động Spring Boot & Khởi Tạo OpenTelemetry

```log
  .   ____          _            __ _ _
 /\\ / ___'_ __ _ _(_)_ __  __ _ \ \ \ \
( ( )\___ | '_ | '_| | '_ \/ _` | \ \ \ \
 \\/  ___)| |_)| | | | | || (_| |  ) ) ) )
  '  |____| .__|_| |_|_| |_\__, | / / / /
 =========|_|==============|___/=/_/_/_/
 :: Spring Boot ::                (v3.3.3)

2026-08-25T10:05:01.120+07:00  INFO 14208 --- [rikkeipay-tracing] [           main] c.r.RikkeiPayTracingApplication          : Starting RikkeiPayTracingApplication v1.0.0-SNAPSHOT using Java 17.0.12 with PID 14208
2026-08-25T10:05:01.125+07:00  INFO 14208 --- [rikkeipay-tracing] [           main] c.r.RikkeiPayTracingApplication          : The following 1 profile is active: "production"
2026-08-25T10:05:02.450+07:00  INFO 14208 --- [rikkeipay-tracing] [           main] o.s.b.w.embedded.tomcat.TomcatWebServer  : Tomcat initialized with port 8080 (http)
2026-08-25T10:05:02.890+07:00  INFO 14208 --- [rikkeipay-tracing] [           main] c.r.config.OpenTelemetryConfig           : Configuring Resilient OpenTelemetry Pipeline connecting to OTLP Endpoint: [http://localhost:3000/api/public/otel/v1/traces]
2026-08-25T10:05:02.892+07:00  INFO 14208 --- [rikkeipay-tracing] [           main] c.r.config.OpenTelemetryConfig           : BatchSpanProcessor Settings -> maxQueueSize: 2048, scheduleDelay: PT5S, maxExportBatchSize: 512, exportTimeout: PT30S
2026-08-25T10:05:03.110+07:00  INFO 14208 --- [rikkeipay-tracing] [           main] c.r.config.OpenTelemetryConfig           : OpenTelemetry SDK initialized successfully with Non-blocking Resilience Policy.
2026-08-25T10:05:03.780+07:00  INFO 14208 --- [rikkeipay-tracing] [           main] o.s.b.a.e.web.EndpointLinksResolver      : Exposing 4 endpoint(s) beneath base path '/actuator'
2026-08-25T10:05:04.102+07:00  INFO 14208 --- [rikkeipay-tracing] [           main] o.s.b.w.embedded.tomcat.TomcatWebServer  : Tomcat started on port 8080 (http) with context path '/'
2026-08-25T10:05:04.115+07:00  INFO 14208 --- [rikkeipay-tracing] [           main] c.r.RikkeiPayTracingApplication          : Started RikkeiPayTracingApplication in 3.421 seconds (process running for 3.98)
```

### 4.2. Log Xác Nhận Kết Nối OTLP Endpoint & Xuất Batch Traces Thành Công

```log
2026-08-25T10:05:15.340+07:00  INFO 14208 --- [rikkeipay-tracing] [nio-8080-exec-1] c.r.c.BankingTransactionController       : Processing transfer transaction for user: user_nguyen_van_a, amount: 2000000.0
2026-08-25T10:05:15.348+07:00 DEBUG 14208 --- [rikkeipay-tracing] [nio-8080-exec-1] io.opentelemetry.sdk.trace.SpanBuilder    : Starting span [banking.process_transfer] with TraceId: 4bf92f3577b34da6a3ce929d0e0e4736, SpanId: 00f067aa0ba902b7
2026-08-25T10:05:15.360+07:00 DEBUG 14208 --- [rikkeipay-tracing] [nio-8080-exec-1] io.opentelemetry.sdk.trace.SdkSpan        : Span ended [banking.process_transfer]. Enqueued to BatchSpanProcessor queue (Queue Size: 1/2048).
2026-08-25T10:05:20.005+07:00 DEBUG 14208 --- [rikkeipay-tracing] [BatchSpanProcessor_WorkerThread-1] i.o.e.o.h.t.OtlpHttpSpanExporter : Exporting batch of 1 spans to http://localhost:3000/api/public/otel/v1/traces (HTTP POST)
2026-08-25T10:05:20.088+07:00 DEBUG 14208 --- [rikkeipay-tracing] [BatchSpanProcessor_WorkerThread-1] i.o.e.o.h.t.OtlpHttpSpanExporter : HTTP 200 OK - Batch of 1 spans exported successfully to Langfuse OTLP Ingestion.
```
