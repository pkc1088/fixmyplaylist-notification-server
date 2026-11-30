### 결정 기록 목록

- [0001-serverless-manual-kafka-polling.md](0001-serverless-manual-kafka-polling.md): 채택 — 상시 `@KafkaListener` 대신 Cloud Scheduler HTTP 트리거 기반 `KafkaConsumer` 수동 풀링 채택.
- [0002-inbox-pattern-and-resend-idempotency.md](0002-inbox-pattern-and-resend-idempotency.md): 채택 — `eventId` PK 인박스 + Resend API(`Idempotency-Key`) 2단계 중복 발송 차단.
- [0003-push-stackdriver-metrics-with-startup-warmup.md](0003-push-stackdriver-metrics-with-startup-warmup.md): 채택 — Pull 대신 Stackdriver Push + `UUID.randomUUID()` 기반 `instance_id` + Startup Probe 초기 발행 워밍업.
- [0004-manual-offset-commit-and-dlq-isolation.md](0004-manual-offset-commit-and-dlq-isolation.md): 채택 — `enable-auto-commit=false` 배치 동기 커밋 + 수신 실패 원문 DLQ 수동 격리.
