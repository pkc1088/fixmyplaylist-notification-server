package kafka.kafkaService.email.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import kafka.kafkaService.email.adapter.out.persistence.NotificationInboxSdjRepository;
import kafka.kafkaService.email.adapter.out.persistence.NotificationJpaEntity;
import kafka.kafkaService.email.application.port.in.NotificationUseCase;
import kafka.kafkaService.email.application.port.out.DlqPort;
import kafka.kafkaService.email.application.port.out.EmailPort;
import kafka.kafkaService.email.application.port.out.dto.RecoveryCompletedEvent;
import kafka.kafkaService.email.domain.model.Notification;
import kafka.kafkaService.support.IntegrationTestSupport;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.kafka.consumer.group-id=test-pipeline-group",
        "app.kafka.topic.recovery-completed=test-pipeline.recovery-completed",
        "app.kafka.topic.recovery-dlq=test-pipeline.recovery-dlq"
})
@DisplayName("Kafka -> MySQL Inbox -> Email -> DLQ 전체 알림 파이프라인 통합 테스트")
class NotificationPipelineIntegrationTest extends IntegrationTestSupport {

    @Value("${app.kafka.topic.recovery-completed}")
    private String inputTopicName;

    @Value("${app.kafka.topic.recovery-dlq}")
    private String dlqTopicName;

    @Value("${notification.secret}")
    private String notificationSecret;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private NotificationUseCase notificationUseCase;

    @Autowired
    private NotificationInboxSdjRepository inboxRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    @Autowired
    private MeterRegistry meterRegistry;

    @MockitoBean(name = "resendEmailAdapter")
    private EmailPort emailPort;

    @MockitoSpyBean
    private DlqPort dlqPort;

    @TestConfiguration
    static class KafkaPipelineTopicConfig {
        @Bean
        public NewTopic testPipelineRecoveryTopic(
                @Value("${app.kafka.topic.recovery-completed}") String topicName
        ) {
            return new NewTopic(topicName, 1, (short) 1);
        }

        @Bean
        public NewTopic testPipelineDlqTopic(
                @Value("${app.kafka.topic.recovery-dlq}") String dlqTopicName
        ) {
            return new NewTopic(dlqTopicName, 1, (short) 1);
        }
    }

    @AfterEach
    void tearDown() {
        inboxRepository.deleteAllInBatch();
        reset(emailPort, dlqPort);
    }

    @Test
    @DisplayName("HTTP 트리거 E2E: Kafka 소비 -> MySQL 인박스 저장 -> 이메일 발송 -> SUCCESS/updated_at 갱신 및 메트릭 기록")
    void httpTrigger_EndToEndSuccess_PersistsInboxSendsEmailUpdatesStatusAndMetrics() throws Exception {
        String eventId = "evt-e2e-" + UUID.randomUUID();
        RecoveryCompletedEvent event = new RecoveryCompletedEvent(
                eventId,
                "user-e2e-1",
                "홍길동",
                "user-e2e@example.com",
                List.of(new RecoveryCompletedEvent.RecoveryDetail(
                        "PL-001", "old-vid-1", "삭제된 원곡 [Official]", "new-vid-1", "복구된 음원 (HD)"
                )),
                List.of(new RecoveryCompletedEvent.CleanupDetail(
                        "PL-002", "dead-vid-1", "비공개 영상"
                )),
                LocalDateTime.of(2026, 3, 15, 9, 30, 0)
        );
        produceEvent(event);

        double beforeInitSuccess = counterCount("notification.init.result", "success");
        long beforeInitBatchCount = summaryCount("notification.init.batch.size");

        mockMvc.perform(post("/api/internal/notifications/recovery-completed")
                        .header("X-Notification-Secret", notificationSecret))
                .andExpect(status().isOk())
                .andExpect(content().string("Successfully processed and sent 1 emails."));

        ArgumentCaptor<RecoveryCompletedEvent> eventCaptor = ArgumentCaptor.forClass(RecoveryCompletedEvent.class);
        verify(emailPort, times(1)).sendRecoveryEmail(eventCaptor.capture());
        RecoveryCompletedEvent sentEvent = eventCaptor.getValue();
        assertThat(sentEvent.eventId()).isEqualTo(eventId);
        assertThat(sentEvent.userName()).isEqualTo("홍길동");
        assertThat(sentEvent.recoveries()).hasSize(1);
        assertThat(sentEvent.recoveries().get(0).sourceVideoTitle()).isEqualTo("복구된 음원 (HD)");
        assertThat(sentEvent.cleanups()).hasSize(1);
        assertThat(sentEvent.cleanups().get(0).targetVideoId()).isEqualTo("dead-vid-1");

        NotificationJpaEntity saved = inboxRepository.findById(eventId).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(Notification.Status.SUCCESS);
        assertThat(saved.getRetryCount()).isZero();
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isNotNull();

        assertThat(counterCount("notification.init.result", "success") - beforeInitSuccess).isEqualTo(1.0);
        assertThat(summaryCount("notification.init.batch.size") - beforeInitBatchCount).isEqualTo(1L);
        assertThat(meterRegistry.get("notification.init.result")
                .tag("outcome", "success")
                .counter()
                .getId()
                .getTag("instance_id"))
                .isNotBlank();

        verify(dlqPort, never()).sendToDlq(any());
    }

    @Test
    @DisplayName("중복 eventId 수신: 기존 SUCCESS 건 및 동일 배치 내 중복 건은 트랜잭션 오염 없이 멱등 무시되고 정상 건은 계속 처리된다")
    void duplicateEventId_IsIgnoredIdempotentlyWithoutTransactionRollbackAndPreservesExistingState() throws Exception {
        String existingSuccessId = "evt-existing-" + UUID.randomUUID();
        String dupInBatchId = "evt-dup-" + UUID.randomUUID();
        String normalId = "evt-normal-" + UUID.randomUUID();

        RecoveryCompletedEvent existingEvent = sampleEvent(existingSuccessId, "existing@example.com");
        LocalDateTime originalUpdatedAt = LocalDateTime.of(2026, 1, 10, 12, 0, 0);
        inboxRepository.saveAndFlush(NotificationJpaEntity.builder()
                .eventId(existingSuccessId)
                .userId(existingEvent.userId())
                .userEmail(existingEvent.userEmail())
                .status(Notification.Status.SUCCESS)
                .payload(objectMapper.writeValueAsString(existingEvent))
                .retryCount(1)
                .createdAt(LocalDateTime.of(2026, 1, 9, 12, 0, 0))
                .updatedAt(originalUpdatedAt)
                .isNew(true)
                .build());

        RecoveryCompletedEvent dupEvent = sampleEvent(dupInBatchId, "dup@example.com");
        RecoveryCompletedEvent normalEvent = sampleEvent(normalId, "normal@example.com");

        produceEvent(existingEvent);
        produceEvent(dupEvent);
        produceEvent(dupEvent);
        produceEvent(normalEvent);

        int attemptedCount = notificationUseCase.processNotifications();

        assertThat(attemptedCount).isEqualTo(2);

        ArgumentCaptor<RecoveryCompletedEvent> captor = ArgumentCaptor.forClass(RecoveryCompletedEvent.class);
        verify(emailPort, times(2)).sendRecoveryEmail(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(RecoveryCompletedEvent::eventId)
                .containsExactlyInAnyOrder(dupInBatchId, normalId);

        List<NotificationJpaEntity> allRows = inboxRepository.findAll();
        assertThat(allRows).hasSize(3);

        NotificationJpaEntity existingRow = inboxRepository.findById(existingSuccessId).orElseThrow();
        assertThat(existingRow.getStatus()).isEqualTo(Notification.Status.SUCCESS);
        assertThat(existingRow.getRetryCount()).isEqualTo(1);
        assertThat(existingRow.getUpdatedAt()).isEqualTo(originalUpdatedAt);

        assertThat(inboxRepository.findById(dupInBatchId).orElseThrow().getStatus())
                .isEqualTo(Notification.Status.SUCCESS);
        assertThat(inboxRepository.findById(normalId).orElseThrow().getStatus())
                .isEqualTo(Notification.Status.SUCCESS);

        verify(dlqPort, never()).sendToDlq(any());
    }

    @Test
    @DisplayName("건별 실패 격리 및 3배치 재시도 생애주기: PENDING -> FAILED(1) -> FAILED(2) -> DEAD(2) 전이와 종료 상태 제외·빈 배치 분기 검증")
    void retryLifecycleAndPerItemIsolation_TransitionsPendingToFailedToDeadAndExcludesTerminalStates() throws Exception {
        String okId = "evt-ok-" + UUID.randomUUID();
        String recoverOnRetryId = "evt-retry-ok-" + UUID.randomUUID();
        String deadId = "evt-dead-" + UUID.randomUUID();

        produceEvent(sampleEvent(okId, "ok@example.com"));
        produceEvent(sampleEvent(recoverOnRetryId, "retry-ok@example.com"));
        produceEvent(sampleEvent(deadId, "dead@example.com"));

        // 1차 배치: okId만 성공, recoverOnRetryId/deadId는 실패 (건별 격리)
        stubEmailFailures(Set.of(recoverOnRetryId, deadId));

        int batch1Count = notificationUseCase.processNotifications();
        assertThat(batch1Count).isEqualTo(3);

        Map<String, NotificationJpaEntity> afterBatch1 = findAllByIdMap();
        assertThat(afterBatch1.get(okId).getStatus()).isEqualTo(Notification.Status.SUCCESS);
        assertThat(afterBatch1.get(okId).getRetryCount()).isZero();
        assertThat(afterBatch1.get(recoverOnRetryId).getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(afterBatch1.get(recoverOnRetryId).getRetryCount()).isEqualTo(1);
        assertThat(afterBatch1.get(deadId).getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(afterBatch1.get(deadId).getRetryCount()).isEqualTo(1);

        // 2차 배치 (Kafka 신규 0건 + 기존 DB FAILED 2건): recoverOnRetryId 성공, deadId 재실패
        reset(emailPort);
        stubEmailFailures(Set.of(deadId));

        double beforeRetrySuccess = counterCount("notification.retry.result", "success");
        double beforeRetryFail = counterCount("notification.retry.result", "fail");
        long beforeRetryBatchCount = summaryCount("notification.retry.batch.size");

        int batch2Count = notificationUseCase.processNotifications();
        assertThat(batch2Count).isEqualTo(2);

        Map<String, NotificationJpaEntity> afterBatch2 = findAllByIdMap();
        assertThat(afterBatch2.get(recoverOnRetryId).getStatus()).isEqualTo(Notification.Status.SUCCESS);
        assertThat(afterBatch2.get(recoverOnRetryId).getRetryCount()).isEqualTo(1);
        assertThat(afterBatch2.get(deadId).getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(afterBatch2.get(deadId).getRetryCount()).isEqualTo(2);

        assertThat(counterCount("notification.retry.result", "success") - beforeRetrySuccess).isEqualTo(1.0);
        assertThat(counterCount("notification.retry.result", "fail") - beforeRetryFail).isEqualTo(1.0);
        assertThat(summaryCount("notification.retry.batch.size") - beforeRetryBatchCount).isEqualTo(1L);

        // 3차 배치: deadId 최종 실패 -> DEAD 전이 (retryCount는 2 유지)
        reset(emailPort);
        stubEmailFailures(Set.of(deadId));

        double beforeDead = counterCount("notification.retry.result", "dead");

        int batch3Count = notificationUseCase.processNotifications();
        assertThat(batch3Count).isEqualTo(1);

        NotificationJpaEntity deadRow = inboxRepository.findById(deadId).orElseThrow();
        assertThat(deadRow.getStatus()).isEqualTo(Notification.Status.DEAD);
        assertThat(deadRow.getRetryCount()).isEqualTo(2);
        assertThat(counterCount("notification.retry.result", "dead") - beforeDead).isEqualTo(1.0);

        // 4차 배치: SUCCESS/DEAD만 존재 -> 발송 대상 0건, 이메일 호출 및 배치 크기 메트릭 미기록
        reset(emailPort);
        long beforeEmptyBatchCount = summaryCount("notification.init.batch.size");

        int batch4Count = notificationUseCase.processNotifications();
        assertThat(batch4Count).isZero();
        verify(emailPort, never()).sendRecoveryEmail(any());
        assertThat(summaryCount("notification.init.batch.size")).isEqualTo(beforeEmptyBatchCount);
    }

    @Test
    @DisplayName("DLQ 격리 및 공백 eventId 스킵: 역직렬화·속성 검증 실패 원문은 실제 DLQ 토픽으로 변형 없이 발행되고 공백 eventId는 DLQ 없이 스킵된다")
    void dlqIsolationAndBlankEventIdSkip_RoutesInvalidPayloadsVerbatimToRealKafkaDlqAndSkipsBlankEventId() throws Exception {
        long dlqStartOffset = getDlqEndOffset();

        String malformedJson = "{broken-json-payload-" + UUID.randomUUID();
        String invalidEmailJson = objectMapper.writeValueAsString(new RecoveryCompletedEvent(
                "evt-invalid-email-" + UUID.randomUUID(),
                "user-1",
                "tester",
                "   ",
                Collections.emptyList(),
                Collections.emptyList(),
                LocalDateTime.now()
        ));
        String blankEventIdJson = objectMapper.writeValueAsString(new RecoveryCompletedEvent(
                "   ",
                "user-2",
                "tester",
                "blank-id@example.com",
                Collections.emptyList(),
                Collections.emptyList(),
                LocalDateTime.now()
        ));
        String validEventId = "evt-valid-" + UUID.randomUUID();
        RecoveryCompletedEvent validEvent = sampleEvent(validEventId, "valid@example.com");

        produceRaw(malformedJson);
        produceRaw(invalidEmailJson);
        produceRaw(blankEventIdJson);
        produceEvent(validEvent);

        int attemptedCount = notificationUseCase.processNotifications();

        assertThat(attemptedCount).isEqualTo(1);
        verify(emailPort, times(1)).sendRecoveryEmail(any());

        List<NotificationJpaEntity> allRows = inboxRepository.findAll();
        assertThat(allRows)
                .extracting(NotificationJpaEntity::getEventId)
                .containsExactly(validEventId);
        assertThat(allRows.get(0).getStatus()).isEqualTo(Notification.Status.SUCCESS);

        List<ConsumerRecord<String, String>> dlqRecords = consumeDlqRecordsFrom(dlqStartOffset, 2);
        assertThat(dlqRecords).hasSize(2);
        assertThat(dlqRecords).allSatisfy(record -> assertThat(record.key()).isNull());
        assertThat(dlqRecords)
                .extracting(ConsumerRecord::value)
                .containsExactlyInAnyOrder(malformedJson, invalidEmailJson)
                .doesNotContain(blankEventIdJson);
    }

    @Test
    @DisplayName("DLQ 발행 실패 시 오프셋 미커밋: 다음 배치에서 미커밋 레코드를 재소비하며 이미 적재된 정상 건은 인박스 멱등성으로 중복 발송을 차단한다")
    void dlqFailure_SkipsOffsetCommitAndReplaysSafelyWithInboxIdempotencyOnRecovery() throws Exception {
        long dlqStartOffset = getDlqEndOffset();

        String validEventId = "evt-before-dlq-fail-" + UUID.randomUUID();
        String brokenJson = "{dlq-outage-payload-" + UUID.randomUUID();

        produceEvent(sampleEvent(validEventId, "before-dlq-fail@example.com"));
        produceRaw(brokenJson);

        // 1차 배치: DLQ 발행 장애 주입 -> 오프셋 commitSync() 생략, 앞서 인박스에 적재된 validEventId만 발송 완료
        doThrow(new RuntimeException("Simulated DLQ broker outage"))
                .when(dlqPort).sendToDlq(brokenJson);

        int firstAttemptCount = notificationUseCase.processNotifications();

        assertThat(firstAttemptCount).isEqualTo(1);
        verify(emailPort, times(1)).sendRecoveryEmail(any());
        assertThat(inboxRepository.findById(validEventId).orElseThrow().getStatus())
                .isEqualTo(Notification.Status.SUCCESS);
        assertThat(getDlqEndOffset()).isEqualTo(dlqStartOffset);

        // 2차 배치: DLQ 복구 -> 미커밋 오프셋 재소비, validEventId는 PK 충돌로 중복 발송 차단, brokenJson은 실제 DLQ 적재 후 커밋
        reset(dlqPort, emailPort);
        doNothing().when(emailPort).sendRecoveryEmail(any());

        int secondAttemptCount = notificationUseCase.processNotifications();

        assertThat(secondAttemptCount).isZero();
        verify(emailPort, never()).sendRecoveryEmail(any());
        assertThat(inboxRepository.findById(validEventId).orElseThrow().getStatus())
                .isEqualTo(Notification.Status.SUCCESS);

        List<ConsumerRecord<String, String>> dlqRecords = consumeDlqRecordsFrom(dlqStartOffset, 1);
        assertThat(dlqRecords).hasSize(1);
        assertThat(dlqRecords.get(0).key()).isNull();
        assertThat(dlqRecords.get(0).value()).isEqualTo(brokenJson);
    }

    private void stubEmailFailures(Set<String> failingEventIds) throws Exception {
        doAnswer(invocation -> {
            RecoveryCompletedEvent event = invocation.getArgument(0);
            if (failingEventIds.contains(event.eventId())) {
                throw new RuntimeException("Simulated Resend failure for " + event.eventId());
            }
            return null;
        }).when(emailPort).sendRecoveryEmail(any(RecoveryCompletedEvent.class));
    }

    private Map<String, NotificationJpaEntity> findAllByIdMap() {
        return inboxRepository.findAll().stream()
                .collect(Collectors.toMap(NotificationJpaEntity::getEventId, entity -> entity));
    }

    private double counterCount(String meterName, String outcome) {
        return meterRegistry.get(meterName).tag("outcome", outcome).counter().count();
    }

    private long summaryCount(String meterName) {
        return meterRegistry.get(meterName).summary().count();
    }

    private RecoveryCompletedEvent sampleEvent(String eventId, String email) {
        return new RecoveryCompletedEvent(
                eventId,
                "user-" + eventId,
                "tester",
                email,
                Collections.emptyList(),
                Collections.emptyList(),
                LocalDateTime.of(2026, 3, 15, 9, 0, 0)
        );
    }

    private void produceEvent(RecoveryCompletedEvent event) throws Exception {
        String json = objectMapper.writeValueAsString(event);
        kafkaTemplate.send(inputTopicName, event.eventId(), json).get(10, TimeUnit.SECONDS);
    }

    private void produceRaw(String rawPayload) throws Exception {
        kafkaTemplate.send(inputTopicName, null, rawPayload).get(10, TimeUnit.SECONDS);
    }

    private long getDlqEndOffset() {
        TopicPartition partition = new TopicPartition(dlqTopicName, 0);
        try (Consumer<String, String> consumer =
                     consumerFactory.createConsumer("dlq-offset-" + UUID.randomUUID(), null)) {
            consumer.assign(Collections.singletonList(partition));
            return consumer.endOffsets(Collections.singletonList(partition)).getOrDefault(partition, 0L);
        }
    }

    private List<ConsumerRecord<String, String>> consumeDlqRecordsFrom(long startOffset, int expectedCount) {
        TopicPartition partition = new TopicPartition(dlqTopicName, 0);
        List<ConsumerRecord<String, String>> collected = new ArrayList<>();
        try (Consumer<String, String> consumer =
                     consumerFactory.createConsumer("dlq-verifier-" + UUID.randomUUID(), null)) {
            consumer.assign(Collections.singletonList(partition));
            consumer.seek(partition, startOffset);

            long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(10);
            while (System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> polled = consumer.poll(Duration.ofMillis(300));
                polled.forEach(collected::add);
                if (collected.size() >= expectedCount) {
                    ConsumerRecords<String, String> extra = consumer.poll(Duration.ofMillis(500));
                    extra.forEach(collected::add);
                    break;
                }
            }
        }
        return collected;
    }
}
