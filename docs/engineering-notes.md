### 구현 및 프레임워크 함정

- `saveToInboxIdempotent` 외부 트랜잭션 중첩
    - 증상: 호출 측에 `@Transactional`을 붙이면 중복 이벤트 수신 시 예외를 잡아도 트랜잭션이 롤백 전용으로 표시되어 `UnexpectedRollbackException`이 발생한다.
    - 원인: 중복 차단이 DB 기본 키 충돌(`DataIntegrityViolationException`)을 잡아 무시하는 방식이므로 바깥 트랜잭션이 열려 있으면 예외 발생 시점에 트랜잭션 전체가 오염된다.
    - 대응: `saveToInboxIdempotent` 호출 경로 상위에 트랜잭션을 열지 않는다.

- `Persistable` 엔티티의 삽입과 갱신 혼용
    - 증상: 애플리케이션이 ID를 직접 할당하는 엔티티에서 `isNew` 판단이 어긋나거나 갱신 경로에 삽입 메서드를 혼용하면 불필요한 선행 `SELECT`와 병합이 발생하거나 기본 키 충돌이 난다.
    - 원인: Spring Data JPA는 ID가 `null`이 아니면 기존 엔티티로 판단해 `merge`를 실행한다.
    - 대응: `Persistable` 구현을 유지하고 신규 저장(`isNew=true`)과 기존 상태 수정(JPQL 직접 갱신) 경로를 분리해 사용한다.

- `EmailPort` 다중 빈 등록과 필드명 기반 주입 결합
    - 증상: `NotificationService`의 `resendEmailAdapter` 필드명을 변경하면 기동 시 `NoUniqueBeanDefinitionException`이 발생한다.
    - 원인: 레거시 `SmtpEmailAdapter`가 `@Component`로 유지되어 `EmailPort` 빈이 두 개 등록되며, 현재 주입이 필드명 일치에만 의존한다.
    - 대응: 주입 이름을 `resendEmailAdapter`로 유지하거나 `@Qualifier("resendEmailAdapter")`를 명시한다.

- Kafka `enable-auto-commit=true` 전환 시 치명적 오류(`Error`)에서 오프셋 유실
    - 증상: 배치 처리 중간에 `NoClassDefFoundError` 같은 `Error`가 발생하면 미처리 레코드까지 오프셋이 커밋되어 영구 스킵된다.
    - 원인: `try-with-resources` 종료(`close()`) 시 `enable-auto-commit=true`이면 마지막 `poll()` 배치 전체 오프셋을 자동 커밋한다.
    - 대응: 모든 환경에서 `enable-auto-commit=false`를 유지하고 배치 처리 후 `commitSync()`로만 커밋한다.

- Cloud Run CPU 스로틀링과 Stackdriver 초기 발행 타임아웃
    - 증상: Startup Probe 워밍업 없이 유휴 상태로 들어가면 첫 Stackdriver Push의 gRPC/TLS 핸드셰이크와 Metric Descriptor 생성이 타임아웃된다.
    - 원인: `min-instances=0`·요청 기반 CPU 스로틀링 환경에서는 요청이 없을 때 CPU가 강하게 제한된다.
    - 대응: CPU가 보장되는 Startup Probe 구간에 `WarmupController`가 `PushMeterRegistry`의 protected `publish()`를 리플렉션으로 선제 호출한다. Java·Micrometer 업그레이드 시 `publish()` 시그니처와 리플렉션 접근 가능 여부를 확인한다.

- `MetricsConfig`의 외부 HTTP 메타데이터 조회 금지
    - 증상: 컨테이너 기동 시 `metadata.google.internal` HTTP 조회를 도입하면 타임아웃이나 지연 시 인스턴스 부팅 자체가 실패할 수 있다.
    - 원인: 멀티 인스턴스(`max-instances=2`) 시계열 충돌 방지를 위한 `instance_id` 태그는 인스턴스 간 고유성만 보장되면 충분하므로 외부 HTTP 호출에 부팅을 종속시킬 이유가 없다.
    - 대응: `instance_id`는 외부 HTTP 호출 없이 `UUID.randomUUID()`로만 생성한다.

- Resend `Idempotency-Key` 24시간 만료와 일 1회 배치의 경계
    - 증상: Resend 발송은 성공했으나 직후 DB 상태 갱신이 3회 재시도 후에도 실패하면, 다음 날 정기 배치에서 중복 이메일이 발송될 수 있다.
    - 원인: Resend의 `Idempotency-Key` 보관 기간은 24시간이고 Cloud Scheduler 배치는 일 1회(24시간 주기)로 실행된다. 당일 인프로세스 재시도·수동 재실행은 중복이 차단되지만 24시간 이후에는 키가 만료되었을 수 있다.
    - 대응: DB 상태 갱신 실패 로그 발생 시 24시간 이내에 `notification_inbox` 상태를 확인·보정한다.


### 코드만으로 알기 어려운 동작과 의도된 단순화

- 빈 폴링 종료 조건
  - 원리: `KafkaMessagePullAdapter`가 기본 3초 폴링을 연속 3회 비어 있을 때까지 반복한다(`app.kafka.poll.timeout`, `app.kafka.poll.max-empty-polls`로 조정 가능). 컨슈머 그룹 조인·리밸런싱 직후 초기 1~2회 폴링이 비어 반환되는 Kafka 특성 때문에 조기 종료를 막기 위한 완충이다.
  - 영향: 기본 운영 설정에서는 메시지가 없어도 최소 약 9초가 걸리며, 테스트 환경에서는 `application-test.yml`로 단축해 사용한다.

- `prod` 프로파일의 Stackdriver 로거 `ERROR` 억제
  - 원리: CPU 스로틀링 유휴 구간의 간헐적 커넥션 종료·데드라인 경고가 로그를 오염시키는 것을 막기 위함이다.
  - 영향: 다음 주기에서 연결이 자동 재수립된다.

- 인박스 조회 행 잠금 미사용
  - 원리: 일 1회 단일 스케줄러 호출·일 100건 이하 규모를 전제해 `FOR UPDATE` 잠금을 두지 않았다.
  - 대응: 동일 시점에 배치를 수동 중복 호출하면 중복 조회될 수 있으나 24시간 내 동일 페이로드는 Resend `Idempotency-Key`가 중복 발송을 완화한다.

- `recovery_report.html`의 클린업 항목 `targetVideoId` 표기
  - 원리: 클린업 항목은 영상 제목이 존재하지 않기 때문이다.
  - 영향: 복구 항목은 영상 제목을 출력하지만 클린업 항목은 영상 ID를 출력한다.


### 반복 작업 체크리스트

- JPA 엔티티 스키마 변경 시
    - `ddl-auto=none` 설정이므로 코드만 배포하면 운영 환경에서 SQL 오류가 발생한다.
    - `src/test/resources/schema.sql`을 변경된 엔티티 구조에 맞게 갱신하고, 운영 Cloud SQL 반영용 MySQL DDL을 작업 보고에 포함한다.
    - 검증: 단위 테스트로 `*Mapper` 양방향 변환과 `Persistable`의 `isNew` 분기를 확인하고, Docker 환경에서 `./gradlew test -Dtags=integration`으로 `schema.sql` 적용을 검증한다.

- 시크릿·환경 변수 추가 또는 키 이름 변경 시
    - 코드의 `@Value`, `src/test/resources/application-test.yml`, `.github/workflows/deploy.yml`, 운영 GitHub Secrets 네 곳의 키 이름이 일치하는지 대조한다.
    - 검증: `./gradlew test -Dtags=unit` 통과 여부와 `@Value` 기본값 부재, 로그 내 시크릿 미노출을 확인한다.

- Kafka 소비·인박스·발송 파이프라인 수정 시
    - `saveToInboxIdempotent` 상위에 `@Transactional`이 없고, DB 트랜잭션 안에 외부 HTTP/Kafka 호출이 없으며, `enable-auto-commit=false`가 유지되는지 점검한다.
    - 검증: `./gradlew test -Dtags=unit` 통과 후 Docker 가능 환경에서 `./gradlew test -Dtags=integration`을 실행한다.
