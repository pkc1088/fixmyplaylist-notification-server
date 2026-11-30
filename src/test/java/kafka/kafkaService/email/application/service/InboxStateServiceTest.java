package kafka.kafkaService.email.application.service;

import kafka.kafkaService.email.application.port.out.NotificationInboxPort;
import kafka.kafkaService.email.application.port.out.dto.RecoveryCompletedEvent;
import kafka.kafkaService.email.domain.model.Notification;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class InboxStateServiceTest {

    @Mock
    private NotificationInboxPort notificationInboxPort;

    @InjectMocks
    private InboxStateService inboxStateService;

    private static final String DUMMY_PAYLOAD = "{\"eventId\":\"evt_001\"}";

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("saveToInboxIdempotent: eventId가 null이거나 공백이면 포트 호출 없이 false를 반환한다")
    void saveToInboxIdempotent_ReturnsFalseWhenEventIdNullOrBlank(String invalidEventId) {
        RecoveryCompletedEvent event = new RecoveryCompletedEvent(
                invalidEventId, "user_1", "User", "test@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.now()
        );

        boolean result = inboxStateService.saveToInboxIdempotent(event, DUMMY_PAYLOAD);

        assertThat(result).isFalse();
        verify(notificationInboxPort, never()).saveIdempotent(any());
    }

    @Test
    @DisplayName("saveToInboxIdempotent: 신규 이벤트이면 Notification을 생성해 포트에 저장하고 true를 반환한다")
    void saveToInboxIdempotent_SavesNewNotificationAndReturnsTrue() {
        RecoveryCompletedEvent event = new RecoveryCompletedEvent(
                "evt_001", "user_1", "User", "test@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.now()
        );
        given(notificationInboxPort.saveIdempotent(any(Notification.class))).willReturn(true);

        boolean result = inboxStateService.saveToInboxIdempotent(event, DUMMY_PAYLOAD);

        assertThat(result).isTrue();
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationInboxPort).saveIdempotent(captor.capture());

        Notification saved = captor.getValue();
        assertThat(saved.getEventId()).isEqualTo("evt_001");
        assertThat(saved.getUserId()).isEqualTo("user_1");
        assertThat(saved.getUserEmail()).isEqualTo("test@example.com");
        assertThat(saved.getPayload()).isEqualTo(DUMMY_PAYLOAD);
        assertThat(saved.getStatus()).isEqualTo(Notification.Status.PENDING);
        assertThat(saved.getRetryCount()).isZero();
    }

    @Test
    @DisplayName("saveToInboxIdempotent: 중복 이벤트로 포트가 false를 반환하면 false를 그대로 반환한다")
    void saveToInboxIdempotent_ReturnsFalseWhenDuplicate() {
        RecoveryCompletedEvent event = new RecoveryCompletedEvent(
                "evt_dup", "user_1", "User", "test@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.now()
        );
        given(notificationInboxPort.saveIdempotent(any(Notification.class))).willReturn(false);

        boolean result = inboxStateService.saveToInboxIdempotent(event, DUMMY_PAYLOAD);

        assertThat(result).isFalse();
        verify(notificationInboxPort).saveIdempotent(any(Notification.class));
    }

    @Test
    @DisplayName("saveToInboxIdempotent: 필수 도메인 속성(userEmail 등)이 유효하지 않으면 예외가 발생하고 포트를 호출하지 않는다")
    void saveToInboxIdempotent_ThrowsWhenDomainValidationFails() {
        RecoveryCompletedEvent event = new RecoveryCompletedEvent(
                "evt_invalid", "user_1", "User", "   ",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.now()
        );

        assertThatThrownBy(() -> inboxStateService.saveToInboxIdempotent(event, DUMMY_PAYLOAD))
                .isInstanceOf(IllegalArgumentException.class);
        verify(notificationInboxPort, never()).saveIdempotent(any());
    }

    @Test
    @DisplayName("findPendingOrFailedCandidates: 포트 조회 결과를 그대로 반환한다")
    void findPendingOrFailedCandidates_DelegatesToPort() {
        Notification candidate = Notification.create("evt_001", "user_1", "test@example.com", DUMMY_PAYLOAD);
        given(notificationInboxPort.findPendingOrFailedCandidates()).willReturn(List.of(candidate));

        List<Notification> results = inboxStateService.findPendingOrFailedCandidates();

        assertThat(results).containsExactly(candidate);
        verify(notificationInboxPort).findPendingOrFailedCandidates();
    }

    @Test
    @DisplayName("updateNotification: 상태 갱신을 포트에 위임한다")
    void updateNotification_DelegatesToPort() {
        Notification notification = Notification.create("evt_001", "user_1", "test@example.com", DUMMY_PAYLOAD);
        notification.markAsSuccess();

        inboxStateService.updateNotification(notification);

        verify(notificationInboxPort).updateNotification(notification);
    }
}
