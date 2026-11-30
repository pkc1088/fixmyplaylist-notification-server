### 완료된 것

- 도메인·애플리케이션·어댑터·글로벌 전 계층 단위 테스트(`@Tag("unit")`): 구현 및 검증 완료
    - `Notification`, `InboxStateService`, `NotificationService`, `NotificationController`, `NotificationMapper`, `NotificationJpaEntity`(`Persistable`), `NotificationInboxJpaAdapter`, `KafkaMessagePullAdapter`, `KafkaDlqAdapter`, `ResendEmailAdapter`(고정 JSON 응답), `SmtpEmailAdapter`, `MicrometerMetricsAdapter`, `NotificationSecretFilter`, `WarmupController`, `MetricsConfig`, `ConfluentKafkaConfig`, `ResendConfig`까지 `src/main/java` 패키지 구조에 맞춘 단위 테스트 17개 클래스(83건) 구성.
    - 검증 근거: `GRADLE_USER_HOME=/home/pyeon/.gradle-sandbox ./gradlew compileTestJava test -Dtags=unit --rerun --no-daemon --offline` 통과(17개 클래스 83건 성공·0건 실패).

- Kafka 수동 커밋 및 장애 후 재개 흐름(`KafkaMessagePullAdapter`, `NotificationInboxJpaAdapter`, `InboxStateService`): 구현 완료, 통합 테스트 패키지 재배치 및 컴파일 검증 완료, 로컬 검증 완료
    - `IntegrationTestSupport`는 `kafka.kafkaService.support`, `NotificationFatalErrorRetryIntegrationTest`(`@Tag("integration")`, 2건)는 `kafka.kafkaService.email.application.service`로 재배치 완료.
    - `compileTestJava` 컴파일 통과. 로컬 통합 테스트 검증 완료.


### 남은 것



### 블로커

- 현재 없음.
