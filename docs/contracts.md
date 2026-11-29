### HTTP 관리자 API 공통 규약

- 운영 Cloud Run은 `--no-allow-unauthenticated`이므로 외부 호출자는 GCP IAM OIDC 토큰(`Authorization: Bearer <id_token>`)을 포함해야 한다.
- Cloud Run 내부 Startup Probe는 IAM 없이 컨테이너 8080 포트로 직접 호출한다.
- 관리자 엔드포인트는 별도 JSON 래퍼 없이 `text/plain` 또는 빈 본문을 반환한다.
- 배치 내부의 개별 Kafka·DB·Resend 예외는 건별 격리 또는 DLQ 위임으로 처리되므로 HTTP `200 OK`를 반환한다. 미처리 치명적 오류(`Error` 등) 시에만 Spring 기본 `500 Internal Server Error`가 반환된다.


### HTTP 관리자 API 목록

- `POST /api/internal/notifications/recovery-completed`
    - 용도: Cloud Scheduler가 일 1회 호출해 Kafka 수동 풀링·인박스 적재·이메일 일괄 발송을 실행한다.
    - 입력: 필수 헤더 `X-Notification-Secret: <notification.secret>`, 요청 본문 없음.
    - 출력: `200 OK`, `text/plain` 본문 `"Successfully processed and sent <N> emails."`(`<N>`은 실제 성공 건수가 아니라 시도한 전체 `PENDING`/`FAILED` 대상 건수).
    - 오류: 헤더 누락·불일치 시 `403 Forbidden`(`"Invalid Secret Key"`), 치명적 오류 시 `500`.

- `GET /api/internal/warmup/{token}`
    - 용도: Cloud Run Startup Probe 전용. CPU 보장 구간에 Stackdriver 초기 메트릭 발행을 완료한다.
    - 입력: 경로 변수 `{token}`(`management.endpoints.warmup.secret`과 일치해야 함), 본문 없음.
    - 출력: `200 OK`, `text/plain` 본문 `"Noti Server Warmup completed"`.
    - 오류: 토큰 불일치 시 `403 Forbidden`(빈 본문), Stackdriver 초기 발행 실패 시 `500`(빈 본문).

- `GET /actuator/health`
    - 용도: Spring Boot Actuator 헬스체크. 애플리케이션 시크릿 헤더 불필요(운영 외부는 Cloud Run IAM 차단).
    - 출력 및 오류: 정상 `200 OK` JSON(`UP`), 비정상 `503 Service Unavailable` JSON(`DOWN`).


### Kafka 이벤트 계약

- 입력 토픽(`app.kafka.topic.recovery-completed`, 예: `recovery.completed.event`)
    - 형식: Key `String`(선택), Value UTF-8 JSON(`RecoveryCompletedEvent`).
    - 필수 속성: `eventId`(최대 100자, 전역 유일 멱등성 키), `userId`(최대 255자), `userEmail`(최대 255자). 그 외 `userName`, `recoveries` 배열, `cleanups` 배열, `localDateTime`(ISO-8601)을 포함한다.
    - 소비 규약: `enable-auto-commit=false`, `auto-offset-reset=earliest`, 폴링 배치 단위 `commitSync()`.
    - 오류 처리: JSON 파싱 실패, `userId`/`userEmail` 제약 위반, DB 저장 실패 시 원문 JSON을 변형 없이 DLQ로 발행한다. `eventId`가 `null`·공백이면 DLQ로 보내지 않고 스킵한다.

- DLQ 토픽(`app.kafka.topic.recovery-dlq`, 예: `recovery.dlq.event`)
    - 형식: Key `null`, Value는 실패한 입력 레코드 원문 `String` 그대로(변형·래핑 없음).
    - 발행 규약: 동기 전송(5초 타임아웃). 발행 실패·타임아웃 시 해당 폴링 배치의 오프셋을 커밋하지 않고 중단한다. 자동 재소비하지 않으며 운영자가 수동 확인 후 재발행한다.


### Resend API 계약

- 호출: `POST https://api.resend.com/emails`, 헤더 `Authorization: Bearer <resend.api-key>`, `Idempotency-Key: <eventId>`, `Content-Type: application/json`.
- 요청 본문: 검증된 발신 도메인의 `from`(`resend.from-email`), 단건 배열 `to`, 고정 제목 `subject`, Thymeleaf 렌더링 `html`.
- `Idempotency-Key` 외부 규약: 최대 256자, Resend 측 24시간 보관. 24시간 내 동일 키·동일 본문 재요청 시 중복 발송 없이 기존 응답을 반환하며, 다른 본문으로 재사용 시 `409 Conflict`로 거부한다.
- 성공 및 오류: `2xx`(통상 `200 OK`, `{"id": "..."}`)는 성공 판정. 오류 응답은 `{"name", "message", "statusCode"}` 형식이며 `400`(문법·키 오류), `401`(API 키 무효), `403`(미검증 도메인), `409`(동시 요청·본문 불일치), `422`(이메일 검증 실패), `429`(레이트 리밋·할당량 초과), `500`/`503`(서버 장애)을 반환한다.
- 어댑터 오류 매핑: 현재 어댑터는 모든 `4xx`/`5xx`와 네트워크 예외를 구분하지 않고 예외로 전환해 3초 간격 최대 3회 재시도한 뒤 실패 시 알림 상태를 `FAILED` 또는 `DEAD`로 전이한다.


### Cloud SQL DB 스키마 계약

- MySQL 8.4, `ddl-auto=none`이며 운영 스키마는 수동 DDL로만 관리하고 `src/test/resources/schema.sql`과 동일 구조를 유지한다.
- 테이블 `notification_inbox`의 `event_id` PRIMARY KEY 제약은 중복 이벤트 차단의 유일한 DB 방어선이므로 제거하거나 비유니크로 변경할 수 없다.
- `status` 허용값은 `PENDING`, `SUCCESS`, `FAILED`, `DEAD` 4가지이며, 상태 갱신 시 `updated_at`은 DB `CURRENT_TIMESTAMP`로 기록한다.


### Cloud Monitoring 메트릭 계약

- Micrometer Stackdriver Push Registry로 전송하며, 공통 태그는 `instance_id`(`UUID.randomUUID()`), `env`, `service`이다.
- `notification.init.batch.size`(DistributionSummary): 최초 시도(`retryCount == 0`) 처리 건수(전체 대상 0건이면 미기록).
- `notification.init.result`(Counter, tag `outcome=success|fail`): 최초 시도 성공·실패 건수.
- `notification.retry.batch.size`(DistributionSummary): 재시도(`retryCount > 0`) 처리 건수(재시도 1건 이상일 때만 기록).
- `notification.retry.result`(Counter, tag `outcome=success|fail|dead`): 재시도 성공·실패 및 최종 `DEAD` 종결 건수.
