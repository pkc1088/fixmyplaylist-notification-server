### 완료된 것

- 도메인·애플리케이션·어댑터·글로벌 전 계층 단위 테스트(`@Tag("unit")`): 구현 및 검증 완료
    - `Notification`, `InboxStateService`, `NotificationService`, `NotificationController`, `NotificationMapper`, `NotificationJpaEntity`(`Persistable`), `NotificationInboxJpaAdapter`, `KafkaMessagePullAdapter`, `KafkaDlqAdapter`, `ResendEmailAdapter`(고정 JSON 응답), `SmtpEmailAdapter`, `MicrometerMetricsAdapter`, `NotificationSecretFilter`, `WarmupController`, `MetricsConfig`, `ConfluentKafkaConfig`, `ResendConfig`까지 `src/main/java` 패키지 구조에 맞춘 단위 테스트 17개 클래스(84건) 구성.
    - 검증 근거: `GRADLE_USER_HOME=/home/pyeon/.gradle-sandbox ./gradlew compileTestJava test -Dtags=unit --rerun --no-daemon --offline` 통과(17개 클래스 84건 성공·0건 실패).

- 핵심 경계·엣지 케이스 통합 테스트(`@Tag("integration")`, 4개 클래스 16건): 구현 및 로컬 통합 테스트 검증 완료
    - `IntegrationTestSupport`(`kafka.kafkaService.support`) 기반으로 `NotificationFatalErrorRetryIntegrationTest`(2건), `NotificationPipelineIntegrationTest`(5건), `InboxStatePersistenceIntegrationTest`(4건), `InternalWebEndpointIntegrationTest`(5건) 구성.
    - 검증 근거: `compileTestJava` 컴파일 통과 및 로컬 Docker+WSL2 환경 `./gradlew test -Dtags=integration` 전체 통과 확인.

- Kafka 수동 폴링 설정 외부화(`KafkaMessagePullAdapter`, `ConfluentKafkaConfig`, `application-test.yml`): 구현 및 단위 테스트·컴파일 검증 완료, 단축 폴링 설정(`500ms × 3`) 기준 통합 테스트 실행 완료
  - `@RequiredArgsConstructor` 유지, 운영 기본값(`3s`, `3`) 유지 및 테스트 프로파일(`500ms`, `3`) 단축 적용, 커스텀 설정 단위 테스트 1건 추가.
  - 검증 근거: `GRADLE_USER_HOME=/home/pyeon/.gradle-sandbox ./gradlew compileTestJava test -Dtags=unit --rerun --no-daemon --offline` 통과(17개 클래스 84건 성공·0건 실패). Docker 미지원 샌드박스 환경으로 변경 후 `./gradlew test -Dtags=integration` 테스트 실행 완료.


### 남은 것



### 블로커

- 현재 없음.
