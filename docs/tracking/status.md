### 완료된 것

- 핵심 알림 배치 오케스트레이션(`NotificationService`): 구현 및 단위 테스트 검증 완료
    - Kafka 수동 풀링 → 멱등 인박스 적재 → 발송 대상 조회 → 이메일 발송 → 상태 전이(`SUCCESS`/`FAILED`/`DEAD`) → 메트릭 기록 및 수신 실패 DLQ 위임.
    - 검증 근거: `GRADLE_USER_HOME=/home/pyeon/.gradle-sandbox ./gradlew test -Dtags=unit --no-daemon --offline` 통과(`NotificationServiceTest` 5건).

- Kafka 수동 커밋 및 장애 후 재개 흐름(`KafkaMessagePullAdapter`, `NotificationInboxJpaAdapter`, `InboxStateService`): 구현 완료, 통합 테스트 코드 존재(로컬 미실행)
    - `NotificationFatalErrorRetryIntegrationTest`(`@Tag("integration")`, 2건)는 PR CI에서 실행 대상이며, Docker 미지원 로컬 샌드박스에서는 미실행.


### 남은 것

핵심 기능 구현은 완료 상태이며 단위 테스트 보강이 남아 있다.

- 단위 테스트 보강(`@Tag("unit")`)
    - `Notification`, `NotificationMapper`/`Persistable`, `InboxStateService`, `ResendEmailAdapter`(고정 JSON), `KafkaMessagePullAdapter`, `KafkaDlqAdapter`, `NotificationSecretFilter`, `WarmupController` 단위 테스트 추가.


### 블로커

- 현재 없음.
