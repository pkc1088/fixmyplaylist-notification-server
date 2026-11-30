### 사전 요구 사항

- 단위 빌드와 단위 테스트: JDK 17만 필요하다. `application.yml`, Docker, 외부 인프라 없이 실행한다.
- 통합 테스트와 로컬 기동: JDK 17, 로컬 `application.yml`(통합 테스트는 `application-test.yml` 사용), Docker 또는 실제 연동 인프라가 필요하다.
- 운영 인프라 관리 경계: Cloud Run, Cloud SQL, Cloud Scheduler, Resend API, Confluent Cloud Kafka 토픽, GitHub Actions 배포 설정은 운영자가 직접 관리한다.


### 빌드 및 검증 명령

- 기본 검증 명령: `./gradlew test -Dtags=unit`
- 단위 테스트 포함 전체 빌드: `./gradlew build -Dtags=unit`
- 실행 JAR 패키징: `./gradlew bootJar` 실행 시 `build/libs/app.jar`가 생성된다.
- 컨테이너 통합 테스트: Docker 컨테이너 인프라가 준비된 환경에서만 `./gradlew test -Dtags=integration`을 실행한다.
- 통합 테스트 컴파일 검증: Docker를 사용할 수 없는 샌드박스 환경에서 통합 테스트 코드를 수정한 경우 테스트 실행 대신 `./gradlew compileTestJava`로 컴파일만 검증한다.
- 실행 제약: `application.yml`이나 Docker가 없는 환경에서는 `-Dtags=integration`과 태그를 생략한 `./gradlew test`, `./gradlew build`를 실행하지 않는다. `build.gradle`은 `tags` 프로퍼티가 없으면 통합 테스트와 `@Tag` 없는 로컬 테스트까지 모두 실행한다.
- 에이전트 환경별 Gradle 실행 분기: Codex처럼 기본 `~/.gradle` 쓰기와 네트워크가 허용된 환경에서는 위 명령을 그대로 실행한다. Antigravity처럼 `$HOME/.gradle-sandbox`가 마운트되어 있고 외부 네트워크가 차단된 샌드박스에서는 모든 `./gradlew` 명령 앞에 `GRADLE_USER_HOME="$HOME/.gradle-sandbox"`를 붙이고 뒤에 `--no-daemon --offline` 옵션을 추가한다.
    - 예시: `GRADLE_USER_HOME="$HOME/.gradle-sandbox" ./gradlew test -Dtags=unit --no-daemon --offline`
- 캐시 무시 재실행: `build` 디렉터리가 개별 마운트된 샌드박스에서는 `./gradlew clean`을 실행하지 않는다. 테스트를 강제로 다시 실행해야 할 때는 `--rerun` 옵션을 붙여 실행한다.


### 환경 설정

- 로컬 설정 파일인 `application.yml`과 배포용 `env.yml`은 `.gitignore` 및 `.gcloudignore` 대상이며 저장소와 컨테이너 이미지에 포함하지 않는다.
- `notification.secret`: `/api/internal/notifications/**` 인증용 정적 시크릿이다. 필수이며 기본값이 없어 누락 시 기동이 실패한다.
- `management.endpoints.warmup.secret`: Startup Probe 경로(`/api/internal/warmup/{token}`) 검증용 시크릿이다. 필수이며 기본값이 없어 누락 시 기동이 실패한다.
- `resend.api-key`, `resend.from-email`: Resend API 인증 토큰과 검증된 발신 도메인 이메일 주소이다. 필수이며 기본값이 없다.
- `spring.datasource.*`: Cloud SQL MySQL 접속 URL과 계정 정보이다.
- `spring.jpa.hibernate.ddl-auto`: 운영 환경은 반드시 `none`으로 유지하며 스키마 변경은 운영자가 수동 DDL로 적용한다.
- `app.kafka.topic.recovery-completed`, `app.kafka.topic.recovery-dlq`: 수동 풀링 입력 토픽명과 DLQ 토픽명이다. 필수이며 기본값이 없다.
- `app.kafka.poll.timeout`, `app.kafka.poll.max-empty-polls`: 수동 폴링 타임아웃과 연속 빈 폴링 종료 횟수이다. 선택 설정이며 기본값은 운영 기준(`3s`, `3`)이다(`application-test.yml`에서는 테스트 병목 완화를 위해 단축한다).
- `spring.kafka.*`: Confluent Cloud Kafka 접속 정보(운영 SASL/TLS), 컨슈머 그룹 ID, `consumer.enable-auto-commit: false`(필수), `consumer.auto-offset-reset: earliest` 설정이다.
- `management.stackdriver.metrics.export.*`, `management.metrics.tags.*`: Cloud Monitoring Push 활성화, 프로젝트 ID, 발행 주기, 타임아웃, 공통 태그(`env`, `service`) 설정이다.
- `spring.profiles.active`: `prod`에서 Logstash JSON 출력과 `io.micrometer.stackdriver=ERROR` 억제가 적용된다.


### 배포 및 데이터 초기화 순서

- 배포 경로: GitHub Actions의 `.github/workflows/deploy.yml`이 Cloud Run에 배포하고 GitHub Secrets를 런타임 환경 변수로 주입한다.
- 스키마 변경 반영 순서: 운영 Cloud SQL에 수동 DDL을 먼저 적용한 뒤 애플리케이션을 배포한다. 배포를 먼저 하면 신규 테이블이나 컬럼 참조 시 런타임 SQL 오류가 발생한다.


### 장애 시 확인 순서

- Cloud Run 로그(Cloud Logging)에서 배치 시작·종료, Startup Probe 워밍업 성공 여부, `ERROR`/`WARN` 로그를 먼저 확인한다.
- Cloud SQL `notification_inbox`에서 `status`가 `PENDING`, `FAILED`, `DEAD`인 건과 `retry_count`, `updated_at`을 조회한다.
- Confluent Cloud에서 `recovery.dlq.event` 토픽 적재 건과 입력 토픽 컨슈머 그룹 lag을 확인하고, DLQ 건은 원인 해소 후 수동 재발행한다.
- Resend 대시보드에서 `Idempotency-Key`(`eventId`) 기준 실제 발송 여부와 오류 사유를 대조한다.
- Cloud Scheduler 실행 이력에서 HTTP 응답 코드(`403`은 IAM 또는 시크릿 불일치, `504`는 10분 타임아웃 초과)를 확인한다.
