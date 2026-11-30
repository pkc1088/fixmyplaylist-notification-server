package kafka.kafkaService.email.application.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import kafka.kafkaService.email.application.port.out.DlqPort;
import kafka.kafkaService.email.application.port.out.EmailPort;
import kafka.kafkaService.email.application.port.out.EventProcessor;
import kafka.kafkaService.email.application.port.out.MessagePullPort;
import kafka.kafkaService.email.application.port.out.NotificationMetricsPort;
import kafka.kafkaService.email.application.port.out.dto.RecoveryCompletedEvent;
import kafka.kafkaService.email.domain.model.Notification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    @Mock
    private NotificationMetricsPort notificationMetricsPort;

    @Mock
    private InboxStateService inboxStateService;

    @Mock
    private MessagePullPort messagePullPort;

    @Mock
    private EmailPort resendEmailAdapter;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private DlqPort dlqPort;

    @InjectMocks
    private NotificationService notificationService;

    private RecoveryCompletedEvent dummyEvent;
    private Notification pendingNotification;
    private static final String DUMMY_PAYLOAD = "{\"eventId\":\"evt_test_001\"}";

    @BeforeEach
    void setUp() {
        dummyEvent = new RecoveryCompletedEvent(
                "evt_test_001", "user_1", "tester", "test@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.of(2026, 1, 1, 9, 0)
        );
        pendingNotification = Notification.create("evt_test_001", "user_1", "test@example.com", DUMMY_PAYLOAD);
    }

    @Test
    @DisplayName("최초 발송 성공: Kafka 수신 적재 -> 발송 -> SUCCESS 갱신 -> 최초 성공/배치 메트릭 기록 후 시도 건수 반환")
    void processNotifications_InitialSuccessFlow() throws Exception {
        doAnswer(invocation -> {
            EventProcessor processor = invocation.getArgument(0);
            processor.process(dummyEvent);
            return 1;
        }).when(messagePullPort).pullAndProcess(any(EventProcessor.class));

        given(objectMapper.writeValueAsString(dummyEvent)).willReturn(DUMMY_PAYLOAD);
        given(inboxStateService.saveToInboxIdempotent(dummyEvent, DUMMY_PAYLOAD)).willReturn(true);
        given(inboxStateService.findPendingOrFailedCandidates()).willReturn(List.of(pendingNotification));
        given(objectMapper.readValue(DUMMY_PAYLOAD, RecoveryCompletedEvent.class)).willReturn(dummyEvent);

        int count = notificationService.processNotifications();

        assertThat(count).isEqualTo(1);
        verify(resendEmailAdapter).sendRecoveryEmail(dummyEvent);

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(inboxStateService).updateNotification(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(Notification.Status.SUCCESS);

        verify(notificationMetricsPort).recordSuccess();
        verify(notificationMetricsPort).recordBatchSize(1);
        verify(notificationMetricsPort, never()).recordRetryBatchSize(anyInt());
        verify(dlqPort, never()).sendToDlq(anyString());
    }

    @Test
    @DisplayName("중복 이벤트 수신: saveToInboxIdempotent가 false를 반환해도 DLQ 발행 없이 정상 스킵한다")
    void processNotifications_DuplicateEventInPullCallback_SkipsWithoutDlq() throws Exception {
        doAnswer(invocation -> {
            EventProcessor processor = invocation.getArgument(0);
            processor.process(dummyEvent);
            return 1;
        }).when(messagePullPort).pullAndProcess(any(EventProcessor.class));

        given(objectMapper.writeValueAsString(dummyEvent)).willReturn(DUMMY_PAYLOAD);
        given(inboxStateService.saveToInboxIdempotent(dummyEvent, DUMMY_PAYLOAD)).willReturn(false);
        given(inboxStateService.findPendingOrFailedCandidates()).willReturn(Collections.emptyList());

        int count = notificationService.processNotifications();

        assertThat(count).isZero();
        verify(inboxStateService).saveToInboxIdempotent(dummyEvent, DUMMY_PAYLOAD);
        verify(dlqPort, never()).sendToDlq(anyString());
    }

    @Test
    @DisplayName("발송 대상 없음: PENDING/FAILED 건이 없으면 발송·갱신·배치 메트릭 기록 없이 0을 반환한다")
    void processNotifications_EmptyTargets_SkipsSendingAndMetrics() throws Exception {
        given(messagePullPort.pullAndProcess(any())).willReturn(0);
        given(inboxStateService.findPendingOrFailedCandidates()).willReturn(Collections.emptyList());

        int count = notificationService.processNotifications();

        assertThat(count).isZero();
        verify(resendEmailAdapter, never()).sendRecoveryEmail(any());
        verify(inboxStateService, never()).updateNotification(any());
        verify(notificationMetricsPort, never()).recordBatchSize(anyInt());
        verify(notificationMetricsPort, never()).recordRetryBatchSize(anyInt());
    }

    @Test
    @DisplayName("최초 발송 실패: FAILED(retryCount=1)로 전이되고 최초 실패 메트릭이 기록된다")
    void processNotifications_InitialFail_TransitionsToFailedAndRecordsFailMetric() throws Exception {
        given(messagePullPort.pullAndProcess(any())).willReturn(0);
        given(inboxStateService.findPendingOrFailedCandidates()).willReturn(List.of(pendingNotification));
        given(objectMapper.readValue(DUMMY_PAYLOAD, RecoveryCompletedEvent.class)).willReturn(dummyEvent);
        doThrow(new RuntimeException("Resend timeout")).when(resendEmailAdapter).sendRecoveryEmail(dummyEvent);

        int count = notificationService.processNotifications();

        assertThat(count).isEqualTo(1);
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(inboxStateService).updateNotification(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(captor.getValue().getRetryCount()).isEqualTo(1);

        verify(notificationMetricsPort).recordFail();
        verify(notificationMetricsPort).recordBatchSize(1);
        verify(notificationMetricsPort, never()).recordRetryBatchSize(anyInt());
    }

    @Test
    @DisplayName("재시도 발송 성공: retryCount>0 대상 성공 시 SUCCESS 전이 및 재시도 성공/배치 메트릭을 기록한다")
    void processNotifications_RetrySuccess_RecordsRetryMetrics() throws Exception {
        Notification retryTarget = Notification.reconstitute(
                "evt_test_001", "user_1", "test@example.com", DUMMY_PAYLOAD,
                Notification.Status.FAILED, 1, LocalDateTime.now().minusDays(1), LocalDateTime.now().minusDays(1)
        );
        given(messagePullPort.pullAndProcess(any())).willReturn(0);
        given(inboxStateService.findPendingOrFailedCandidates()).willReturn(List.of(retryTarget));
        given(objectMapper.readValue(DUMMY_PAYLOAD, RecoveryCompletedEvent.class)).willReturn(dummyEvent);

        int count = notificationService.processNotifications();

        assertThat(count).isEqualTo(1);
        assertThat(retryTarget.getStatus()).isEqualTo(Notification.Status.SUCCESS);
        verify(inboxStateService).updateNotification(retryTarget);
        verify(notificationMetricsPort).recordRetrySuccess();
        verify(notificationMetricsPort).recordBatchSize(0);
        verify(notificationMetricsPort).recordRetryBatchSize(1);
    }

    @Test
    @DisplayName("재시도 발송 실패(한도 미만): retryCount 1 -> 2로 증가하고 재시도 실패 메트릭을 기록한다")
    void processNotifications_RetryFailBelowMax_RecordsRetryFailMetric() throws Exception {
        Notification retryTarget = Notification.reconstitute(
                "evt_test_001", "user_1", "test@example.com", DUMMY_PAYLOAD,
                Notification.Status.FAILED, 1, LocalDateTime.now().minusDays(1), LocalDateTime.now().minusDays(1)
        );
        given(messagePullPort.pullAndProcess(any())).willReturn(0);
        given(inboxStateService.findPendingOrFailedCandidates()).willReturn(List.of(retryTarget));
        given(objectMapper.readValue(DUMMY_PAYLOAD, RecoveryCompletedEvent.class)).willReturn(dummyEvent);
        doThrow(new RuntimeException("Resend 503")).when(resendEmailAdapter).sendRecoveryEmail(dummyEvent);

        int count = notificationService.processNotifications();

        assertThat(count).isEqualTo(1);
        assertThat(retryTarget.getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(retryTarget.getRetryCount()).isEqualTo(2);
        verify(inboxStateService).updateNotification(retryTarget);
        verify(notificationMetricsPort).recordRetryFail();
        verify(notificationMetricsPort).recordRetryBatchSize(1);
    }

    @Test
    @DisplayName("재시도 발송 실패(최대 한도 도달): retryCount=2에서 실패하면 DEAD 전이 및 DEAD 메트릭을 기록한다")
    void processNotifications_RetryFailAtMax_TransitionsToDead() throws Exception {
        Notification almostDead = Notification.reconstitute(
                "evt_test_001", "user_1", "test@example.com", DUMMY_PAYLOAD,
                Notification.Status.FAILED, 2, LocalDateTime.now().minusDays(2), LocalDateTime.now().minusDays(1)
        );
        given(messagePullPort.pullAndProcess(any())).willReturn(0);
        given(inboxStateService.findPendingOrFailedCandidates()).willReturn(List.of(almostDead));
        given(objectMapper.readValue(DUMMY_PAYLOAD, RecoveryCompletedEvent.class)).willReturn(dummyEvent);
        doThrow(new RuntimeException("Resend 500")).when(resendEmailAdapter).sendRecoveryEmail(dummyEvent);

        int count = notificationService.processNotifications();

        assertThat(count).isEqualTo(1);
        assertThat(almostDead.getStatus()).isEqualTo(Notification.Status.DEAD);
        assertThat(almostDead.getRetryCount()).isEqualTo(2);
        verify(inboxStateService).updateNotification(almostDead);
        verify(notificationMetricsPort).recordFinalizeDead();
        verify(notificationMetricsPort).recordRetryBatchSize(1);
    }

    @Test
    @DisplayName("건별 실패 격리 및 혼합 배치: 단건 발송 실패나 DB 갱신 실패가 다음 사용자 처리를 중단하지 않고 전체 시도 건수를 반환한다")
    void processNotifications_IsolatesPerItemSendAndDbUpdateFailures() throws Exception {
        String payload1 = "{\"eventId\":\"evt_1\"}";
        String payload2 = "{\"eventId\":\"evt_2\"}";
        String payload3 = "{\"eventId\":\"evt_3\"}";

        RecoveryCompletedEvent event1 = new RecoveryCompletedEvent(
                "evt_1", "u1", "user1", "u1@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.now()
        );
        RecoveryCompletedEvent event2 = new RecoveryCompletedEvent(
                "evt_2", "u2", "user2", "u2@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.now()
        );
        RecoveryCompletedEvent event3 = new RecoveryCompletedEvent(
                "evt_3", "u3", "user3", "u3@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.now()
        );

        Notification n1 = Notification.create("evt_1", "u1", "u1@example.com", payload1);
        Notification n2 = Notification.create("evt_2", "u2", "u2@example.com", payload2);
        Notification n3 = Notification.reconstitute(
                "evt_3", "u3", "u3@example.com", payload3,
                Notification.Status.FAILED, 1, LocalDateTime.now().minusDays(1), null
        );

        given(messagePullPort.pullAndProcess(any())).willReturn(0);
        given(inboxStateService.findPendingOrFailedCandidates()).willReturn(List.of(n1, n2, n3));
        given(objectMapper.readValue(payload1, RecoveryCompletedEvent.class)).willReturn(event1);
        given(objectMapper.readValue(payload2, RecoveryCompletedEvent.class)).willReturn(event2);
        given(objectMapper.readValue(payload3, RecoveryCompletedEvent.class)).willReturn(event3);

        // n1: 발송 성공 후 DB 갱신 실패
        doNothing().when(resendEmailAdapter).sendRecoveryEmail(event1);
        doThrow(new RuntimeException("DB connection lost")).when(inboxStateService).updateNotification(n1);
        // n2: 이메일 발송 실패 후 DB 갱신 성공
        doThrow(new RuntimeException("Resend error")).when(resendEmailAdapter).sendRecoveryEmail(event2);
        doNothing().when(inboxStateService).updateNotification(n2);
        // n3: 재시도 발송 성공 및 DB 갱신 성공
        doNothing().when(resendEmailAdapter).sendRecoveryEmail(event3);
        doNothing().when(inboxStateService).updateNotification(n3);

        int count = notificationService.processNotifications();

        assertThat(count).isEqualTo(3);
        assertThat(n1.getStatus()).isEqualTo(Notification.Status.SUCCESS);
        assertThat(n2.getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(n3.getStatus()).isEqualTo(Notification.Status.SUCCESS);

        verify(inboxStateService, times(3)).updateNotification(any(Notification.class));
        verify(notificationMetricsPort).recordSuccess();
        verify(notificationMetricsPort).recordFail();
        verify(notificationMetricsPort).recordRetrySuccess();
        verify(notificationMetricsPort).recordBatchSize(2);
        verify(notificationMetricsPort).recordRetryBatchSize(1);
    }

    @Test
    @DisplayName("페이로드 역직렬화 실패: JSON 파싱 예외 발생 시 실패 처리 후 상태를 갱신한다")
    void processNotifications_PayloadDeserializationFail_HandlesFailure() throws Exception {
        given(messagePullPort.pullAndProcess(any())).willReturn(0);
        given(inboxStateService.findPendingOrFailedCandidates()).willReturn(List.of(pendingNotification));
        given(objectMapper.readValue(DUMMY_PAYLOAD, RecoveryCompletedEvent.class))
                .willThrow(new JsonProcessingException("broken json") {});

        int count = notificationService.processNotifications();

        assertThat(count).isEqualTo(1);
        assertThat(pendingNotification.getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(pendingNotification.getRetryCount()).isEqualTo(1);
        verify(resendEmailAdapter, never()).sendRecoveryEmail(any());
        verify(inboxStateService).updateNotification(pendingNotification);
        verify(notificationMetricsPort).recordFail();
    }

    @Test
    @DisplayName("Kafka 수신 실패 콜백: onFail 호출 시 원문 메시지를 그대로 DLQ 포트로 전달한다")
    void processNotifications_OnFailCallback_DelegatesToDlqPort() {
        String rawMessage = "{\"corrupted\":true";
        doAnswer(invocation -> {
            EventProcessor processor = invocation.getArgument(0);
            processor.onFail(rawMessage);
            return 0;
        }).when(messagePullPort).pullAndProcess(any(EventProcessor.class));
        given(inboxStateService.findPendingOrFailedCandidates()).willReturn(Collections.emptyList());

        notificationService.processNotifications();

        verify(dlqPort).sendToDlq(rawMessage);
    }
}
