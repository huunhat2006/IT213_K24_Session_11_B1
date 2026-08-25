# RikkeiPay Assistant - Resilient Distributed Tracing (Session 11 - Bài 1)

## 📌 Tổng quan dự án
Project độc lập triển khai hạ tầng giám sát phân tán (Distributed Tracing) sử dụng **Langfuse Self-Host** (Postgres + ClickHouse) và **OpenTelemetry BatchSpanProcessor** bất đồng bộ với cơ chế phòng thủ **Drop Spans on Queue Full** nhằm bảo vệ tuyệt đối luồng giao dịch ngân hàng RikkeiPay khỏi nguy cơ nghẽn luồng (Blocking / Thread Starvation).

---

## 📂 Cấu trúc thư mục

```
Session11/B1/
├── pom.xml                               # Khai báo dependencies Spring Boot, OTel, Langfuse
├── docker-compose-langfuse.yml           # Khởi chạy cụm Postgres, ClickHouse, Langfuse Server
├── TECHNICAL_ANALYSIS.md                 # Báo cáo phân tích cơ chế Drop Span & Non-blocking + Log
├── README.md                             # Hướng dẫn chạy và cấu hình dự án
└── src/
    └── main/
        ├── java/com/rikkeipay/
        │   ├── RikkeiPayTracingApplication.java    # Spring Boot Main Application
        │   ├── config/
        │   │   └── OpenTelemetryConfig.java        # Cấu hình OTel SdkTracerProvider & BatchSpanProcessor
        │   └── controller/
        │       └── BankingTransactionController.java # API giao dịch tài chính có OTel Tracing
        └── resources/
            └── application.yml                     # Cấu hình OTLP Exporter & tham số an toàn
```

---

## 🚀 Hướng dẫn khởi chạy

### 1. Khởi chạy hạ tầng Langfuse Server (Docker Compose)
```bash
docker compose -f docker-compose-langfuse.yml up -d
```
* **PostgreSQL:** `localhost:5432` (Healthchecked)
* **ClickHouse:** `localhost:8123` (HTTP) / `9000` (Native)
* **Langfuse Web & OTLP:** `http://localhost:3000`

### 2. Khởi chạy ứng dụng Spring Boot
```bash
mvn clean spring-boot:run
```

### 3. Kiểm tra endpoint giao dịch & Tracing
```bash
curl -X POST http://localhost:8080/api/v1/transactions/transfer \
  -H "Content-Type: application/json" \
  -d '{"sender": "user_nguyen_van_a", "toAccount": "1903567890", "amount": 2000000}'
```
* Truy cập `http://localhost:3000` để xem Traces và Spans tương ứng.
