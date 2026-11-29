### 시스템 토폴로지

- Google Cloud Run(`min-instances=0`, `max-instances=2`, 요청 기반 CPU 스로틀링, 타임아웃 10분)에서 실행되는 단기 배치형 서비스이다.
- FixMyPlaylist 메인 서버가 Confluent Cloud Kafka 입력 토픽에 복구 완료 이벤트를 발행하고, Google Cloud Scheduler가 일 1회 HTTP 요청으로 이 서비스를 트리거한다.
- 상시 실행되는 Kafka 리스너를 두지 않으며, 요청 스레드 안에서 수동 풀링으로 이벤트를 소비해 Cloud SQL MySQL 8.4 인박스에 적재한 뒤 Resend API로 이메일을 발송한다.
- 메트릭은 Micrometer Stackdriver Registry로 Google Cloud Monitoring에 직접 Push하며, 컨테이너 기동 직후 CPU가 보장되는 Cloud Run Startup Probe 구간에 초기 발행을 완료한다.


### 모듈 맵과 의존 방향

- 기준 패키지는 알림 도메인의 `kafka.kafkaService.email`과 인프라 공통의 `kafka.kafkaService.global`이다.
- `email.adapter.in.web`: HTTP 배치 트리거 진입점. `port.in`만 의존한다.
- `email.application.port.in`: 유스케이스 진입 인터페이스.
- `email.application.service`: 수신·발송·상태 갱신·메트릭 기록 조율 및 트랜잭션 경계 분리. `port.in`을 구현하고 `port.out`과 `domain`에만 의존한다.
- `email.application.port.out`: Kafka, 인박스 영속성, 이메일 발송, DLQ, 메트릭 추상화와 외부 이벤트 DTO. `domain`을 참조한다.
- `email.adapter.out`: Kafka, Cloud SQL JPA, Resend(레거시 SMTP 잔존, 운영 미사용), Micrometer 구현체. `port.out`을 구현한다.
- `email.domain.model`: `Notification` 도메인 모델. JDK와 Lombok 외 의존이 없다.
- `email.infrastructure.config`: Kafka·Resend 어댑터 빈 조립.
- `global`: 시크릿 인증 필터, Startup Probe 워밍업 엔드포인트, 메트릭 공통 태그 설정. `email` 도메인에 의존하지 않는다.
- 경계: 어댑터 간 직접 호출을 금지한다. `jakarta.persistence`, Kafka 클라이언트, `RestClient`/JavaMail/Thymeleaf, Micrometer 타입은 `adapter.out`·`infrastructure.config`·`global` 밖으로 노출하지 않는다.


### 대표 실행 흐름

- 일 1회 알림 배치 흐름: Cloud Scheduler 요청(GCP IAM + `X-Notification-Secret`) → 시크릿 필터 검증 → Kafka 수동 풀링(`enable-auto-commit=false`) 및 멱등 인박스 적재(적재 실패 원문은 DLQ 동기 발행) → 폴링 배치 단위 `commitSync()` → MySQL `PENDING`/`FAILED` 조회 → 건별 Resend 발송(`Idempotency-Key`) 및 독립 트랜잭션 상태 갱신 → 메트릭 기록 후 `200 OK` 반환.
- 기동 워밍업 흐름: Cloud Run Startup Probe → `GET /api/internal/warmup/{token}` 토큰 검증 → CPU 보장 구간 내 Stackdriver 초기 발행 완료 → 트래픽 수신 전환.


### 외부 의존성과 경계

- Confluent Cloud Kafka: 입력 이벤트 수신과 적재 실패 원문의 DLQ 발행만 수행한다. 발송 결과나 DB 상태는 Kafka로 역발행하지 않으며, DLQ는 자동 재소비하지 않는다.
- Cloud SQL(MySQL 8.4): Cloud SQL Socket Factory를 통해 인박스 레코드만 저장·갱신한다. DB 쓰기 트랜잭션 안에 Resend HTTP나 Kafka 네트워크 호출을 묶지 않으며, DDL은 애플리케이션이 실행하지 않는다.
- Resend API: 이메일 발송에 필요한 수신자·제목·HTML 본문·`Idempotency-Key`만 HTTPS로 전달한다. 단건 발송 실패가 같은 배치의 다른 사용자 발송을 중단시키지 않는다.
- Google Cloud Monitoring: 집계 지표와 `instance_id`(`UUID.randomUUID()` 기반, 외부 HTTP 메타데이터 조회 비의존)·`env`·`service` 태그만 Push한다. `userEmail`, `userId`, `eventId`는 메트릭 경계를 넘기지 않는다.
- Google Cloud Scheduler: 일 1회 트리거 요청만 보내며 비즈니스 페이로드를 전달하지 않는다.