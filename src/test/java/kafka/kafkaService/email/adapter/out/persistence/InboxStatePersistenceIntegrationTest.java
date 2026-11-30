package kafka.kafkaService.email.adapter.out.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import kafka.kafkaService.email.application.port.out.dto.RecoveryCompletedEvent;
import kafka.kafkaService.email.application.service.InboxStateService;
import kafka.kafkaService.email.domain.model.Notification;
import kafka.kafkaService.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@Tag("integration")
@DisplayName("MySQL 8.4 인박스 영속성·schema.sql 정합성·트랜잭션 및 @Retryable AOP 통합 테스트")
class InboxStatePersistenceIntegrationTest extends IntegrationTestSupport {

    @Autowired
    private InboxStateService inboxStateService;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoSpyBean
    private NotificationInboxSdjRepository inboxRepository;

    @AfterEach
    void tearDown() {
        reset(inboxRepository);
        inboxRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("schema.sql 최대 컬럼 길이 및 UTF-8 JSON 저장 후 동일 eventId 재삽입 시 트랜잭션 오염 없이 false를 반환한다")
    void saveToInboxIdempotent_PersistsBoundaryLengthsAndUtf8JsonAndRejectsDuplicateWithoutTxContamination() throws Exception {
        String maxEventId = "e".repeat(100);
        String maxUserId = "u".repeat(255);
        String maxEmail = "a".repeat(243) + "@example.com"; // 255 chars

        RecoveryCompletedEvent event = new RecoveryCompletedEvent(
                maxEventId,
                maxUserId,
                "한글사용자",
                maxEmail,
                List.of(new RecoveryCompletedEvent.RecoveryDetail(
                        "PL-KR", "vid-old", "삭제된 노래 (라이브)", "vid-new", "복구된 노래 [Official]"
                )),
                Collections.emptyList(),
                LocalDateTime.of(2026, 4, 1, 10, 0, 0)
        );
        String payloadJson = objectMapper.writeValueAsString(event);

        boolean firstInsert = inboxStateService.saveToInboxIdempotent(event, payloadJson);
        boolean duplicateInsert = inboxStateService.saveToInboxIdempotent(event, payloadJson);

        assertThat(firstInsert).isTrue();
        assertThat(duplicateInsert).isFalse();

        NotificationJpaEntity saved = inboxRepository.findById(maxEventId).orElseThrow();
        assertThat(saved.getUserId()).isEqualTo(maxUserId);
        assertThat(saved.getUserEmail()).isEqualTo(maxEmail);
        assertThat(saved.getStatus()).isEqualTo(Notification.Status.PENDING);
        assertThat(saved.getRetryCount()).isZero();
        assertThat(saved.getUpdatedAt()).isNull();

        RecoveryCompletedEvent deserialized = objectMapper.readValue(saved.getPayload(), RecoveryCompletedEvent.class);
        assertThat(deserialized.userName()).isEqualTo("한글사용자");
        assertThat(deserialized.recoveries().get(0).sourceVideoTitle()).isEqualTo("복구된 노래 [Official]");
    }

    @Test
    @DisplayName("findPendingOrFailedCandidates: 실제 MySQL에서 PENDING과 FAILED만 조회하고 SUCCESS·DEAD 종료 상태는 제외한다")
    void findPendingOrFailedCandidates_ReturnsOnlyPendingAndFailedAndExcludesTerminalStates() {
        String pendingId = "evt-pending-" + UUID.randomUUID();
        String failedId = "evt-failed-" + UUID.randomUUID();
        String successId = "evt-success-" + UUID.randomUUID();
        String deadId = "evt-dead-" + UUID.randomUUID();

        saveEntity(pendingId, Notification.Status.PENDING, 0);
        saveEntity(failedId, Notification.Status.FAILED, 1);
        saveEntity(successId, Notification.Status.SUCCESS, 0);
        saveEntity(deadId, Notification.Status.DEAD, 2);

        List<Notification> candidates = inboxStateService.findPendingOrFailedCandidates();

        assertThat(candidates)
                .extracting(Notification::getEventId)
                .containsExactlyInAnyOrder(pendingId, failedId);
    }

    @Test
    @DisplayName("updateNotification: JPQL 직접 갱신이 MySQL status·retry_count 및 CURRENT_TIMESTAMP 기반 updated_at을 즉시 반영한다")
    void updateNotification_ExecutesDirectJpqlAndUpdatesTimestampInMysql() throws Exception {
        String eventId = "evt-jpql-" + UUID.randomUUID();
        RecoveryCompletedEvent event = new RecoveryCompletedEvent(
                eventId, "user-jpql", "tester", "jpql@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.of(2026, 4, 1, 10, 0, 0)
        );
        String payloadJson = objectMapper.writeValueAsString(event);

        assertThat(inboxStateService.saveToInboxIdempotent(event, payloadJson)).isTrue();
        assertThat(inboxRepository.findById(eventId).orElseThrow().getUpdatedAt()).isNull();

        Notification loaded = inboxStateService.findPendingOrFailedCandidates().stream()
                .filter(n -> n.getEventId().equals(eventId))
                .findFirst()
                .orElseThrow();

        loaded.handleFailure();
        inboxStateService.updateNotification(loaded);

        NotificationJpaEntity afterFail = inboxRepository.findById(eventId).orElseThrow();
        assertThat(afterFail.getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(afterFail.getRetryCount()).isEqualTo(1);
        assertThat(afterFail.getUpdatedAt()).isNotNull();

        loaded.markAsSuccess();
        inboxStateService.updateNotification(loaded);

        NotificationJpaEntity afterSuccess = inboxRepository.findById(eventId).orElseThrow();
        assertThat(afterSuccess.getStatus()).isEqualTo(Notification.Status.SUCCESS);
        assertThat(afterSuccess.getRetryCount()).isEqualTo(1);
        assertThat(afterSuccess.getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("updateNotification @Retryable AOP: DB 갱신 예외 발생 시 스프링 프록시가 최대 3회 재시도 후 예외를 전파하고 기존 PENDING 상태를 보존한다")
    void updateNotification_RetriesThreeTimesViaSpringRetryAopOnTransientDbFailure() throws Exception {
        String eventId = "evt-retry-aop-" + UUID.randomUUID();
        RecoveryCompletedEvent event = new RecoveryCompletedEvent(
                eventId, "user-retry", "tester", "retry@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.of(2026, 4, 1, 10, 0, 0)
        );
        String payloadJson = objectMapper.writeValueAsString(event);

        assertThat(inboxStateService.saveToInboxIdempotent(event, payloadJson)).isTrue();

        Notification target = inboxStateService.findPendingOrFailedCandidates().stream()
                .filter(n -> n.getEventId().equals(eventId))
                .findFirst()
                .orElseThrow();

        target.markAsSuccess();

        doThrow(new RuntimeException("Simulated transient DB failure"))
                .when(inboxRepository)
                .updateStatusDirectly(eq(eventId), eq(Notification.Status.SUCCESS), eq(0));

        assertThatThrownBy(() -> inboxStateService.updateNotification(target))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Simulated transient DB failure");

        verify(inboxRepository, times(3))
                .updateStatusDirectly(eq(eventId), eq(Notification.Status.SUCCESS), eq(0));

        reset(inboxRepository);
        NotificationJpaEntity unchanged = inboxRepository.findById(eventId).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(Notification.Status.PENDING);
        assertThat(unchanged.getUpdatedAt()).isNull();
    }

    private void saveEntity(String eventId, Notification.Status status, int retryCount) {
        inboxRepository.saveAndFlush(NotificationJpaEntity.builder()
                .eventId(eventId)
                .userId("user-" + eventId)
                .userEmail(eventId + "@example.com")
                .status(status)
                .payload("{\"eventId\":\"" + eventId + "\"}")
                .retryCount(retryCount)
                .createdAt(LocalDateTime.of(2026, 4, 1, 9, 0, 0))
                .updatedAt(status == Notification.Status.PENDING ? null : LocalDateTime.of(2026, 4, 1, 9, 5, 0))
                .isNew(true)
                .build());
    }
}
