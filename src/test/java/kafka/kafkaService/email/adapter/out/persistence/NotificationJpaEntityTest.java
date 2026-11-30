package kafka.kafkaService.email.adapter.out.persistence;

import kafka.kafkaService.email.domain.model.Notification;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
class NotificationJpaEntityTest {

    @Test
    @DisplayName("Persistable 기본값: isNew를 지정하지 않으면 false이며 getId는 eventId를 반환한다")
    void persistable_DefaultIsNewIsFalseAndGetIdReturnsEventId() {
        NotificationJpaEntity entity = NotificationJpaEntity.builder()
                .eventId("evt_default")
                .userId("user_1")
                .userEmail("test@example.com")
                .status(Notification.Status.PENDING)
                .payload("{\"eventId\":\"evt_default\"}")
                .retryCount(0)
                .createdAt(LocalDateTime.now())
                .build();

        assertThat(entity.getId()).isEqualTo("evt_default");
        assertThat(entity.isNew()).isFalse();
    }

    @Test
    @DisplayName("markNotNew: 신규 엔티티(isNew=true)가 영속화/조회 콜백 이후 isNew=false로 전환된다")
    void markNotNew_TransitionsIsNewFromTrueToFalse() {
        NotificationJpaEntity entity = NotificationJpaEntity.builder()
                .eventId("evt_new")
                .userId("user_1")
                .userEmail("test@example.com")
                .status(Notification.Status.PENDING)
                .payload("{\"eventId\":\"evt_new\"}")
                .retryCount(0)
                .createdAt(LocalDateTime.now())
                .isNew(true)
                .build();

        assertThat(entity.isNew()).isTrue();

        entity.markNotNew();

        assertThat(entity.isNew()).isFalse();
    }
}
