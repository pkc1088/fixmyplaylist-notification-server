package kafka.kafkaService.email.domain.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
class NotificationTest {

    private static final String VALID_EVENT_ID = "evt_001";
    private static final String VALID_USER_ID = "user_001";
    private static final String VALID_EMAIL = "test@example.com";
    private static final String VALID_PAYLOAD = "{\"eventId\":\"evt_001\"}";

    @Test
    @DisplayName("create: 신규 생성 시 PENDING 상태, retryCount 0, createdAt 초기화로 생성된다")
    void create_InitializesPendingNotification() {
        Notification notification = Notification.create(
                VALID_EVENT_ID, VALID_USER_ID, VALID_EMAIL, VALID_PAYLOAD
        );

        assertThat(notification.getEventId()).isEqualTo(VALID_EVENT_ID);
        assertThat(notification.getUserId()).isEqualTo(VALID_USER_ID);
        assertThat(notification.getUserEmail()).isEqualTo(VALID_EMAIL);
        assertThat(notification.getPayload()).isEqualTo(VALID_PAYLOAD);
        assertThat(notification.getStatus()).isEqualTo(Notification.Status.PENDING);
        assertThat(notification.getRetryCount()).isZero();
        assertThat(notification.getCreatedAt()).isNotNull();
        assertThat(notification.getUpdatedAt()).isNull();
    }

    @Test
    @DisplayName("create: 최대 길이 경계값(eventId 100자, userId/userEmail 255자)은 정상 생성된다")
    void create_AcceptsMaxLengthBoundaries() {
        String maxEventId = "e".repeat(100);
        String maxUserId = "u".repeat(255);
        String maxEmail = "a".repeat(243) + "@example.com"; // 255 chars

        Notification notification = Notification.create(maxEventId, maxUserId, maxEmail, VALID_PAYLOAD);

        assertThat(notification.getEventId()).hasSize(100);
        assertThat(notification.getUserId()).hasSize(255);
        assertThat(notification.getUserEmail()).hasSize(255);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("create: eventId가 null이거나 공백이면 IllegalArgumentException이 발생한다")
    void create_ThrowsWhenEventIdIsNullOrBlank(String invalidEventId) {
        assertThatThrownBy(() -> Notification.create(invalidEventId, VALID_USER_ID, VALID_EMAIL, VALID_PAYLOAD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("create: eventId가 100자를 초과하면 IllegalArgumentException이 발생한다")
    void create_ThrowsWhenEventIdExceedsMaxLength() {
        String tooLongEventId = "e".repeat(101);

        assertThatThrownBy(() -> Notification.create(tooLongEventId, VALID_USER_ID, VALID_EMAIL, VALID_PAYLOAD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("create: userId가 null이거나 공백이면 IllegalArgumentException이 발생한다")
    void create_ThrowsWhenUserIdIsNullOrBlank(String invalidUserId) {
        assertThatThrownBy(() -> Notification.create(VALID_EVENT_ID, invalidUserId, VALID_EMAIL, VALID_PAYLOAD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("create: userId가 255자를 초과하면 IllegalArgumentException이 발생한다")
    void create_ThrowsWhenUserIdExceedsMaxLength() {
        String tooLongUserId = "u".repeat(256);

        assertThatThrownBy(() -> Notification.create(VALID_EVENT_ID, tooLongUserId, VALID_EMAIL, VALID_PAYLOAD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("create: userEmail이 null이거나 공백이면 IllegalArgumentException이 발생한다")
    void create_ThrowsWhenUserEmailIsNullOrBlank(String invalidEmail) {
        assertThatThrownBy(() -> Notification.create(VALID_EVENT_ID, VALID_USER_ID, invalidEmail, VALID_PAYLOAD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("create: userEmail이 255자를 초과하면 IllegalArgumentException이 발생한다")
    void create_ThrowsWhenUserEmailExceedsMaxLength() {
        String tooLongEmail = "a".repeat(244) + "@example.com"; // 256 chars

        assertThatThrownBy(() -> Notification.create(VALID_EVENT_ID, VALID_USER_ID, tooLongEmail, VALID_PAYLOAD))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("create: payload가 null이거나 공백이면 IllegalArgumentException이 발생한다")
    void create_ThrowsWhenPayloadIsNullOrBlank(String invalidPayload) {
        assertThatThrownBy(() -> Notification.create(VALID_EVENT_ID, VALID_USER_ID, VALID_EMAIL, invalidPayload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("reconstitute: 저장된 모든 필드를 그대로 복원한다")
    void reconstitute_RestoresAllFields() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 1, 1, 10, 0);
        LocalDateTime updatedAt = LocalDateTime.of(2026, 1, 2, 10, 0);

        Notification notification = Notification.reconstitute(
                VALID_EVENT_ID,
                VALID_USER_ID,
                VALID_EMAIL,
                VALID_PAYLOAD,
                Notification.Status.FAILED,
                2,
                createdAt,
                updatedAt
        );

        assertThat(notification.getEventId()).isEqualTo(VALID_EVENT_ID);
        assertThat(notification.getUserId()).isEqualTo(VALID_USER_ID);
        assertThat(notification.getUserEmail()).isEqualTo(VALID_EMAIL);
        assertThat(notification.getPayload()).isEqualTo(VALID_PAYLOAD);
        assertThat(notification.getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(notification.getRetryCount()).isEqualTo(2);
        assertThat(notification.getCreatedAt()).isEqualTo(createdAt);
        assertThat(notification.getUpdatedAt()).isEqualTo(updatedAt);
    }

    @Test
    @DisplayName("reconstitute: status나 createdAt이 null이면 기본값(PENDING, 현재 시각)으로 보정된다")
    void reconstitute_AppliesDefaultsWhenStatusOrCreatedAtNull() {
        Notification notification = Notification.reconstitute(
                VALID_EVENT_ID,
                VALID_USER_ID,
                VALID_EMAIL,
                VALID_PAYLOAD,
                null,
                0,
                null,
                null
        );

        assertThat(notification.getStatus()).isEqualTo(Notification.Status.PENDING);
        assertThat(notification.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("markAsSuccess: 상태를 SUCCESS로 변경하고 updatedAt을 갱신한다")
    void markAsSuccess_TransitionsToSuccessAndSetsUpdatedAt() {
        Notification notification = Notification.create(
                VALID_EVENT_ID, VALID_USER_ID, VALID_EMAIL, VALID_PAYLOAD
        );

        notification.markAsSuccess();

        assertThat(notification.getStatus()).isEqualTo(Notification.Status.SUCCESS);
        assertThat(notification.getRetryCount()).isZero();
        assertThat(notification.getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("markAsSuccess: FAILED 상태에서도 발송 성공 시 SUCCESS로 전이된다")
    void markAsSuccess_TransitionsFromFailedToSuccess() {
        Notification notification = Notification.reconstitute(
                VALID_EVENT_ID, VALID_USER_ID, VALID_EMAIL, VALID_PAYLOAD,
                Notification.Status.FAILED, 2, LocalDateTime.now().minusDays(2), null
        );

        notification.markAsSuccess();

        assertThat(notification.getStatus()).isEqualTo(Notification.Status.SUCCESS);
        assertThat(notification.getRetryCount()).isEqualTo(2);
        assertThat(notification.getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("handleFailure: 3회 실패 시 PENDING(0) -> FAILED(1) -> FAILED(2) -> DEAD(2) 순으로 전이된다")
    void handleFailure_FollowsRetryTransitionRules() {
        Notification notification = Notification.create(
                VALID_EVENT_ID, VALID_USER_ID, VALID_EMAIL, VALID_PAYLOAD
        );

        // 1차 실패 (최초 시도 실패)
        notification.handleFailure();
        assertThat(notification.getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(notification.getRetryCount()).isEqualTo(1);
        assertThat(notification.getUpdatedAt()).isNotNull();

        // 2차 실패 (1차 재시도 실패)
        notification.handleFailure();
        assertThat(notification.getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(notification.getRetryCount()).isEqualTo(2);

        // 3차 실패 (최종 재시도 실패 -> DEAD, retryCount 유지)
        notification.handleFailure();
        assertThat(notification.getStatus()).isEqualTo(Notification.Status.DEAD);
        assertThat(notification.getRetryCount()).isEqualTo(2);
    }
}
